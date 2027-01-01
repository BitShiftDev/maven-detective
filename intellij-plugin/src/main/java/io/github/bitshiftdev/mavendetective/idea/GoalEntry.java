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

    /**
     * Goal eines Plugins; läuft für das gewählte Ziel. Gestartet wird es mit vollen Koordinaten: Das Präfix kennt Maven
     * nur in Modulen, die das Plugin verwenden, im Root oder mit {@code -am} scheiterte es.
     *
     * @param origin woran der Nutzer das Plugin erkennt: das Präfix, mit Version oder Gruppe, wenn es sonst nicht eindeutig ist
     */
    record PluginGoal(@NotNull PluginId plugin, @NotNull String prefix, @NotNull String goal, @NotNull String origin) implements GoalEntry {

        @Override
        public @NotNull String name() {
            return prefix + ":" + goal;
        }

        /** So versteht es Maven in jedem Modul. */
        @NotNull String command() {
            return plugin.coordinates() + ":" + goal;
        }
    }

    /** Plugin, das nicht im lokalen Repository liegt. Es lässt sich nicht starten, sondern laden; danach sind seine Goals da. */
    record MissingPlugin(@NotNull PluginId plugin) implements GoalEntry {

        @Override
        public @NotNull String name() {
            return plugin.artifactId();
        }
    }
}
