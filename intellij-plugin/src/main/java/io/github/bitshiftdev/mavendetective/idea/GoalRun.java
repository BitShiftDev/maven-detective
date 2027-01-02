package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Ein Goal für bestimmte Module. Nur dafür gilt ein Ergebnis: {@code verify} für ein Modul und {@code verify} für den ganzen
 * Build sind verschiedene Läufe.
 *
 * @param scope {@code null}: Run-Konfiguration, sie bringt ihre Module selbst mit
 */
record GoalRun(@NotNull SavedGoal goal, @Nullable Scope scope) {

    /**
     * Was gebaut wird. Der ganze Build ist derselbe, gleich welches Modul beim Start gewählt war.
     *
     * @param modules POMs, sortiert, wie {@link ProjectPaths#relative} sie schreibt
     */
    record Scope(@NotNull LaunchTarget target, @NotNull List<String> modules) {
    }

    static @NotNull GoalRun configuration(@NotNull SavedGoal goal) {
        return new GoalRun(goal, null);
    }

    boolean sameAs(@NotNull GoalRun other) {
        return goal.sameAs(other.goal) && (scope == null ? other.scope == null : scope.equals(other.scope));
    }

    /** Derselbe Lauf unter neuem Namen, wenn er zu {@code before} gehört. */
    @NotNull GoalRun renamed(@NotNull SavedGoal before, @NotNull SavedGoal after) {
        return goal.sameAs(before) ? new GoalRun(after, scope) : this;
    }
}
