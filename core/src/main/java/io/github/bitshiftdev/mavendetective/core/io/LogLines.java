package io.github.bitshiftdev.mavendetective.core.io;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Zeilen eines Logs ohne ANSI-Farben, ohne Zitatzeichen und Docker-Sekunden ({@link BlockPrefix}) und ohne den
 * Umbruch einer Konsole ({@link ConsoleWrap}). Beides zeigt erst das Log im Zusammenhang. Dafür werden höchstens
 * {@value #MAX_CONSOLE_LINES} Zeilen gehalten; längere Logs laufen unverändert durch, ohne dass sie in den
 * Speicher passen müssen.
 */
final class LogLines {

    /** Größter Verlauf, den Windows Terminal behält: Mehr Zeilen lassen sich nicht aus einer Konsole kopieren. */
    static final int MAX_CONSOLE_LINES = 32767;

    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-9;]*[A-Za-z]");

    private final BufferedReader reader;
    /** Anfang des Logs; {@code null}, bevor die erste Zeile gelesen wurde. */
    private List<String> head;
    private int position;

    LogLines(Reader reader) {
        this.reader = new BufferedReader(reader);
    }

    /** Nächste Zeile oder {@code null} am Ende. */
    String next() throws IOException {
        if (head == null) {
            head = readHead();
        }
        return position < head.size() ? head.get(position++) : readLine();
    }

    private List<String> readHead() throws IOException {
        List<String> lines = new ArrayList<String>();
        String line;
        while (lines.size() < MAX_CONSOLE_LINES) {
            line = readLine();
            if (line == null) {
                return withoutCopyTraces(lines);
            }
            lines.add(line);
        }
        return lines;
    }

    /**
     * Reihenfolge rückwärts zur Entstehung: Docker schreibt die Sekunden, die Konsole bricht um, und wer das
     * zitiert, setzt sein Zeichen vor jede umbrochene Zeile.
     */
    private static List<String> withoutCopyTraces(List<String> lines) {
        return BlockPrefix.DOCKER_SECONDS.strip(ConsoleWrap.undo(BlockPrefix.QUOTE.strip(lines)));
    }

    private String readLine() throws IOException {
        String raw = reader.readLine();
        return raw != null && raw.indexOf('\u001B') >= 0 ? ANSI.matcher(raw).replaceAll("") : raw;
    }
}
