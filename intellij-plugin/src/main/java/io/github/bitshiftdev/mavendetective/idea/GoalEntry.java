package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Was sich im Popup „Goal ausführen“ starten lässt. */
sealed interface GoalEntry {

    /** Name in der Liste; ihn findet die Suche. */
    @NotNull String name();

    /** So merkt sich das Projekt den Eintrag; {@code null}: gar nicht. */
    @Nullable SavedGoal saved();

    /** Phase eines Lebenszyklus; läuft für das gewählte Ziel. */
    record Phase(@NotNull String name) implements GoalEntry {

        @Override
        public @NotNull SavedGoal saved() {
            return SavedGoal.phase(name);
        }
    }

    /**
     * Gespeicherte Maven-Run-Konfiguration; läuft, wie sie gespeichert ist, ohne das gewählte Ziel.
     *
     * @param id Kennung in der IDE, auch bei gleichen Namen in verschiedenen Ordnern eindeutig
     */
    record Configuration(@NotNull String id, @NotNull String name) implements GoalEntry {

        @Override
        public @NotNull SavedGoal saved() {
            return SavedGoal.configuration(id, name);
        }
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

        @Override
        public @NotNull SavedGoal saved() {
            return SavedGoal.pluginGoal(plugin, goal, name());
        }

        /** So versteht es Maven in jedem Modul. */
        @NotNull String command() {
            return plugin.coordinates() + ":" + goal;
        }
    }

    /** Ganzer Befehl, getippt, gemerkt oder vorgeschlagen; läuft für das gewählte Ziel. Der Name zeigt Geheimnisse maskiert. */
    record Command(@NotNull TypedCommand command) implements GoalEntry {

        static @NotNull Command of(@NotNull String text) {
            return new Command(TypedCommand.of(text));
        }

        @Override
        public @NotNull String name() {
            return command.shown();
        }

        /** Ein Geheimnis gehört nicht auf die Platte, und ein Befehl mit offenem Anführungszeichen startet nie. */
        @Override
        public @Nullable SavedGoal saved() {
            return command.open() || command.hasSecret() ? null : SavedGoal.command(command.text());
        }

        /** Derselbe Befehl ist derselbe Eintrag, auch wenn beim Tippen noch ein Leerzeichen dahinter steht. */
        @Override
        public boolean equals(Object other) {
            return other instanceof Command c && command.text().equals(c.command.text());
        }

        @Override
        public int hashCode() {
            return command.text().hashCode();
        }
    }

    /** Plugin, das nicht im lokalen Repository liegt. Es lässt sich nicht starten, sondern laden; danach sind seine Goals da. */
    record MissingPlugin(@NotNull PluginId plugin) implements GoalEntry {

        @Override
        public @NotNull String name() {
            return plugin.artifactId();
        }

        @Override
        public @Nullable SavedGoal saved() {
            return null;
        }
    }

    /** Gemerktes Plugin-Goal, das die gewählten Module nicht kennen; steht mit dem Grund in der Liste und startet nicht. */
    record Unavailable(@NotNull SavedGoal saved, @Nls @NotNull String reason) implements GoalEntry {

        @Override
        public @NotNull String name() {
            return saved.name();
        }
    }
}
