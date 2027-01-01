package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Plugin, das für ein Modul gilt.
 *
 * @param description {@code null}: Das Plugin liegt nicht im lokalen Repository, seine Goals sind nicht bekannt
 */
record GoalPlugin(@NotNull PluginId id, @Nullable Description description) {

    /** Was das Plugin über sich selbst sagt. */
    record Description(@NotNull String prefix, @NotNull List<String> goals) {
    }
}
