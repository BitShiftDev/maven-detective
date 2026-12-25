package io.github.bitshiftdev.mavendetective.core.io;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Macht den harten Zeilenumbruch einer Konsole rückgängig. Die Windows-Konsole trennt lange Zeilen an der
 * Fensterbreite, auch mitten im Wort; kopierter Text enthält diese Umbrüche ({@code Could not resolve
 * dependenci} / {@code es}).
 *
 * <p>Zusammengefügt wird nur, wenn der ganze Maven-Teil des Logs an derselben Breite abbricht: Keine Zeile ist
 * länger, und mehrere Zeilen genau dieser Breite gehen in der nächsten weiter, davon mindestens zwei
 * verschiedene mitten im Wort. Sonst bleibt das Log, wie es ist.
 */
final class ConsoleWrap {

    /** Standardbreite der Windows-Konsole; Mavens Trennlinien sind mit 79 Zeichen schmaler. */
    private static final int MIN_WIDTH = 80;
    /** So viele Zeilen müssen an der Breite abbrechen und danach weitergehen. */
    private static final int MIN_CUTS = 3;
    /** So viele verschiedene davon müssen ein Wort zerteilen; Tabellen und Trennlinien tun das nie. */
    private static final int MIN_SPLIT_WORDS = 2;
    /** So viele Zeichen auf jeder Seite des Umbruchs unterscheiden zwei Stellen (gleiche Meldung mehrfach im Log). */
    private static final int CUT_CONTEXT = 12;
    /** Gleiche Zeichen am Zeilenende, ab denen eine Zeile als Trennlinie gilt. */
    private static final int RULER_CHARS = 3;
    /** Erste Zeile einer Ausnahme, z. B. {@code java.io.IOException: …}, mit oder ohne {@code Caused by:}. */
    private static final Pattern EXCEPTION_START = Pattern.compile(
            "^(?:Caused by: |[a-z]\\w*\\.[\\w.$]{0,200}(?:Exception|Error)\\b)");

    private ConsoleWrap() {
    }

    /** Zeilen ohne Konsolenumbruch; {@code lines} selbst, wenn das Log nicht umbrochen ist. */
    static List<String> undo(List<String> lines) {
        int width = longestMavenLine(lines);
        return width >= MIN_WIDTH && isWrappedAt(lines, width) ? join(lines, width) : lines;
    }

    /**
     * Länge der längsten Zeile von der ersten mit Maven-Level bis zum Ende der letzten Meldung (nächste
     * Leerzeile); 0 ohne Level. Text davor und dahinter hat jemand dazugeschrieben, er zählt nicht.
     */
    private static int longestMavenLine(List<String> lines) {
        int first = -1;
        int last = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (LogPrefix.parse(lines.get(i)).getLevel() != null) {
                first = first < 0 ? i : first;
                last = i;
            }
        }
        if (first < 0) {
            return 0;
        }
        int end = last + 1;
        while (end < lines.size() && !lines.get(end).trim().isEmpty()) {
            end++;
        }
        int longest = 0;
        for (String line : lines.subList(first, end)) {
            longest = Math.max(longest, line.length());
        }
        return longest;
    }

    private static boolean isWrappedAt(List<String> lines, int width) {
        int cuts = 0;
        int ends = 0;
        Set<String> splitWords = new HashSet<String>();
        for (int i = 0; i + 1 < lines.size(); i++) {
            String line = lines.get(i);
            if (line.length() != width || Character.isWhitespace(line.charAt(width - 1))) {
                continue;
            }
            String next = lines.get(i + 1);
            if (!isContinuation(next)) {
                ends++;
                continue;
            }
            cuts++;
            if (Character.isLetterOrDigit(line.charAt(width - 1)) && Character.isLetterOrDigit(next.charAt(0))) {
                splitWords.add(line.substring(width - CUT_CONTEXT)
                        + next.substring(0, Math.min(CUT_CONTEXT, next.length())));
            }
        }
        return cuts >= MIN_CUTS && cuts > ends && splitWords.size() >= MIN_SPLIT_WORDS;
    }

    private static List<String> join(List<String> lines, int width) {
        List<String> out = new ArrayList<String>(lines.size());
        StringBuilder open = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            open.append(line);
            boolean cut = line.length() == width || line.length() == width - 1;
            if (cut && !isRuler(line) && i + 1 < lines.size() && isContinuation(lines.get(i + 1))) {
                if (line.length() < width) {
                    open.append(' ');   // Leerzeichen am Zeilenende gehen beim Kopieren verloren
                }
                continue;
            }
            out.add(open.toString());
            open.setLength(0);
        }
        return out;
    }

    /**
     * Kann {@code line} der Rest einer umbrochenen Zeile sein? Nicht mit Level, Zeitstempel oder Einrückung
     * (Stacktrace, {@code   symbol: …} von javac) und nicht, wenn sie selbst eine Meldung beginnt.
     */
    private static boolean isContinuation(String line) {
        if (line.trim().isEmpty() || line.startsWith("\t") || line.startsWith("  ")
                || EXCEPTION_START.matcher(line).find()) {
            return false;
        }
        LogPrefix prefix = LogPrefix.parse(line);
        return prefix.getLevel() == null && prefix.getText().length() == line.length()
                && !LogOutline.isDownloadNoise(line);
    }

    private static boolean isRuler(String line) {
        char last = line.charAt(line.length() - 1);
        if (Character.isLetterOrDigit(last)) {
            return false;
        }
        for (int i = 2; i <= RULER_CHARS; i++) {
            if (line.charAt(line.length() - i) != last) {
                return false;
            }
        }
        return true;
    }
}
