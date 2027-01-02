package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Was ein Lauf neben Goals und Profilen aus den Maven- und Runner-Einstellungen der IDE mitbekommt.
 *
 * @param properties {@code -D} des Runners
 * @param threads    Wert für {@code -T}; {@code null} oder leer: nicht gesetzt
 * @param failure    Schalter für das Fehlerverhalten, etwa {@code --fail-at-end}; leer: nicht gesetzt
 * @param checksums  Schalter für die Prüfsummen, etwa {@code --strict-checksums}; leer: nicht gesetzt
 */
record MavenOptions(boolean skipTests, @NotNull Map<String, String> properties, boolean offline, boolean updateSnapshots,
                    boolean nonRecursive, boolean errors, boolean debug, @Nullable String threads, @NotNull String failure,
                    @NotNull String checksums) {

    static final MavenOptions NONE = new MavenOptions(false, Map.of(), false, false, false, false, false, null, "", "");

    /** Ohne {@code -T}: Der Befehl nennt selbst eines, und Maven nähme das erste. */
    @NotNull MavenOptions withoutThreads() {
        return new MavenOptions(skipTests, properties, offline, updateSnapshots, nonRecursive, errors, debug, null, failure, checksums);
    }

    /**
     * Ohne die Schalter, die ein Startplan selbst in den Befehl schreibt, und mit anderen Properties. Die übrigen gibt
     * IntelliJ auf jedem Startweg weiter.
     */
    @NotNull MavenOptions withoutPlanned(@NotNull Map<String, String> newProperties) {
        return new MavenOptions(false, new LinkedHashMap<>(newProperties), false, false, nonRecursive, errors, debug, threads, "", "");
    }
}
