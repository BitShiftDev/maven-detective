package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Pattern;

/**
 * Maven-Plugin.
 *
 * @param version {@code null}: Die POM nennt keine, und im lokalen Repository liegt keine
 */
record PluginId(@NotNull String groupId, @NotNull String artifactId, @Nullable String version) {

    private static final Pattern MAVEN = Pattern.compile("-?maven-?");
    private static final Pattern PLUGIN = Pattern.compile("-?plugin-?");

    /** {@code groupId:artifactId}. */
    @NotNull String ga() {
        return groupId + ":" + artifactId;
    }

    /** {@code groupId:artifactId:version}, ohne Version, wenn sie fehlt. */
    @NotNull String coordinates() {
        return version == null ? ga() : ga() + ":" + version;
    }

    /** {@code versions} für {@code versions-maven-plugin}: So heißt das Präfix, wenn das Plugin kein eigenes nennt. */
    @NotNull String usualPrefix() {
        if (artifactId.equals("maven-plugin-plugin")) {
            return "plugin";
        }
        return PLUGIN.matcher(MAVEN.matcher(artifactId).replaceAll("")).replaceAll("");
    }
}
