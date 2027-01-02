package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.Secrets;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Baut den Befehl eines Maven-Laufs als eine Zeile, wie ihn der Nutzer im Terminal tippen würde:
 * {@code mvn clean verify -Pci,!slow -DskipTests -o}. Einzelne Argumente mit Leerzeichen kommen in Anführungszeichen;
 * schon fertige Optionen ({@link #raw}) bleiben, wie sie sind. Nur zur Anzeige: Geheime Werte sind maskiert ({@link Secrets}).
 */
final class RunCommand {

    private final List<String> parts = new ArrayList<>();
    /** Dieselben Teile zum Anzeigen; was noch nicht maskiert ist, maskiert {@link #toString}. */
    private final List<String> shown = new ArrayList<>();

    RunCommand(@NotNull String executable) {
        add(executable);
    }

    private void add(String part) {
        parts.add(part);
        shown.add(part);
    }

    /**
     * Ein ganzer Lauf. Verlauf und Startplan bauen ihren Befehl beide hier und zeigen deshalb dasselbe.
     *
     * @param options weitere Argumente der Run-Konfiguration (Modulauswahl, Optionen-Feld)
     * @param pom     anders benannte POM; {@code null}: {@code pom.xml}
     */
    static @NotNull RunCommand of(@NotNull String executable, @NotNull List<String> goals, @NotNull List<String> options,
                                  @Nullable String pom, @Nullable Map<String, Boolean> profiles, @NotNull MavenOptions settings) {
        RunCommand c = new RunCommand(executable).args(goals).args(options);
        if (pom != null) {
            c.args(List.of("-f", pom));
        }
        c.profiles(profiles);
        if (settings.skipTests()) {
            c.raw("-DskipTests");
        }
        settings.properties().forEach(c::property);
        c.option(settings.offline(), "-o", "--offline");
        c.option(settings.updateSnapshots(), "-U", "--update-snapshots");
        c.option(settings.nonRecursive(), "-N", "--non-recursive");
        c.option(settings.errors(), "-e", "--errors");
        c.option(settings.debug(), "-X", "--debug");
        String threads = settings.threads();
        if (threads != null && !threads.isBlank()) {
            c.raw("-T " + threads.trim());
        }
        c.option(!settings.failure().isEmpty(), settings.failure(), settings.failure());
        c.option(!settings.checksums().isEmpty(), settings.checksums(), settings.checksums());
        return c;
    }

    /** Einzelne Argumente (z. B. Goals einer Run-Konfiguration). */
    RunCommand args(@Nullable List<String> args) {
        if (args != null) {
            String before = null;
            for (String a : args) {
                if (a != null && !a.isBlank()) {
                    String arg = a.trim();
                    String masked = MavenOption.withoutSecret(before, arg);
                    parts.add(quote(arg));
                    shown.add(quote(masked == null ? arg : masked));
                    before = arg;
                }
            }
        }
        return this;
    }

    /** Fertiger Teil einer Kommandozeile (Optionen-Feld der Run-Konfiguration); leer: nichts. */
    RunCommand raw(@Nullable String options) {
        if (options != null && !options.isBlank()) {
            add(options.trim());
        }
        return this;
    }

    /** Profil-Liste der Run-Konfiguration als ein {@code -P}: an, mit {@code !} davor aus. */
    RunCommand profiles(@Nullable Map<String, Boolean> profiles) {
        if (profiles == null || profiles.isEmpty()) {
            return this;
        }
        List<String> ids = new ArrayList<>();
        profiles.forEach((id, on) -> {
            if (id != null && !id.isBlank()) {
                ids.add((Boolean.FALSE.equals(on) ? "!" : "") + id.trim());
            }
        });
        if (!ids.isEmpty()) {
            add(quote("-P" + String.join(",", ids)));
        }
        return this;
    }

    RunCommand property(@Nullable String name, @Nullable String value) {
        if (name != null && !name.isBlank()) {
            add(quote("-D" + name.trim() + (value == null ? "" : "=" + value)));
        }
        return this;
    }

    /** Schalter in kurzer Form, wenn {@code set}; steht er schon da (kurz oder in {@code longForm}), nicht noch einmal. */
    RunCommand option(boolean set, @NotNull String flag, @NotNull String longForm) {
        if (set && !has(flag) && !has(longForm)) {
            add(flag);
        }
        return this;
    }

    private boolean has(String flag) {
        for (String part : parts) {
            if (List.of(part.split("\\s+")).contains(flag)) {
                return true;
            }
        }
        return false;
    }

    /** In Anführungszeichen, wenn nötig (Leerzeichen oder leer); {@code !} bleibt (Maven-Syntax, nicht Shell). */
    static @NotNull String quote(@NotNull String arg) {
        if (!arg.isEmpty() && arg.chars().noneMatch(c -> Character.isWhitespace(c) || c == '"')) {
            return arg;
        }
        return "\"" + arg.replace("\"", "\\\"") + "\"";
    }

    /** Länge der Zeile mit den echten Werten statt der maskierten. */
    int length() {
        return String.join(" ", parts).length();
    }

    @Override
    public String toString() {
        return Secrets.mask(String.join(" ", shown));
    }
}
