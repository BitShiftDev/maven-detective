package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Stand der IDE, auf dem ein Startplan entsteht.
 *
 * @param roots          Root-Builds des Projekts; leer: noch nicht geladen
 * @param importProfiles Profile, mit denen die IDE importiert hat, {@code false}: ausgeschaltet
 * @param executable     {@code mvn} oder {@code mvnw}
 * @param editor         offene Java- oder Kotlin-Datei; {@code null}: keine
 * @param windowsShell   startet Maven über {@code cmd.exe}? Dann ist die Länge der Zeile begrenzt
 * @param mavenConfigs   Argumente aus {@code .mvn/maven.config}, Schlüssel ist die POM des Root-Builds
 */
record LaunchContext(@NotNull List<ReactorModule> roots, @NotNull Map<String, Boolean> importProfiles,
                     @NotNull MavenOptions options, @NotNull String executable, @Nullable EditorClass editor, boolean windowsShell,
                     @NotNull Map<Path, List<String>> mavenConfigs) {

    LaunchContext(@NotNull List<ReactorModule> roots, @NotNull Map<String, Boolean> importProfiles, @NotNull MavenOptions options,
                  @NotNull String executable, @Nullable EditorClass editor, boolean windowsShell) {
        this(roots, importProfiles, options, executable, editor, windowsShell, Map.of());
    }

    @NotNull LaunchContext withEditor(@Nullable EditorClass opened) {
        return new LaunchContext(roots, importProfiles, options, executable, opened, windowsShell, mavenConfigs);
    }

    /** Leer, wenn es die Datei nicht gibt. */
    @NotNull List<String> mavenConfig(@NotNull ReactorModule root) {
        return mavenConfigs.getOrDefault(root.pom(), List.of());
    }
}
