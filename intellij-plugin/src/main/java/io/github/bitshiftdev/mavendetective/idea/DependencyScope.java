package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

/** Scopes, nach denen sich die Ansichten filtern lassen, in der Reihenfolge des Menüs. */
enum DependencyScope {
    COMPILE, RUNTIME, PROVIDED, TEST, SYSTEM;

    /** Name in der POM, in jeder Sprache gleich. */
    @NotNull String mavenName() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Ohne Angabe und bei einem unbekannten Scope {@code compile}, wie Maven. */
    static @NotNull DependencyScope of(@NotNull DepNode node) {
        for (DependencyScope s : values()) {
            if (s.mavenName().equals(node.getScope())) {
                return s;
            }
        }
        return COMPILE;
    }
}
