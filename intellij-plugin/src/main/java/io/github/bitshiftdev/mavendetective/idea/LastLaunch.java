package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Der letzte Start eines Goals, so wie er sich wiederholen lässt.
 *
 * @param name     Ziel und Befehl, oder Name der Run-Konfiguration; Geheimnisse maskiert
 * @param executor Kennung von „Run“ oder „Debug“ in der IDE
 * @param run      dafür zählt das Ergebnis; {@code null}: Der Befehl enthält ein Geheimnis
 * @param plan     genau das startet wieder, mit den Werten der Platzhalter von damals; {@code null}: Run-Konfiguration, sie
 *                 startet, wie sie dann gespeichert ist
 */
record LastLaunch(@NotNull String name, @NotNull String executor, @Nullable GoalRun run, LaunchPlan.@Nullable Ready plan) {

    static @NotNull LastLaunch configuration(@NotNull SavedGoal goal, @NotNull String executor) {
        return new LastLaunch(goal.name(), executor, GoalRun.configuration(goal), null);
    }

    /** Kennung der Run-Konfiguration; {@code null}: Es war keine. */
    @Nullable String configurationId() {
        return plan == null && run != null ? run.goal().value() : null;
    }

    /** Derselbe Start, wenn die Run-Konfiguration {@code before} jetzt anders heißt. */
    @NotNull LastLaunch renamed(@NotNull SavedGoal before, @NotNull SavedGoal after) {
        return before.value().equals(configurationId()) ? configuration(after, executor) : this;
    }

    /** Ein Geheimnis gehört nicht auf die Platte; der Start lässt sich dann nur wiederholen, bis das Projekt schließt. */
    boolean isStorable() {
        return plan == null || !plan.hasSecret();
    }
}
