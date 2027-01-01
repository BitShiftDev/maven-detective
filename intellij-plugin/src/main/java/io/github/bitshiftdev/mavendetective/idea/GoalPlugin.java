package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Plugin, das für ein Modul gilt.
 *
 * @param version     {@code null}: Die POM nennt keine, und das Plugin liegt nicht im lokalen Repository
 * @param description {@code null}: Das Plugin liegt nicht im lokalen Repository, seine Goals sind nicht bekannt
 */
record GoalPlugin(@NotNull String groupId, @NotNull String artifactId, @Nullable String version,
                  @Nullable Description description) {

    private static final Pattern MAVEN = Pattern.compile("-?maven-?");
    private static final Pattern PLUGIN = Pattern.compile("-?plugin-?");

    /** Was das Plugin über sich selbst sagt. */
    record Description(@NotNull String prefix, @NotNull List<String> goals) {
    }

    /** {@code groupId:artifactId}. */
    @NotNull String id() {
        return groupId + ":" + artifactId;
    }

    /** {@code groupId:artifactId:version}, ohne Version, wenn sie fehlt. */
    @NotNull String coordinates() {
        return version == null ? id() : id() + ":" + version;
    }

    /** {@code versions} für {@code versions-maven-plugin}, wie Maven es ohne eigene Angabe auch bildet. */
    @NotNull String usualPrefix() {
        if (artifactId.equals("maven-plugin-plugin")) {
            return "plugin";
        }
        return PLUGIN.matcher(MAVEN.matcher(artifactId).replaceAll("")).replaceAll("");
    }
}
