package io.github.bitshiftdev.mavendetective.core.env;

import io.github.bitshiftdev.mavendetective.core.pom.ProfileContext;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Welche Profile ein Lauf anschaltet: aus Setup, settings.xml und der Umgebung, in der Maven läuft. Nur aus Dateien und
 * Umgebungsvariablen, ohne Maven zu starten.
 */
public final class BuildProfiles {

    private BuildProfiles() {
    }

    /** Für {@code mvn} bzw. {@code ./mvnw} im Terminal; eine kaputte settings.xml zählt hier wie keine. */
    public static ProfileContext commandLine(Path project, Host host) {
        BuildSetup setup = BuildSetup.detectCommandLine(project, host);
        List<MavenSettings> settings = new ArrayList<MavenSettings>();
        add(settings, setup.getUserSettings() == null ? null : Paths.get(setup.getUserSettings()), host);
        add(settings, setup.getMavenHome() == null ? null
                : Paths.get(setup.getMavenHome()).resolve("conf").resolve("settings.xml"), host);
        return of(setup, settings, host);
    }

    private static void add(List<MavenSettings> settings, Path file, Host host) {
        try {
            MavenSettings s = MavenSettings.read(file, host.getEnv(), host.getUserHome());
            if (s != null) {
                settings.add(s);
            }
        } catch (IOException ignored) {
            // die Diagnose dazu liefert der Preflight
        }
    }

    /**
     * Für einen Lauf mit {@code setup} auf {@code host}.
     *
     * @param settings die gelesenen settings.xml (Benutzer und global)
     */
    public static ProfileContext of(BuildSetup setup, List<MavenSettings> settings, Host host) {
        // Properties der JVM gelten in Bedingungen wie -D, nur schwächer
        Map<String, String> properties = new HashMap<String, String>(
                new RunArguments().parse(setup.getJvmConfig()).parse(setup.getMavenOpts()).getProperties());
        RunArguments run = new RunArguments().parse(setup.getMavenConfig());
        for (String p : setup.getProfiles()) {
            run.parse(Collections.singletonList("-P" + p));
        }
        properties.putAll(run.getProperties());
        properties.putAll(setup.getProperties());
        ProfileContext.Builder b = ProfileContext.builder()
                .explicit(run.getActiveProfiles(), run.getInactiveProfiles())
                .userProperties(properties)
                .javaVersion(setup.getJavaVersion())
                .environment(environment(host), host.getUserHome());
        for (MavenSettings s : settings) {
            b.explicit(s.getActiveProfiles(), Collections.<String>emptyList());
        }
        if (host.getPaths() == PathMapper.NONE) {
            b.os(System.getProperty("os.name"), System.getProperty("os.arch"), System.getProperty("os.version"));
        } else if (!host.isWindows()) {
            b.os("Linux", System.getProperty("os.arch"), null); // WSL auf dieser Maschine
        }
        return b.build();
    }

    /** Wie Maven: unter Windows heißen die Properties {@code env.*} in Großbuchstaben. */
    private static Map<String, String> environment(Host host) {
        if (!host.isWindows()) {
            return host.getEnv();
        }
        Map<String, String> upper = new HashMap<String, String>();
        for (Map.Entry<String, String> e : host.getEnv().entrySet()) {
            upper.put(e.getKey().toUpperCase(Locale.ENGLISH), e.getValue());
        }
        return upper;
    }
}
