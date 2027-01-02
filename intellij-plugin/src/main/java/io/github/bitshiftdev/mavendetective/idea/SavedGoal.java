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
        CONFIGURATION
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

    /** Derselbe Eintrag, auch wenn er inzwischen anders heißt. */
    boolean sameAs(@NotNull SavedGoal other) {
        return kind == other.kind && value.equals(other.value);
    }
}
