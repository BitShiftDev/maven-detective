package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Dauer eines Maven-Laufs: für Verlauf und Karte lesbar machen, aus {@code Total time:} eines Logs lesen. */
final class RunDurations {

    /** Unbekannte Dauer (Log ohne {@code Total time:}). */
    static final long UNKNOWN = -1;

    private static final String TOTAL_TIME = "Total time:";
    /** Maven 3.x: {@code 1 d 01:02 h}, {@code 01:02 h}, {@code 01:23 min}; Maven 3.0: {@code 1:23.456s}. */
    private static final Pattern DAYS = Pattern.compile("^(\\d+) d (\\d+):(\\d+) h");
    private static final Pattern HOURS = Pattern.compile("^(\\d+):(\\d+) h");
    private static final Pattern MINUTES = Pattern.compile("^(\\d+):(\\d+) min");
    private static final Pattern MINUTES_OLD = Pattern.compile("^(\\d+):(\\d+)[.,](\\d+) ?s");
    /** {@code 12.345 s}, mit deutscher JVM {@code 12,345 s}; Maven 3.0 ohne Leerzeichen. */
    private static final Pattern SECONDS = Pattern.compile("^(\\d+)(?:[.,](\\d+))? ?s");
    private static final Pattern MILLIS = Pattern.compile("^(\\d+) ?ms");

    private RunDurations() {
    }

    /** „&lt; 1 s“, „42 s“, „3 min 07 s“, „1 h 02 min“; {@code null} bei unbekannter Dauer. */
    static @Nls @Nullable String format(long millis) {
        if (millis < 0) {
            return null;
        }
        long seconds = millis / 1000;
        if (seconds < 1) {
            return MavenDetectiveBundle.message("duration.under.second");
        }
        if (seconds < 60) {
            return MavenDetectiveBundle.message("duration.seconds", String.valueOf(seconds));
        }
        if (seconds < 3600) {
            return MavenDetectiveBundle.message("duration.minutes", String.valueOf(seconds / 60), twoDigits(seconds % 60));
        }
        return MavenDetectiveBundle.message("duration.hours", String.valueOf(seconds / 3600), twoDigits(seconds / 60 % 60));
    }

    private static String twoDigits(long n) {
        return n < 10 ? "0" + n : String.valueOf(n);
    }

    /**
     * Dauer aus der letzten Zeile {@code Total time:} des Logs (Log aus der Zwischenablage); {@link #UNKNOWN}, wenn
     * keine da oder nicht lesbar ist.
     */
    static long totalTime(@Nullable String log) {
        int at = log == null ? -1 : log.lastIndexOf(TOTAL_TIME);
        if (at < 0) {
            return UNKNOWN;
        }
        int end = log.indexOf('\n', at);
        String value = log.substring(at + TOTAL_TIME.length(), end < 0 ? log.length() : end).trim();
        try {
            return parse(value);
        } catch (NumberFormatException e) {
            return UNKNOWN;   // Ziffernfolge zu lang für long
        }
    }

    /** Wert hinter {@code Total time:}; {@link #UNKNOWN}, wenn unlesbar. */
    static long parse(@NotNull String value) {
        Matcher m = DAYS.matcher(value);
        if (m.find()) {
            return ((num(m, 1) * 24 + num(m, 2)) * 60 + num(m, 3)) * 60_000;
        }
        m = HOURS.matcher(value);
        if (m.find()) {
            return (num(m, 1) * 60 + num(m, 2)) * 60_000;
        }
        m = MINUTES.matcher(value);
        if (m.find()) {
            return (num(m, 1) * 60 + num(m, 2)) * 1000;
        }
        m = MINUTES_OLD.matcher(value);
        if (m.find()) {
            return (num(m, 1) * 60 + num(m, 2)) * 1000 + fraction(m.group(3));
        }
        m = MILLIS.matcher(value);
        if (m.find()) {
            return num(m, 1);
        }
        m = SECONDS.matcher(value);
        if (m.find()) {
            return num(m, 1) * 1000 + fraction(m.group(2));
        }
        return UNKNOWN;
    }

    private static long num(Matcher m, int group) {
        return Long.parseLong(m.group(group));
    }

    /** Nachkommastellen einer Sekunde als Millisekunden: {@code 5} → 500, {@code 345} → 345. */
    private static long fraction(@Nullable String digits) {
        if (digits == null || digits.isEmpty()) {
            return 0;
        }
        String ms = (digits + "00").substring(0, 3);
        return Long.parseLong(ms);
    }
}
