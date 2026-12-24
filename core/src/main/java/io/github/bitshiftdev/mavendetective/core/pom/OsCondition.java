package io.github.bitshiftdev.mavendetective.core.pom;

import java.util.Locale;
import java.util.regex.PatternSyntaxException;

/** {@code <activation><os>} wie Mavens {@code OperatingSystemProfileActivator}; alle Angaben müssen passen. */
final class OsCondition {

    private static final String REGEX_PREFIX = "regex:";

    private OsCondition() {
    }

    /** {@code name}, {@code arch} und {@code version} wie in den System-Properties {@code os.*}. */
    static boolean matches(PomFile.Activation a, String name, String arch, String version) {
        if (a.osFamily == null && a.osName == null && a.osArch == null && a.osVersion == null) {
            return false;
        }
        return (a.osFamily == null || family(a.osFamily, name.toLowerCase(Locale.ENGLISH)))
                && (a.osName == null || equal(a.osName, name))
                && (a.osArch == null || equal(a.osArch, arch))
                && (a.osVersion == null || version(a.osVersion, version));
    }

    private static boolean equal(String expected, String actual) {
        return expected.startsWith("!") ? !expected.substring(1).equalsIgnoreCase(actual) : expected.equalsIgnoreCase(actual);
    }

    private static boolean version(String expected, String actual) {
        if (expected.startsWith(REGEX_PREFIX)) {
            try {
                return actual != null && actual.toLowerCase(Locale.ENGLISH).matches(expected.substring(REGEX_PREFIX.length()));
            } catch (PatternSyntaxException e) {
                return false; // Maven meldet das Problem und lässt das Profil aus
            }
        }
        return equal(expected, actual);
    }

    private static boolean family(String expected, String osName) {
        String e = expected.toLowerCase(Locale.ENGLISH);
        return e.startsWith("!") ? !isFamily(e.substring(1), osName) : isFamily(e, osName);
    }

    /** Mavens {@code Os.isFamily} für die Systeme, auf denen Maven heute läuft. */
    private static boolean isFamily(String family, String osName) {
        boolean windows = osName.contains("windows");
        boolean mac = osName.contains("mac") || osName.contains("darwin");
        if ("windows".equals(family) || "winnt".equals(family)) {
            return windows;
        }
        if ("mac".equals(family)) {
            return mac;
        }
        if ("unix".equals(family)) {
            return !windows && !osName.contains("openvms") && (!mac || osName.endsWith("x"));
        }
        if ("dos".equals(family) || "win9x".equals(family)) {
            return false; // Windows seit NT zählt bei Maven zu keiner der beiden
        }
        if ("z/os".equals(family)) {
            return osName.contains("z/os") || osName.contains("os/390");
        }
        return osName.contains(family);
    }
}
