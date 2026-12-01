package io.github.bitshiftdev.mavendetective.core.env;

import io.github.bitshiftdev.mavendetective.core.check.Text;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Wo Maven läuft: Benutzerverzeichnis, Umgebungsvariablen und wie seine Pfade in dieser JVM heißen. Meist diese
 * Maschine ({@link #local()}); bei einer IDE unter Windows mit Projekt in WSL dagegen das Linux der Distribution.
 */
public final class Host {

    private final Path userHome;
    private final Map<String, String> env;
    private final PathMapper paths;
    private final boolean windows;

    /**
     * @param userHome Benutzerverzeichnis als Pfad dieser JVM; {@code null}, wenn unbekannt
     * @param env      Umgebungsvariablen dort
     * @param paths    Übersetzung seiner Pfade
     * @param windows  ob Maven dort unter Windows läuft (Trenner in {@code PATH}, Endungen {@code .exe}/{@code .cmd})
     */
    public Host(Path userHome, Map<String, String> env, PathMapper paths, boolean windows) {
        if (env == null || paths == null) {
            throw new IllegalArgumentException("env und paths dürfen nicht null sein");
        }
        this.userHome = userHome;
        this.env = Collections.unmodifiableMap(new HashMap<String, String>(env));
        this.paths = paths;
        this.windows = windows;
    }

    /** Diese Maschine: {@code user.home}, Umgebung und Betriebssystem dieser JVM. */
    public static Host local() {
        return new Host(Paths.get(System.getProperty("user.home")), System.getenv(), PathMapper.NONE,
                System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win"));
    }

    /** Benutzerverzeichnis als Pfad dieser JVM, oder {@code null}. */
    public Path getUserHome() { return userHome; }

    /** Umgebungsvariablen, unveränderlich. */
    public Map<String, String> getEnv() { return env; }

    public PathMapper getPaths() { return paths; }

    public boolean isWindows() { return windows; }

    /** Trenner der Einträge in {@code PATH}. */
    public String pathListSeparator() {
        return windows ? ";" : ":";
    }

    /**
     * Pfad aus einer Einstellung des Hosts (Umgebungsvariable, settings.xml): übersetzt, sonst wie geschrieben.
     *
     * @throws java.nio.file.InvalidPathException wenn {@code value} hier kein gültiger Pfad ist
     */
    public Path path(String value) {
        Path mapped = paths.map(value.trim());
        return mapped != null ? mapped : Paths.get(value.trim());
    }

    /**
     * Pfad aus Logtext oder Session-Angaben: übersetzt, sonst nur, wenn er lokal ist ({@link Text#localPath});
     * {@code null} für Netzwerk- und ungültige Pfade.
     */
    public Path logPath(String text) {
        return logPath(paths, text);
    }

    static Path logPath(PathMapper paths, String text) {
        if (text == null) {
            return null;
        }
        Path mapped = paths.map(text.trim());
        return mapped != null ? mapped : Text.localPath(text);
    }
}
