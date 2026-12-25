package io.github.bitshiftdev.mavendetective.core.cli;

import io.github.bitshiftdev.mavendetective.core.diagnosis.Diagnosis;

/**
 * Trefferquote von {@code evaluate}: zählt Logs mit Label getrennt nach richtig, falsch und unbekannt.
 * Eine falsche Karte schadet mehr als gar keine Ursache, deshalb zählen beide nicht zusammen.
 */
final class HitRate {

    /** Label für eine Ursache, zu der es keine Regel gibt: nie ein Treffer, auch wenn die Diagnose „unbekannt“ lautet. */
    static final String NO_RULE = "none";

    /** 97,5-%-Quantil der Standardnormalverteilung, also ein beidseitiger Bereich von 95 %. */
    private static final double Z_95 = 1.959964;

    enum Outcome { CORRECT, WRONG, UNKNOWN }

    private int correct;
    private int wrong;
    private int unknown;

    /**
     * Zählt ein Log mit Label.
     *
     * @param expected erwartete Regel-ID, {@code unknown} (das Log verrät die Ursache nicht) oder {@link #NO_RULE}
     * @param actual   erste Diagnose; null, wenn im Log kein Fehler gefunden wurde
     */
    Outcome add(String expected, Diagnosis actual) {
        if (actual != null && !NO_RULE.equals(expected) && expected.equals(actual.getRuleId())) {
            correct++;
            return Outcome.CORRECT;
        }
        if (actual == null || actual.isUnknown()) {
            unknown++;
            return Outcome.UNKNOWN;
        }
        wrong++;
        return Outcome.WRONG;
    }

    int getCorrect() {
        return correct;
    }

    int getWrong() {
        return wrong;
    }

    int getUnknown() {
        return unknown;
    }

    int getLabelled() {
        return correct + wrong + unknown;
    }

    /** Untere Grenze der wahren Trefferquote (0 bis 1, Sicherheit 95 %); 0 ohne Logs. */
    double lowerBound() {
        return getLabelled() == 0 ? 0 : Math.max(0, center() - margin());
    }

    /** Obere Grenze der wahren Trefferquote (0 bis 1, Sicherheit 95 %); 1 ohne Logs. */
    double upperBound() {
        return getLabelled() == 0 ? 1 : Math.min(1, center() + margin());
    }

    // Wilson-Intervall: bleibt anders als p ± z·√(p(1-p)/n) auch bei wenigen Logs und Quoten nahe 0 oder 100 % brauchbar

    private double center() {
        double n = getLabelled();
        return (correct + Z_95 * Z_95 / 2) / (n + Z_95 * Z_95);
    }

    private double margin() {
        double n = getLabelled();
        double p = correct / n;
        return Z_95 * Math.sqrt(n * p * (1 - p) + Z_95 * Z_95 / 4) / (n + Z_95 * Z_95);
    }
}
