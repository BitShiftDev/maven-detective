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

    RunCommand(@NotNull String executable) {
        parts.add(executable);
    }

    /** Einzelne Argumente (z. B. Goals einer Run-Konfiguration). */
    RunCommand args(@Nullable List<String> args) {
        if (args != null) {
            for (String a : args) {
                if (a != null && !a.isBlank()) {
                    parts.add(quote(a.trim()));
                }
            }
        }
        return this;
    }

    /** Fertiger Teil einer Kommandozeile (Optionen-Feld der Run-Konfiguration); leer: nichts. */
    RunCommand raw(@Nullable String options) {
        if (options != null && !options.isBlank()) {
            parts.add(options.trim());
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
            parts.add(quote("-P" + String.join(",", ids)));
        }
        return this;
    }

    RunCommand property(@Nullable String name, @Nullable String value) {
        if (name != null && !name.isBlank()) {
            parts.add(quote("-D" + name.trim() + (value == null ? "" : "=" + value)));
        }
        return this;
    }

    /** Schalter in kurzer Form, wenn {@code set}; steht er schon da (kurz oder in {@code longForm}), nicht noch einmal. */
    RunCommand option(boolean set, @NotNull String flag, @NotNull String longForm) {
        if (set && !has(flag) && !has(longForm)) {
            parts.add(flag);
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

    @Override
    public String toString() {
        return Secrets.mask(String.join(" ", parts));
    }
}
