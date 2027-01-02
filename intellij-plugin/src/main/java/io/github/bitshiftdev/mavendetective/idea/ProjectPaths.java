package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Set;
import java.util.TreeSet;

/**
 * Pfade für den Workspace, relativ zum Projekt: Der Ordner darf umziehen.
 *
 * @param base Ordner des Projekts; {@code null}: Es hat keinen, dann bleiben Pfade, wie sie sind
 */
record ProjectPaths(@Nullable Path base) {

    /** Mit {@code /}; auf einem anderen Laufwerk der ganze Pfad. */
    @NotNull String relative(@NotNull Path path) {
        Path out = path;
        if (base != null) {
            try {
                out = base.relativize(path);
            } catch (IllegalArgumentException ignored) {
                // Kein gemeinsamer Anfang: Der ganze Pfad sagt, was gemeint ist
            }
        }
        return out.toString().replace('\\', '/');
    }

    /** {@code null}: auf diesem Betriebssystem kein Pfad. */
    @Nullable Path absolute(@NotNull String relative) {
        try {
            return base == null ? Path.of(relative) : base.resolve(relative).normalize();
        } catch (InvalidPathException ignored) {
            return null;
        }
    }

    /** Wofür ein Goal mit diesem Ziel läuft. */
    @NotNull GoalRun.Scope scope(@NotNull GoalTarget target, @NotNull LaunchContext ide) {
        Set<String> out = new TreeSet<>();
        for (Path pom : target.poms()) {
            ReactorModule root = target.target() == LaunchTarget.ROOT ? LaunchPlanner.rootOf(pom, ide.roots()) : null;
            out.add(relative(root == null ? pom : root.pom()));
        }
        return new GoalRun.Scope(target.target(), new ArrayList<>(out));
    }
}
