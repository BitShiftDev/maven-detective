package io.github.bitshiftdev.mavendetective.core.env;

import io.github.bitshiftdev.mavendetective.core.base.MavenVersion;
import io.github.bitshiftdev.mavendetective.core.model.BuildFailure;
import io.github.bitshiftdev.mavendetective.core.model.SessionInfo;

/**
 * Wie sich die Maven-Version eines Builds verhält: Generation (Maven 3 oder 4) und einzelne Schalter mit
 * sprechendem Namen. Prüfungen fragen diese Schalter statt verstreuter Versionsvergleiche.
 *
 * <p>Die Version kommt, in dieser Reihenfolge, aus dem Build selbst (Events oder Banner {@code Apache Maven x.y.z}
 * im Log), aus typischen Meldungen von Maven 4 im Log, aus den Einstellungen, mit denen der Build lief
 * ({@link BuildSetup}: Wrapper, {@code mvn} im PATH, Maven der IDE), und sonst aus der Annahme
 * {@value #ASSUMED_VERSION}. Eine Annahme ist über {@link #isAssumed()} kenntlich.
 *
 * <p>Unveränderlich und damit threadsicher.
 */
public final class MavenBehavior {

    /** Verhalten, mit dem gerechnet wird, wenn die Version unbekannt ist: die Referenz der Tests. */
    public static final String ASSUMED_VERSION = "3.9";

    /** Ab dieser Version sperrt Maven http-Repositories ({@code maven-default-http-blocker}). */
    private static final String HTTP_BLOCKER_SINCE = "3.8.1";
    /** Ab dieser Version übernimmt das {@code mvn}-Skript Argumente aus der Umgebungsvariable {@code MAVEN_ARGS}. */
    private static final String MAVEN_ARGS_SINCE = "3.9.0";
    /** Älter verlangen aktuelle Plugin-Versionen nicht. */
    private static final String OLDEST_SUPPORTED = "3.6.3";
    /** Java-Version, die Maven 4 zur Laufzeit mindestens braucht. */
    private static final int MAVEN_4_JAVA = 17;

    /** Generation von Maven; ändert, wie Modelle gelesen und Dependencies aufgelöst werden. */
    public enum Generation { MAVEN_3, MAVEN_4 }

    /** Woher die Version stammt. */
    public enum Source {
        /** Aus dem Build selbst: Events der Extension oder Banner von {@code mvn -V} im Log. */
        BUILD,
        /** Nur die Generation, erkannt an Meldungen, die es erst in Maven 4 gibt; die genaue Version fehlt. */
        BUILD_MESSAGES,
        /** Aus den Einstellungen, mit denen der Build lief ({@link BuildSetup}). */
        SETUP,
        /** Unbekannt: gerechnet wird wie Maven {@value #ASSUMED_VERSION}. */
        ASSUMED
    }

    private static final MavenBehavior ASSUMED = new MavenBehavior(null, Generation.MAVEN_3, Source.ASSUMED);
    private static final MavenBehavior MAVEN_4_BY_MESSAGES =
            new MavenBehavior(null, Generation.MAVEN_4, Source.BUILD_MESSAGES);

    private final String version;
    private final Generation generation;
    private final Source source;

    private MavenBehavior(String version, Generation generation, Source source) {
        this.version = version;
        this.generation = generation;
        this.source = source;
    }

    /**
     * Verhalten einer bekannten Version, etwa {@code "4.0.0-rc-7"}, aus den Einstellungen ({@link Source#SETUP}).
     * Leer, {@code null} oder ohne Hauptversion (beginnt nicht mit einer Ziffer) ergibt {@link #assumed()}.
     */
    public static MavenBehavior of(String version) {
        return of(version, Source.SETUP);
    }

    /** Verhalten für eine unbekannte Version: wie Maven {@value #ASSUMED_VERSION}, als Annahme markiert. */
    public static MavenBehavior assumed() {
        return ASSUMED;
    }

    /**
     * Verhalten für einen Build: Version aus dem Build, sonst Generation aus seinen Meldungen, sonst aus
     * {@code setup}. Beide Parameter dürfen {@code null} sein.
     */
    public static MavenBehavior detect(BuildFailure failure, BuildSetup setup) {
        SessionInfo session = failure == null ? null : failure.getSession();
        MavenBehavior fromBuild = session == null ? ASSUMED : of(session.getMavenVersion(), Source.BUILD);
        if (!fromBuild.isAssumed()) {
            return fromBuild;
        }
        MavenBehavior fromSetup = setup == null ? ASSUMED : of(setup.getMavenVersion(), Source.SETUP);
        if (session != null && session.hasMaven4Messages()) {
            // Die Einstellungen nennen die genauere Version, aber nur, wenn sie zur Generation des Logs passt
            return fromSetup.generation == Generation.MAVEN_4 ? fromSetup : MAVEN_4_BY_MESSAGES;
        }
        return fromSetup;
    }

    private static MavenBehavior of(String version, Source source) {
        int major = major(version);
        if (major < 0) {
            return ASSUMED;
        }
        return new MavenBehavior(version.trim(), major >= 4 ? Generation.MAVEN_4 : Generation.MAVEN_3, source);
    }

    /** Hauptversion vor dem ersten Punkt oder Bindestrich, {@code -1} ohne führende Ziffer. */
    private static int major(String version) {
        if (version == null) {
            return -1;
        }
        String v = version.trim();
        int end = 0;
        while (end < v.length() && end < 9 && Character.isDigit(v.charAt(end))) {
            end++;
        }
        return end == 0 ? -1 : Integer.parseInt(v.substring(0, end));
    }

    /** Genaue Version, etwa {@code "3.9.11"}; {@code null}, wenn nur die Generation bekannt oder alles angenommen ist. */
    public String getVersion() { return version; }

    public Generation getGeneration() { return generation; }

    public Source getSource() { return source; }

    /** {@code true}, wenn die Version unbekannt ist und wie Maven {@value #ASSUMED_VERSION} gerechnet wird. */
    public boolean isAssumed() { return source == Source.ASSUMED; }

    public boolean isMaven4() { return generation == Generation.MAVEN_4; }

    /** Sperrt Maven http-Repositories (ab 3.8.1)? Unbekannt zählt als neu, also ja. */
    public boolean blocksHttpRepositories() {
        return version == null || MavenVersion.compare(version, HTTP_BLOCKER_SINCE) >= 0;
    }

    /** Übernimmt das {@code mvn}-Skript Argumente aus {@code MAVEN_ARGS} (ab 3.9.0)? Unbekannt zählt als neu, also ja. */
    public boolean readsMavenArgs() {
        return version == null || MavenVersion.compare(version, MAVEN_ARGS_SINCE) >= 0;
    }

    /** Java-Version, die diese Maven-Version zur Laufzeit mindestens braucht, oder {@code 0} ohne eigene Grenze. */
    public int requiredJava() {
        return isMaven4() ? MAVEN_4_JAVA : 0;
    }

    /** Älter als die kleinste Version, die aktuelle Plugins noch unterstützen (3.6.3)? Unbekannt: nein. */
    public boolean isOlderThanSupported() {
        return version != null && MavenVersion.compare(version, OLDEST_SUPPORTED) < 0;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof MavenBehavior)) {
            return false;
        }
        MavenBehavior other = (MavenBehavior) o;
        return generation == other.generation && source == other.source
                && (version == null ? other.version == null : version.equals(other.version));
    }

    @Override
    public int hashCode() {
        return 31 * (31 * (version == null ? 0 : version.hashCode()) + generation.hashCode()) + source.hashCode();
    }

    @Override
    public String toString() {
        return "MavenBehavior[" + (version == null ? generation : version) + ", " + source + "]";
    }
}
