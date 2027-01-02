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
    /** Der Befehl, wie ihn der Nutzer will; alles Weitere kommt in {@link #args} dazu. */
    private final MavenArguments typed;
    private final EffectiveCommand effective;
    private final MavenArguments args;

    private LaunchPlanner(LaunchRequest request, LaunchContext ide, ReactorModule root, List<ReactorModule> modules,
                          List<String> command) {
        this.request = request;
        this.ide = ide;
        this.root = root;
        this.selectors = new ModuleSelectors(root);
        this.modules = modules;
        this.typed = new MavenArguments(command);
        this.effective = new EffectiveCommand(command, ide, ide.mavenConfig(root), new LaunchChoice(request.switches(), request.profiles()));
        this.args = effective.args();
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
     * @param request aus {@link LaunchRequest#of}
     */
    static @NotNull LaunchPlan plan(@NotNull GoalEntry entry, @NotNull LaunchRequest request, @NotNull LaunchContext ide) {
        if (entry instanceof GoalEntry.Command command && command.command().open()) {
            return new LaunchPlan.Blocked(MavenDetectiveBundle.message("launch.reason.quote"));
        }
        return plan(request, ide);
    }

    private LaunchPlan plan() {
        String incomplete = typed.optionWithoutValue();
        if (incomplete != null) {
            return new LaunchPlan.Blocked(MavenDetectiveBundle.message("launch.reason.option.value", incomplete));
        }
        String title = request.title() != null ? request.title() : new RunCommand("").args(typed.list()).toString().trim();
        Map<String, Boolean> profiles = effective.profiles();
        boolean nonRecursive = ide.options().nonRecursive() || args.has("-N", "--non-recursive");
        boolean everything = request.target() == LaunchTarget.ROOT || modules.contains(root);
        boolean ownSelection = args.selectsProjects() || args.namesPom();
        if (args.goals().isEmpty() && !args.needsNoGoal() && !args.namesPom() && !hasDefaultGoal(everything, ownSelection)) {
            return new LaunchPlan.Blocked(MavenDetectiveBundle.message("launch.reason.no.goal"));
        }
        ReactorModule start = root;
        Map<Path, String> needed = new LinkedHashMap<>();
        if (!ownSelection && !everything && nonRecursive) {
            // „-N -pl :a“ scheitert in Maven 3: Ohne Rekursion kennt es nur die POM des Startordners
            if (request.target() != LaunchTarget.MODULE || modules.size() > 1) {
                return new LaunchPlan.Blocked(args.has("-N", "--non-recursive") ? MavenDetectiveBundle.message("launch.reason.non.recursive")
                        : MavenDetectiveBundle.message("launch.reason.non.recursive.setting"));
            }
            start = modules.get(0);
        } else if (!ownSelection && !everything) {
            needed.put(root.pom(), selectors.selector(root));
            needed.putAll(selection());
            args.add("-pl", String.join(",", selection().values()));
            addNeighbours();
        }
        needed.putIfAbsent(start.pom(), selectors.selector(start));
        effective.addSwitches();
        MavenOptions options = ide.options().withoutPlanned(effective.properties());
        if (args.names(MavenOption.THREADS)) {
            options = options.withoutThreads();
        }
        String pom = args.namesPom() ? null : start.otherPomName();
        RunCommand command = RunCommand.of(ide.executable(), args.list(), List.of(), pom, profiles, options);
        if (ide.windowsShell() && command.length() > MAX_WINDOWS_LINE - RESERVED_WINDOWS_CHARS) {
            return new LaunchPlan.Blocked(MavenDetectiveBundle.message("launch.reason.too.long", command.length()));
        }
        return new LaunchPlan.Ready(start.directory(), pom, args.list(), profiles, options, command.toString(),
                name(ownSelection, everything, nonRecursive, title), needed);
    }

    /**
     * Warum sich ein Plan von früher nicht wiederholen lässt: Die IDE hat das Projekt noch nicht geladen, oder es gibt ein Modul
     * nicht mehr. {@code null}: Es geht.
     */
    static @Nls @Nullable String whyNotAgain(@NotNull LaunchPlan.Ready plan, @NotNull LaunchContext ide) {
        if (ide.roots().isEmpty()) {
            return MavenDetectiveBundle.message("launch.reason.not.loaded");
        }
        Path first = plan.modules().keySet().iterator().next();
        ReactorModule root = rootOf(first, ide.roots());
        ReactorModule start = root == null ? null : root.find(first);
        ModuleSelectors selectors = start == null ? null : new ModuleSelectors(start);
        for (Map.Entry<Path, String> needed : plan.modules().entrySet()) {
            ReactorModule module = start == null ? null : start.find(needed.getKey());
            // Heißt ein Modul im Befehl inzwischen anders, fände Maven es unter dem alten Namen nicht
            if (module == null || module != start && !selectors.selector(module).equals(needed.getValue())) {
                String selector = needed.getValue();
                return MavenDetectiveBundle.message("goal.repeat.module.gone", selector.startsWith(":") ? selector.substring(1) : selector);
            }
        }
        return null;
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

    /** Gewählte Module samt Untermodulen und wie sie in {@code -pl} heißen; Schlüssel ist die POM. */
    private Map<Path, String> selection() {
        Map<Path, String> out = new LinkedHashMap<>();
        for (ReactorModule module : modules) {
            for (ReactorModule m : module.withDescendants()) {
                out.put(m.pom(), selectors.selector(m));
            }
        }
        return out;
    }

    /** Ziel und Befehl; der Name, den IntelliJ sonst vergibt, richtet sich nach dem Ordner und hieße immer wie das Root. */
    private @Nls String name(boolean ownSelection, boolean everything, boolean nonRecursive, String title) {
        String target = ownSelection ? selectors.label(root) : everything ? LaunchLabels.root(root, selectors, nonRecursive)
                : LaunchLabels.modules(LaunchLabels.names(modules, selectors), request.target());
        return MavenDetectiveBundle.message("launch.name", target, title);
    }
}
