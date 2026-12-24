package io.github.bitshiftdev.mavendetective.core.pom;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * {@code <activation><jdk>} wie Mavens {@code JdkVersionProfileActivator}: Präfix ({@code 17}), Ausschluss
 * ({@code !1.8}) oder Bereich ({@code [11,)}). Bereiche vergleichen nur die ersten drei Zahlen der Version.
 */
final class JdkCondition {

    private static final Pattern NOT_VERSION = Pattern.compile("[^\\d._-]");
    private static final Pattern SEPARATOR = Pattern.compile("[._-]");
    private static final int COMPARED_PARTS = 3;

    private JdkCondition() {
    }

    static boolean matches(String jdk, String javaVersion) {
        if (jdk.startsWith("!")) {
            return !javaVersion.startsWith(jdk.substring(1));
        }
        if (!jdk.startsWith("[") && !jdk.startsWith("(")) {
            return javaVersion.startsWith(jdk);
        }
        List<Bound> bounds = bounds(jdk);
        try {
            int lower = compare(javaVersion, bounds.get(0), true);
            return lower == 0 || lower > 0 && compare(javaVersion, bounds.get(1), false) <= 0;
        } catch (NumberFormatException e) {
            return false; // Maven warnt und lässt das Profil aus
        }
    }

    private static final class Bound {
        final String version;
        final boolean inclusive;

        Bound(String version, boolean inclusive) {
            this.version = version.trim();
            this.inclusive = inclusive;
        }
    }

    private static List<Bound> bounds(String range) {
        List<Bound> out = new ArrayList<Bound>();
        for (String token : range.split(",")) {
            if (token.startsWith("[")) {
                out.add(new Bound(token.replace("[", ""), true));
            } else if (token.startsWith("(")) {
                out.add(new Bound(token.replace("(", ""), false));
            } else if (token.endsWith("]")) {
                out.add(new Bound(token.replace("]", ""), true));
            } else if (token.endsWith(")")) {
                out.add(new Bound(token.replace(")", ""), false));
            } else if (token.isEmpty()) {
                out.add(new Bound("", false));
            }
        }
        if (out.size() < 2) {
            out.add(new Bound("99999999", false));
        }
        return out;
    }

    /** Vorzeichen des Vergleichs mit der Grenze; eine offene Grenze liegt knapp daneben. */
    private static int compare(String javaVersion, Bound bound, boolean lower) {
        if (bound.version.isEmpty()) {
            return lower ? 1 : -1;
        }
        String[] actual = SEPARATOR.split(NOT_VERSION.matcher(javaVersion).replaceAll(""));
        String[] limit = bound.version.split("\\.");
        for (int i = 0; i < COMPARED_PARTS; i++) {
            int x = i < actual.length ? Integer.parseInt(actual[i]) : 0;
            int y = i < limit.length ? Integer.parseInt(limit[i]) : 0;
            if (x != y) {
                return x < y ? -1 : 1;
            }
        }
        return bound.inclusive ? 0 : lower ? -1 : 1;
    }
}
