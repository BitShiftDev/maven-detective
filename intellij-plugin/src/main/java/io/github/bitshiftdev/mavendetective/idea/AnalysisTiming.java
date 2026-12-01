package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.TimeUnit;

/**
 * Misst die Schritte einer Analyse (Bäume lesen, POMs laden, rechnen) und schreibt sie ins {@code idea.log}, wenn sie
 * zusammen mindestens {@link #LOG_FROM_MS} ms dauern. So lässt sich an einem großen Projekt, dessen Daten nicht
 * weitergegeben werden dürfen, trotzdem sagen, wo die Zeit bleibt. Nicht thread-sicher; je Lauf eine Instanz.
 */
final class AnalysisTiming {

    private static final Logger LOG = Logger.getInstance(AnalysisTiming.class);
    /** Ab dieser Gesamtdauer (ms) landet ein Lauf im Log. */
    static final long LOG_FROM_MS = 1000;

    private final String analysis;
    private final long start = System.nanoTime();
    private long last = start;
    private final StringBuilder steps = new StringBuilder();

    /** @param analysis Name für das Log, z. B. „Konflikt-Matrix“ */
    AnalysisTiming(@NotNull String analysis) {
        this.analysis = analysis;
    }

    /** Schließt den Schritt seit dem letzten Aufruf (bzw. dem Start) ab. */
    void step(@NotNull String label) {
        long now = System.nanoTime();
        steps.append(steps.length() == 0 ? "" : ", ").append(label).append(' ').append(millis(now - last)).append(" ms");
        last = now;
    }

    /** Lauf über {@code modules} Module fertig; schreibt ins Log, wenn er lange genug gedauert hat. */
    void done(int modules) {
        log(" über " + modules + " Module");
    }

    /** Lauf fertig (ohne Modulzahl); schreibt ins Log, wenn er lange genug gedauert hat. */
    void done() {
        log("");
    }

    private void log(String scope) {
        long total = millis(System.nanoTime() - start);
        if (total >= LOG_FROM_MS) {
            LOG.info("Maven Detective: " + analysis + scope + " in " + total + " ms (" + steps + ")");
        }
    }

    private static long millis(long nanos) {
        return TimeUnit.NANOSECONDS.toMillis(nanos);
    }
}
