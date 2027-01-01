package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Kommandozeile, mit der IntelliJ einen Maven-Prozess gestartet hat, zum Nachschlagen: War diese Option dabei?
 *
 * <p>Welche Maven-Einstellungen ankommen, hängt vom Startweg ({@code mvn}-Skript, Java, Target) und von der IDE-Version
 * ab – „Work offline“ etwa reicht das Skript erst ab 2026.3 weiter. Abgelesen am Prozess stimmt es ohne Versionstabelle.
 * Die Zeile ist nur zur Anzeige gedacht (je nach Startweg ohne Anführungszeichen), deshalb zählen einzelne Wörter.
 */
final class StartLine {

    /** {@code null}: nicht bekannt. */
    private final @Nullable Set<String> words;

    /**
     * @param line  Kommandozeile des Prozesses, {@code null}: nicht bekannt
     * @param goals Goals des Laufs. Jeder Startweg übergibt sie; fehlt eins, ist {@code line} nicht der Aufruf von Maven
     *              (unter Windows kann dort der Name einer Batch-Datei stehen) und gilt als nicht bekannt
     */
    StartLine(@Nullable String line, @NotNull List<String> goals) {
        Set<String> found = line == null ? null : words(line);
        words = found != null && found.containsAll(words(String.join(" ", goals))) ? found : null;
    }

    /** War {@code option} sicher dabei? */
    boolean passes(@NotNull String option) {
        return words != null && words.containsAll(words(option));
    }

    /** Fehlte {@code option} sicher? */
    boolean omits(@NotNull String option) {
        return words != null && !words.containsAll(words(option));
    }

    private static @NotNull Set<String> words(@NotNull String line) {
        Set<String> out = new HashSet<>();
        for (String word : line.split("[\\s\"']+")) {
            if (!word.isEmpty()) {
                out.add(word);
            }
        }
        return out;
    }
}
