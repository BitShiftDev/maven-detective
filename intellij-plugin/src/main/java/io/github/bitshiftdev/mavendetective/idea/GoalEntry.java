package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;

/** Was sich im Popup „Goal ausführen“ starten lässt. */
sealed interface GoalEntry {

    /** Name in der Liste; ihn findet die Suche. */
    @NotNull String name();

    /** Phase eines Lebenszyklus; läuft für das gewählte Ziel. */
    record Phase(@NotNull String name) implements GoalEntry {
    }

    /**
     * Gespeicherte Maven-Run-Konfiguration; läuft, wie sie gespeichert ist, ohne das gewählte Ziel.
     *
     * @param id Kennung in der IDE, auch bei gleichen Namen in verschiedenen Ordnern eindeutig
     */
    record Configuration(@NotNull String id, @NotNull String name) implements GoalEntry {
    }
}
