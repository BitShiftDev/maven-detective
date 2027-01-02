package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Welche Module ein fertiger Plan baut, gleich ob das Ziel sie wählt oder der Befehl. Eher zu viele als zu wenige: Wo Maven 3
 * und 4 verschieden wählen, zählen alle. Rechnet nur, liest nichts.
 */
final class BuiltModules {

    /** Damit ist nicht sicher, was gebaut wird oder welche Profile es gibt. */
    private static final List<MavenOption> UNCERTAIN = List.of(MavenOption.RESUME, MavenOption.RESUME_FROM, MavenOption.AT_FILE,
            MavenOption.SETTINGS, MavenOption.GLOBAL_SETTINGS, MavenOption.PROJECT_SETTINGS, MavenOption.INSTALLATION_SETTINGS);
    private static final List<MavenOption> SELECTION = List.of(MavenOption.PROJECTS, MavenOption.FILE, MavenOption.NON_RECURSIVE,
            MavenOption.ALSO_MAKE, MavenOption.ALSO_MAKE_DEPENDENTS);

    private final MavenArguments args;
    private final Path directory;
    private final Map<Path, KnownProfiles.Module> known;

    private BuiltModules(MavenArguments args, Path directory, Map<Path, KnownProfiles.Module> known) {
        this.args = args;
        this.directory = directory;
        this.known = known;
    }

    /** @return {@code null}: lässt sich nicht sicher sagen */
    static @Nullable Set<ReactorModule> of(@NotNull LaunchPlan.Ready plan, @NotNull LaunchContext ide, @NotNull KnownProfiles profiles) {
        return new BuiltModules(new MavenArguments(plan.goals()), plan.directory(), profiles.modules()).of(plan, ide);
    }

    private @Nullable Set<ReactorModule> of(LaunchPlan.Ready plan, LaunchContext ide) {
        boolean ownFile = args.namesPom() || args.names(MavenOption.FILE);
        boolean ownProjects = args.selectsProjects() || args.names(MavenOption.PROJECTS);
        boolean required = args.names(MavenOption.ALSO_MAKE);
        boolean dependents = args.names(MavenOption.ALSO_MAKE_DEPENDENTS);
        ReactorModule start = ownFile ? namedByFile(ide.roots()) : in(ide.roots(), plan.pomFileName() == null
                ? directory.resolve(ReactorModule.DEFAULT_POM) : directory.resolve(plan.pomFileName()));
        ReactorModule root = start == null ? null : LaunchPlanner.rootOf(start.pom(), ide.roots());
        if (root == null || namesAny(args, UNCERTAIN)) {
            return null;
        }
        MavenArguments file = new MavenArguments(ide.mavenConfig(root));
        if (namesAny(file, UNCERTAIN) || namesAny(file, SELECTION)) {
            return null;
        }
        if ((ownFile || start != root) && (ownProjects || required || dependents)) {
            return null;   // Maven 4 sucht dann auch außerhalb des Ordners, Maven 3 nicht
        }
        boolean recursive = !plan.options().nonRecursive() && !args.names(MavenOption.NON_RECURSIVE);
        Set<ReactorModule> out = new LinkedHashSet<>();
        for (ReactorModule m : ownProjects ? selected(root) : List.of(start)) {
            out.addAll(recursive ? m.withDescendants() : List.of(m));
        }
        if (out.isEmpty() || dependents && !addDependents(out, root) || required && !addRequired(out, root)) {
            return null;
        }
        return out;
    }

    private static boolean namesAny(MavenArguments args, List<MavenOption> options) {
        for (MavenOption option : options) {
            if (args.names(option)) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable ReactorModule in(List<ReactorModule> roots, Path pom) {
        for (ReactorModule root : roots) {
            ReactorModule found = root.find(pom);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private @Nullable ReactorModule namedByFile(List<ReactorModule> roots) {
        List<String> values = args.values(MavenOption.FILE);
        Path named = values.size() == 1 ? path(values.get(0)) : null;
        if (named == null) {
            return null;
        }
        ReactorModule pom = in(roots, named);
        return pom != null ? pom : in(roots, named.resolve(ReactorModule.DEFAULT_POM));
    }

    private @Nullable Path path(String relative) {
        try {
            return directory.resolve(relative).normalize();
        } catch (InvalidPathException ignored) {
            return null;
        }
    }

    /** Die Module in {@code -pl}; leer, wenn eines nicht eindeutig oder ausgeschlossen ist. */
    private List<ReactorModule> selected(ReactorModule root) {
        Set<ReactorModule> out = new LinkedHashSet<>();
        for (String value : args.values(MavenOption.PROJECTS)) {
            for (String selector : value.split(",")) {
                ReactorModule found = bySelector(selector.trim(), root);
                if (found == null) {
                    return List.of();
                }
                out.add(found);
            }
        }
        return List.copyOf(out);
    }

    /** {@code :artifactId}, {@code groupId:artifactId} oder ein Ordner; {@code !a}, {@code -a} und {@code ?a} sind keines davon. */
    private @Nullable ReactorModule bySelector(String selector, ReactorModule root) {
        int colon = selector.indexOf(':');
        Path path = colon < 0 ? path(selector) : null;
        ReactorModule out = null;
        for (ReactorModule m : root.withDescendants()) {
            boolean matches = colon < 0 ? path != null && (path.equals(m.directory()) || path.equals(m.pom()))
                    : (colon == 0 || selector.substring(0, colon).equals(m.groupId())) && selector.substring(colon + 1).equals(m.artifactId());
            if (matches && out != null) {
                return null;
            }
            out = matches ? m : out;
        }
        return out;
    }

    private @Nullable Set<Path> needs(ReactorModule module) {
        KnownProfiles.Module found = known.get(module.pom());
        return found == null ? null : found.needs();
    }

    /** {@code false}: Von einem Modul ist nicht bekannt, was es braucht. */
    private boolean addRequired(Set<ReactorModule> built, ReactorModule root) {
        Map<Path, ReactorModule> byPom = new HashMap<>();
        for (ReactorModule m : root.withDescendants()) {
            byPom.put(m.pom(), m);
        }
        Deque<ReactorModule> open = new ArrayDeque<>(built);
        while (!open.isEmpty()) {
            Set<Path> needs = needs(open.remove());
            if (needs == null) {
                return false;
            }
            for (Path pom : needs) {
                ReactorModule needed = byPom.get(pom);
                if (needed != null && built.add(needed)) {
                    open.add(needed);
                }
            }
        }
        return true;
    }

    /** {@code false}: Von einem Modul ist nicht bekannt, was es braucht. */
    private boolean addDependents(Set<ReactorModule> built, ReactorModule root) {
        List<ReactorModule> all = root.withDescendants();
        Set<Path> poms = new HashSet<>();
        for (ReactorModule m : built) {
            poms.add(m.pom());
        }
        boolean grown = true;
        while (grown) {
            grown = false;
            for (ReactorModule m : all) {
                Set<Path> needs = needs(m);
                if (needs == null) {
                    return false;
                }
                if (!poms.contains(m.pom()) && !Collections.disjoint(needs, poms)) {
                    poms.add(m.pom());
                    built.add(m);
                    grown = true;
                }
            }
        }
        return true;
    }
}
