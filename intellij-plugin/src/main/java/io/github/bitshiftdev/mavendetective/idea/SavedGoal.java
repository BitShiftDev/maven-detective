package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;

/**
 * Ein Eintrag des Popups, wie ihn sich das Projekt merkt: ohne Ziel und, bei einem Plugin-Goal, ohne Version, damit er
 * nach einem Update weiter gilt.
 *
 * @param value woran der Eintrag wiederzuerkennen ist, je nach {@link Kind}
 * @param name  steht in der Liste, solange nichts Neueres bekannt ist
 */
record SavedGoal(@NotNull Kind kind, @NotNull String value, @NotNull String name) {

    /** Der Name steht so in der Datei. */
    enum Kind {
        /** {@code value} ist der Name der Phase. */
        PHASE,
        /** {@code value} ist {@code groupId:artifactId:goal}. */
        PLUGIN_GOAL,
        /** {@code value} ist die Kennung der Run-Konfiguration in der IDE. */
        CONFIGURATION,
        /** {@code value} ist der getippte Befehl ohne {@code mvn}. */
        COMMAND
    }

    static @NotNull SavedGoal phase(@NotNull String name) {
        return new SavedGoal(Kind.PHASE, name, name);
    }

    static @NotNull SavedGoal configuration(@NotNull String id, @NotNull String name) {
        return new SavedGoal(Kind.CONFIGURATION, id, name);
    }

    static @NotNull SavedGoal pluginGoal(@NotNull PluginId plugin, @NotNull String goal, @NotNull String name) {
        return new SavedGoal(Kind.PLUGIN_GOAL, plugin.ga() + ":" + goal, name);
    }

    static @NotNull SavedGoal command(@NotNull String text) {
        return new SavedGoal(Kind.COMMAND, text, text);
    }

    /**
     * Derselbe Eintrag, auch wenn er inzwischen anders heißt. Ein getipptes {@code versions:set} ist das Goal des Plugins,
     * auch wenn es in einem Modul getippt wurde, das dieses Plugin nicht kennt.
     */
    boolean sameAs(@NotNull SavedGoal other) {
        return kind == other.kind && value.equals(other.value) || isTyped(other) || other.isTyped(this);
    }

    private boolean isTyped(SavedGoal goal) {
        return kind == Kind.COMMAND && goal.kind == Kind.PLUGIN_GOAL && value.equals(goal.name);
    }
}
