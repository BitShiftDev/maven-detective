package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;

/**
 * Was ein Eintrag startet, zum Anzeigen vor dem Start.
 *
 * @param command   ganzer Befehl, Geheimnisse maskiert
 * @param directory Ordner, in dem Maven startet
 */
record ShownRun(@NotNull String command, @NotNull Path directory) {
}
