package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Ergebnis von {@link LaunchPlanner}: ein Lauf, der so angezeigt und gestartet wird, oder warum es nicht geht. */
sealed interface LaunchPlan {

    /**
     * Startbereit.
     *
     * @param directory   Ordner, in dem Maven startet
     * @param pomFileName anders benannte POM darin; {@code null}: {@code pom.xml} oder eigenes {@code -f} im Befehl
     * @param goals       Goals und Optionen, jedes Argument ein Eintrag
     * @param profiles    Profil-Liste, {@code false}: ausgeschaltet
     * @param options     was die IDE darüber hinaus übergibt
     * @param command     Befehl zum Anzeigen, Geheimnisse maskiert
     * @param name        Name des Laufs: Ziel und Befehl
     * @param modules     Module, ohne die er nicht geht, und wie sie in {@code -pl} heißen: zuerst das, in dem er startet, dann
     *                    die im Befehl, soweit sie der Plan hineinschreibt; Schlüssel ist die POM
     */
    record Ready(@NotNull Path directory, @Nullable String pomFileName, @NotNull List<String> goals,
                 @NotNull Map<String, Boolean> profiles, @NotNull MavenOptions options, @NotNull String command,
                 @Nls @NotNull String name, @NotNull Map<Path, String> modules) implements LaunchPlan {

        /** Steht ein Passwort oder Token darin? Dann gehört der Plan nicht auf die Platte. */
        boolean hasSecret() {
            List<String> all = new ArrayList<>(goals);
            for (Map.Entry<String, String> e : options.properties().entrySet()) {
                all.add(MavenOption.DEFINE.flag() + e.getKey() + "=" + e.getValue());
            }
            return MavenOption.hasSecret(all);
        }
    }

    /**
     * Es startet nichts.
     *
     * @param open Platzhalter, deren Werte noch fehlen; leer: der Grund ist ein anderer
     */
    record Blocked(@Nls @NotNull String reason, @NotNull List<LaunchPlaceholders.Open> open) implements LaunchPlan {

        Blocked(@Nls @NotNull String reason) {
            this(reason, List.of());
        }
    }
}
