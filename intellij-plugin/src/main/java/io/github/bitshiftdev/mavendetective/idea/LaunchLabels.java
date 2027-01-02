package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Wie Ziel und Module eines Laufs heißen: gleich im Popup, das ihn startet, und im Namen des Laufs. */
final class LaunchLabels {

    /** So viele Module stehen einzeln da. */
    private static final int NAMED_MODULES = 3;

    private LaunchLabels() {
    }

    /**
     * @param names   gewählte Module, wie {@link ModuleSelectors#label} sie nennt
     * @param target  Ziel außer {@link LaunchTarget#ROOT}
     */
    static @Nls @NotNull String modules(@NotNull List<String> names, @NotNull LaunchTarget target) {
        String text = String.join(", ", names.subList(0, Math.min(names.size(), NAMED_MODULES)));
        if (names.size() > NAMED_MODULES) {
            text = MavenDetectiveBundle.message("launch.target.more", text, names.size() - NAMED_MODULES);
        }
        return switch (target) {
            case WITH_REQUIRED -> MavenDetectiveBundle.message("launch.target.required", text);
            case WITH_DEPENDENTS -> MavenDetectiveBundle.message("launch.target.dependents", text);
            case MODULE, ROOT -> text;
        };
    }

    /** Der ganze Build; ohne Untermodule oder ohne Rekursion ({@code -N}) ist das nur das Root. */
    static @Nls @NotNull String root(@NotNull ReactorModule root, @NotNull ModuleSelectors selectors, boolean nonRecursive) {
        String name = selectors.label(root);
        return nonRecursive || root.modules().isEmpty() ? name : MavenDetectiveBundle.message("launch.target.root", name);
    }

    static @NotNull List<String> names(@NotNull List<ReactorModule> modules, @NotNull ModuleSelectors selectors) {
        List<String> names = new ArrayList<>();
        for (ReactorModule m : modules) {
            names.add(selectors.label(m));
        }
        return names;
    }

    /**
     * Ordner eines Laufs: unter dem Namen des Projekts, wenn er darin liegt ({@code shop/service}), sonst der ganze Pfad.
     *
     * @param project Ordner des Projekts; {@code null}: hat keinen
     */
    static @NotNull String folder(@NotNull Path directory, @Nullable Path project) {
        Path above = project == null ? null : project.getParent();
        return above == null || !directory.startsWith(project) ? directory.toString() : above.relativize(directory).toString();
    }
}
