package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Macht aus Befehl, Ziel, Modulen und Schaltern einen {@link LaunchPlan}. Rechnet nur, liest nichts.
 *
 * <p>Der Lauf startet im Root, damit Mavens Modulauswahl und {@code .mvn} gelten. Untermodule stehen immer ausdrücklich
 * in {@code -pl}: Für einen Aggregator allein baut Maven 3 nur ihn selbst, Maven 4 auch seine Module.
 *
 * <p>Schalter, die IntelliJ nicht auf jedem Startweg weitergibt, und solche, die für diesen Lauf anders gelten sollen,
 * stehen im Befehl; aus den übergebenen {@link MavenOptions} sind sie dann heraus.
 */
final class LaunchPlanner {

    private static final String SKIP_TESTS = "skipTests";
    /** Überspringt auch das Kompilieren der Tests; ein „Tests laufen“ gilt auch dagegen. */
    private static final String SKIP_TEST_COMPILE = "maven.test.skip";

    /** Längste Zeile, die {@code cmd.exe} annimmt. */
    static final int MAX_WINDOWS_LINE = 8191;
    /**
     * Platz in dieser Zeile für das, was der Plan nicht kennt. {@code mvn.cmd} setzt Java, Classpath, fünfmal die
     * Maven-Installation und die VM-Optionen davor; die IDE gibt ihren Listener, settings.xml und lokales Repository mit.
     */
    static final int RESERVED_WINDOWS_CHARS = 2500;

    private final LaunchRequest request;
    private final LaunchContext ide;
    private final ReactorModule root;
    private final ModuleSelectors selectors;
    private final List<ReactorModule> modules;
    private final MavenArguments args;

    private LaunchPlanner(LaunchRequest request, LaunchContext ide, ReactorModule root, List<ReactorModule> modules,
                          List<String> command) {
        this.request = request;
        this.ide = ide;
        this.root = root;
        this.selectors = new ModuleSelectors(root);
        this.modules = modules;
        this.args = new MavenArguments(command);
    }

    static @NotNull LaunchPlan plan(@NotNull LaunchRequest request, @NotNull LaunchContext ide) {
        List<String> command = new ArrayList<>();
        for (String a : request.command()) {
            if (!a.isBlank()) {
                command.add(a);
            }
        }
        if (command.isEmpty()) {
            return new LaunchPlan.Blocked(MavenDetectiveBundle.message("launch.reason.empty"));
        }
        if (ide.roots().isEmpty()) {
            return new LaunchPlan.Blocked(MavenDetectiveBundle.message("launch.reason.not.loaded"));
        }
        Set<ReactorModule> roots = new LinkedHashSet<>();
        Set<ReactorModule> modules = new LinkedHashSet<>();
        for (Path pom : request.poms()) {
            ReactorModule build = rootOf(pom, ide.roots());
            if (build == null) {
                return new LaunchPlan.Blocked(MavenDetectiveBundle.message("launch.reason.not.a.module", pom));
            }
            roots.add(build);
            modules.add(build.find(pom));
        }
        if (modules.isEmpty()) {
            return new LaunchPlan.Blocked(MavenDetectiveBundle.message("launch.reason.no.module"));
        }
        if (roots.size() > 1) {
            return new LaunchPlan.Blocked(MavenDetectiveBundle.message("launch.reason.several.roots", artifactIds(roots)));
        }
        ReactorModule root = roots.iterator().next();
        List<ReactorModule> chosen = new ArrayList<>(modules);
        LaunchPlaceholders.Resolved resolved = LaunchPlaceholders.resolve(command, root,
                request.target() == LaunchTarget.ROOT ? List.of(root) : chosen, ide.editor(), request.values());
        if (resolved.reason() != null) {
            return new LaunchPlan.Blocked(resolved.reason());
        }
        if (!resolved.open().isEmpty()) {
            return new LaunchPlan.Blocked(MavenDetectiveBundle.message("launch.reason.open", names(resolved.open())), resolved.open());
        }
        return new LaunchPlanner(request, ide, root, chosen, resolved.command()).plan();
    }

    /** Root-Build mit dieser POM, sonst {@code null}. */
    static @Nullable ReactorModule rootOf(Path pom, List<ReactorModule> roots) {
        for (ReactorModule r : roots) {
            if (r.find(pom) != null) {
                return r;
            }
        }
        return null;
    }

    private static String names(List<LaunchPlaceholders.Open> open) {
        List<String> names = new ArrayList<>();
        for (LaunchPlaceholders.Open o : open) {
            names.add("$" + o.name() + "$");
        }
        return String.join(", ", names);
    }

    private static String artifactIds(Iterable<ReactorModule> modules) {
        List<String> names = new ArrayList<>();
        for (ReactorModule m : modules) {
            names.add(m.artifactId());
        }
        return String.join(", ", names);
    }

    /**
     * Plan für einen Eintrag des Popups oder einen Favoriten.
     *
     * @param target  {@code null}: Die IDE hat noch kein Ziel
     * @param plugins Plugins der gewählten Module
     */
    static @NotNull LaunchPlan plan(@NotNull GoalEntry entry, @Nullable GoalTarget target, @NotNull GoalPlugins plugins,
                                    @NotNull LaunchContext ide) {
        if (entry instanceof GoalEntry.Command command && command.command().open()) {
            return new LaunchPlan.Blocked(MavenDetectiveBundle.message("launch.reason.quote"));
        }
        return plan(LaunchRequest.of(entry, target, plugins), ide);
    }

    private LaunchPlan plan() {
        String incomplete = args.optionWithoutValue();
        if (incomplete != null) {
            return new LaunchPlan.Blocked(MavenDetectiveBundle.message("launch.reason.option.value", incomplete));
        }
        String title = request.title() != null ? request.title() : new RunCommand("").args(args.list()).toString().trim();
        Map<String, Boolean> profiles = profiles(ide.importProfiles(), args.takeProfiles(), request.profiles());
        boolean nonRecursive = ide.options().nonRecursive() || args.has("-N", "--non-recursive");
        boolean everything = request.target() == LaunchTarget.ROOT || modules.contains(root);
        boolean ownSelection = args.selectsProjects() || args.namesPom();
        if (args.goals().isEmpty() && !args.needsNoGoal() && !args.namesPom() && !hasDefaultGoal(everything, ownSelection)) {
            return new LaunchPlan.Blocked(MavenDetectiveBundle.message("launch.reason.no.goal"));
        }
        ReactorModule start = root;
        if (!ownSelection && !everything && nonRecursive) {
            // „-N -pl :a“ scheitert in Maven 3: Ohne Rekursion kennt es nur die POM des Startordners
            if (request.target() != LaunchTarget.MODULE || modules.size() > 1) {
                return new LaunchPlan.Blocked(args.has("-N", "--non-recursive") ? MavenDetectiveBundle.message("launch.reason.non.recursive")
                        : MavenDetectiveBundle.message("launch.reason.non.recursive.setting"));
            }
            start = modules.get(0);
        } else if (!ownSelection && !everything) {
            args.add("-pl", String.join(",", selection()));
            addNeighbours();
        }
        MavenOptions options = ide.options().withoutPlanned(addSwitches());
        if (args.names(MavenOption.THREADS)) {
            options = options.withoutThreads();
        }
        String pom = args.namesPom() ? null : start.otherPomName();
        RunCommand command = RunCommand.of(ide.executable(), args.list(), List.of(), pom, profiles, options);
        if (ide.windowsShell() && command.length() > MAX_WINDOWS_LINE - RESERVED_WINDOWS_CHARS) {
            return new LaunchPlan.Blocked(MavenDetectiveBundle.message("launch.reason.too.long", command.length()));
        }
        return new LaunchPlan.Ready(start.directory(), pom, args.list(), profiles, options, command.toString(),
                name(ownSelection, everything, nonRecursive, title));
    }

    /**
     * Kann ein Modul des Laufs das Goal nennen, das im Befehl fehlt? Maven fragt das Root, und wenn das nicht dabei ist, das
     * erste Modul, das es baut. Welches das ist, zeigt erst die Reihenfolge des Builds; darüber entscheidet dann Maven.
     */
    private boolean hasDefaultGoal(boolean everything, boolean ownSelection) {
        if (everything && !ownSelection) {
            return root.defaultGoal();
        }
        boolean onlyChosen = !ownSelection && request.target() == LaunchTarget.MODULE;
        for (ReactorModule module : onlyChosen ? modules : List.of(root)) {
            for (ReactorModule m : module.withDescendants()) {
                if (m.defaultGoal()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** {@code -am} bzw. {@code -amd} des Ziels; im Befehl kann es schon stehen. */
    private void addNeighbours() {
        if (request.target() == LaunchTarget.WITH_REQUIRED) {
            args.addOnce("-am", "--also-make");
        } else if (request.target() == LaunchTarget.WITH_DEPENDENTS) {
            args.addOnce("-amd", "--also-make-dependents");
        }
    }

    /** Gewählte Module samt Untermodulen. */
    private Set<String> selection() {
        Set<String> out = new LinkedHashSet<>();
        for (ReactorModule module : modules) {
            for (ReactorModule m : module.withDescendants()) {
                out.add(selectors.selector(m));
            }
        }
        return out;
    }

    /**
     * Jedes Profil einmal, spätere Angaben gewinnen: Steht es zweimal mit verschiedenem Zustand da, entscheiden
     * Maven 3 und 4 verschieden.
     */
    private static Map<String, Boolean> profiles(Map<String, Boolean> imported, Map<String, Boolean> command,
                                                 Map<String, Boolean> chosen) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (Map<String, Boolean> source : List.of(imported, command, chosen)) {
            source.forEach((id, on) -> {
                out.keySet().removeIf(known -> !known.equals(id) && profileId(known).equals(profileId(id)));
                out.put(id, on);
            });
        }
        return out;
    }

    /** Ohne das {@code ?}, mit dem ein Profil fehlen darf ({@code -P?ci}). */
    private static String profileId(String profile) {
        return profile.startsWith("?") ? profile.substring(1) : profile;
    }

    /** Schreibt die Schalter in den Befehl und liefert die {@code -D} des Runners, die daneben gelten. */
    private Map<String, String> addSwitches() {
        MavenOptions configured = ide.options();
        Map<String, String> properties = new LinkedHashMap<>(configured.properties());
        properties.keySet().removeIf(name -> args.property(name) != null);
        LaunchSwitches.State skip = request.switches().skipTests();
        if (skip == LaunchSwitches.State.OFF) {
            args.removeProperty(SKIP_TESTS);
            args.removeProperty(SKIP_TEST_COMPILE);
            properties.keySet().removeAll(List.of(SKIP_TESTS, SKIP_TEST_COMPILE));
        } else if (skip == LaunchSwitches.State.ON) {
            properties.remove(SKIP_TESTS);
            if (!"true".equals(args.property(SKIP_TESTS))) {
                args.removeProperty(SKIP_TESTS);
                args.add("-D" + SKIP_TESTS);
            }
        } else if (configured.skipTests() && args.property(SKIP_TESTS) == null) {
            args.add("-D" + SKIP_TESTS);
        }
        addSwitch(request.switches().offline(), configured.offline(), "-o", "--offline");
        if (request.switches().updateSnapshots() == LaunchSwitches.State.ON) {
            args.remove("-nsu", "--no-snapshot-updates");
        }
        addSwitch(request.switches().updateSnapshots(), configured.updateSnapshots(), "-U", "--update-snapshots");
        if (!configured.failure().isEmpty()
                && !args.has("-ff", "--fail-fast", "-fae", "--fail-at-end", "-fn", "--fail-never")) {
            args.add(configured.failure());
        }
        if (!configured.checksums().isEmpty() && !args.has("-C", "--strict-checksums", "-c", "--lax-checksums")) {
            args.add(configured.checksums());
        }
        return properties;
    }

    private void addSwitch(LaunchSwitches.State state, boolean configured, String flag, String longForm) {
        if (state == LaunchSwitches.State.OFF) {
            args.remove(flag, longForm);
        } else if (state == LaunchSwitches.State.ON || configured) {
            args.addOnce(flag, longForm);
        }
    }

    /** Ziel und Befehl; der Name, den IntelliJ sonst vergibt, richtet sich nach dem Ordner und hieße immer wie das Root. */
    private @Nls String name(boolean ownSelection, boolean everything, boolean nonRecursive, String title) {
        String target = ownSelection ? selectors.label(root) : everything ? LaunchLabels.root(root, selectors, nonRecursive)
                : LaunchLabels.modules(LaunchLabels.names(modules, selectors), request.target());
        return MavenDetectiveBundle.message("launch.name", target, title);
    }
}
