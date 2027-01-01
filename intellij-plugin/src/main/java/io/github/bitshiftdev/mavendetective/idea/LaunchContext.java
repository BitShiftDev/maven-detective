package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Map;

/**
 * Stand der IDE, auf dem ein Startplan entsteht.
 *
 * @param roots          Root-Builds des Projekts; leer: noch nicht geladen
 * @param importProfiles Profile, mit denen die IDE importiert hat, {@code false}: ausgeschaltet
 * @param executable     {@code mvn} oder {@code mvnw}
 * @param windowsShell   startet Maven über {@code cmd.exe}? Dann ist die Länge der Zeile begrenzt
 */
record LaunchContext(@NotNull List<ReactorModule> roots, @NotNull Map<String, Boolean> importProfiles,
                     @NotNull MavenOptions options, @NotNull String executable, boolean windowsShell) {
}
