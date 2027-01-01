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
 * Ein Ziel, das im Popup „Goal ausführen“ zur Wahl steht.
 *
 * @param poms  gewählte Module, beim ganzen Build genügt das Root
 * @param label was gebaut wird, zum Beispiel „shop-service mit benötigten Modulen“
 */
record GoalTarget(@NotNull LaunchTarget target, @NotNull List<Path> poms, @Nls @NotNull String label) {

    /**
     * Ziele für die Auswahl. Ohne Modul ist es jeder Root-Build. Nur ein Ziel gibt es, wenn das Root selbst gewählt ist,
     * denn dann bauen alle dasselbe, und wenn die Module nicht zu einem Build gehören; warum sie nicht gehen, sagt der
     * {@link LaunchPlanner}.
     *
     * @param poms POMs der gewählten Module
     * @return leer, solange die IDE das Projekt nicht geladen hat
     */
    static @NotNull List<GoalTarget> of(@NotNull List<Path> poms, @NotNull LaunchContext ide) {
        List<GoalTarget> out = new ArrayList<>();
        boolean nonRecursive = ide.options().nonRecursive();
        if (ide.roots().isEmpty()) {
            return out;
        }
        if (poms.isEmpty()) {
            for (ReactorModule root : ide.roots()) {
                out.add(new GoalTarget(LaunchTarget.ROOT, List.of(root.pom()),
                        LaunchLabels.root(root, new ModuleSelectors(root), nonRecursive)));
            }
            return out;
        }
        Map<ReactorModule, ModuleSelectors> selectors = new LinkedHashMap<>();
        Set<String> names = new LinkedHashSet<>();
        for (Path pom : poms) {
            ReactorModule root = LaunchPlanner.rootOf(pom, ide.roots());
            if (root == null) {
                return List.of(new GoalTarget(LaunchTarget.MODULE, poms, String.valueOf(pom)));
            }
            names.add(selectors.computeIfAbsent(root, ModuleSelectors::new).label(root.find(pom)));
        }
        List<String> modules = new ArrayList<>(names);
        if (selectors.size() > 1) {
            return List.of(new GoalTarget(LaunchTarget.MODULE, poms, LaunchLabels.modules(modules, LaunchTarget.MODULE)));
        }
        ReactorModule root = selectors.keySet().iterator().next();
        if (!poms.contains(root.pom())) {
            for (LaunchTarget target : List.of(LaunchTarget.MODULE, LaunchTarget.WITH_REQUIRED, LaunchTarget.WITH_DEPENDENTS)) {
                out.add(new GoalTarget(target, poms, LaunchLabels.modules(modules, target)));
            }
        }
        out.add(new GoalTarget(LaunchTarget.ROOT, poms, LaunchLabels.root(root, selectors.get(root), nonRecursive)));
        return out;
    }

    /** Dasselbe Ziel, auch wenn es nach einem Import anders heißt. */
    boolean sameAs(@Nullable GoalTarget other) {
        return other != null && target == other.target && poms.equals(other.poms);
    }
}
