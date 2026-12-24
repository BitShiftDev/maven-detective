package io.github.bitshiftdev.mavendetective.core.pom;

import io.github.bitshiftdev.mavendetective.core.base.Text;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Entscheidet wie Mavens {@code ProfileSelector}, welche Profile einer POM gelten: ausdrücklich an- oder abgeschaltete
 * ({@code -P}), Bedingungen aus {@code <activation>} und {@code activeByDefault}, das nur zählt, solange kein anderes
 * Profil derselben POM aktiv ist.
 *
 * <p>Was über den Lauf nicht bekannt ist, wird nicht geraten: Ein Profil, dessen Bedingung davon abhängt, gilt als
 * unentschieden ({@link Selection#getUndecided()}). Mit {@link #UNKNOWN} sind das alle mit Bedingung.
 *
 * <p>Unveränderlich und damit threadsicher; {@code <file>}-Bedingungen lesen beim Auswerten das Dateisystem.
 */
public final class ProfileContext {

    /** Nichts über den Lauf bekannt: nur {@code activeByDefault} lässt sich entscheiden. */
    public static final ProfileContext UNKNOWN = builder().build();

    private static final Pattern EXPRESSION = Pattern.compile("\\$\\{([^}]+)}");
    /** Von Maven oder der JVM gesetzte Properties, deren Wert hier nicht bekannt ist. */
    private static final Pattern RUNTIME_PROPERTY = Pattern.compile(
            "(?:java|jdk|sun|user|file|path|line|native|stdout|stderr)\\..*"
                    + "|maven\\.(?:version|build\\.version|home|conf|multiModuleProjectDirectory|repo\\.local)");

    /** Aktive und unentschiedene Profile einer POM, je in Dokumentreihenfolge. */
    public static final class Selection {
        final List<PomFile.Profile> active;
        final List<PomFile.Profile> undecided;

        Selection(List<PomFile.Profile> active, List<PomFile.Profile> undecided) {
            this.active = Collections.unmodifiableList(active);
            this.undecided = Collections.unmodifiableList(undecided);
        }

        public List<PomFile.Profile> getActive() { return active; }

        /** Profile, deren Bedingung von etwas Unbekanntem abhängt. */
        public List<PomFile.Profile> getUndecided() { return undecided; }
    }

    private final Set<String> on;
    private final Set<String> off;
    /** {@code -D}-Properties; schlagen Umgebung und JVM. */
    private final Map<String, String> userProperties;
    private final Map<String, String> env;
    private final boolean externalPom;
    /** Umgebung bekannt: nicht gesetzte Properties fehlen dann sicher. */
    private final boolean environmentKnown;
    private final String javaVersion;
    private final Path userHome;
    private final String osName;
    private final String osArch;
    private final String osVersion;

    private ProfileContext(Builder b) {
        this.on = Collections.unmodifiableSet(new HashSet<String>(b.on));
        this.off = Collections.unmodifiableSet(new HashSet<String>(b.off));
        this.userProperties = Collections.unmodifiableMap(new HashMap<String, String>(b.userProperties));
        this.env = Collections.unmodifiableMap(new HashMap<String, String>(b.env));
        this.externalPom = b.externalPom;
        this.environmentKnown = b.environmentKnown;
        this.javaVersion = b.javaVersion;
        this.userHome = b.userHome;
        this.osName = b.osName;
        this.osArch = b.osArch;
        this.osVersion = b.osVersion;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Derselbe Lauf aus Sicht einer POM, die nicht selbst gebaut wird (importiertes BOM, Dependency aus dem Repository):
     * {@code -P} gilt dort nicht, die Umgebung schon, und einen Projektordner für {@code <file>} gibt es nicht.
     */
    ProfileContext forExternalPom() {
        Builder b = new Builder();
        b.externalPom = true;
        b.userProperties.putAll(userProperties);
        b.env.putAll(env);
        b.environmentKnown = environmentKnown;
        b.javaVersion = javaVersion;
        b.userHome = userHome;
        b.osName = osName;
        b.osArch = osArch;
        b.osVersion = osVersion;
        return b.build();
    }

    /**
     * Welche Profile von {@code pom} gelten, wenn {@code module} gebaut wird. {@code module} ist {@code pom} selbst oder
     * ein Kind: Maven prüft auch die Bedingungen der Parents im Ordner und mit dem Packaging des Moduls.
     */
    public Selection select(PomFile pom, PomFile module) {
        if (pom.getProfiles().isEmpty()) {
            return new Selection(Collections.<PomFile.Profile>emptyList(), Collections.<PomFile.Profile>emptyList());
        }
        List<Boolean> decisions = new ArrayList<Boolean>();
        boolean anyActive = false;
        boolean anyUndecided = false;
        for (PomFile.Profile p : pom.getProfiles()) {
            Boolean decision = off.contains(p.getId()) ? Boolean.FALSE
                    : on.contains(p.getId()) ? Boolean.TRUE : matches(p.activation, pom, module);
            decisions.add(decision);
            anyActive |= Boolean.TRUE.equals(decision);
            anyUndecided |= decision == null;
        }
        List<PomFile.Profile> active = new ArrayList<PomFile.Profile>();
        List<PomFile.Profile> undecided = new ArrayList<PomFile.Profile>();
        for (int i = 0; i < decisions.size(); i++) {
            PomFile.Profile p = pom.getProfiles().get(i);
            Boolean decision = decisions.get(i);
            if (Boolean.FALSE.equals(decision) && p.activeByDefault && !off.contains(p.getId()) && !anyActive) {
                decision = anyUndecided ? null : Boolean.TRUE;
            }
            if (decision == null) {
                undecided.add(p);
            } else if (decision) {
                active.add(p);
            }
        }
        return new Selection(active, undecided);
    }

    /** Alle Bedingungen müssen zutreffen; {@code null}: hängt von etwas Unbekanntem ab. */
    private Boolean matches(PomFile.Activation a, PomFile pom, PomFile module) {
        if (a == null) {
            return Boolean.FALSE;
        }
        List<Boolean> conditions = new ArrayList<Boolean>();
        if (a.jdk != null) {
            conditions.add(javaVersion == null ? null : Boolean.valueOf(JdkCondition.matches(a.jdk, javaVersion)));
        }
        if (a.os) {
            conditions.add(osName == null ? null : Boolean.valueOf(OsCondition.matches(a, osName, osArch, osVersion)));
        }
        if (a.property) {
            conditions.add(property(a, module));
        }
        if (a.file) {
            conditions.add(file(a, pom, module));
        }
        if (a.packaging != null) {
            conditions.add(a.packaging.equals(module.getPackaging()));
        }
        if (a.condition != null) {
            conditions.add(null);
        }
        if (conditions.contains(Boolean.FALSE) || conditions.isEmpty()) {
            return Boolean.FALSE;
        }
        return conditions.contains(null) ? null : Boolean.TRUE;
    }

    private Boolean property(PomFile.Activation a, PomFile module) {
        String name = a.propertyName == null ? "" : a.propertyName;
        boolean absent = name.startsWith("!");
        if (absent) {
            name = name.substring(1);
        }
        if (name.isEmpty()) {
            return Boolean.FALSE;
        }
        String actual = "packaging".equals(name) && !userProperties.containsKey(name) ? module.getPackaging() : value(name);
        if (actual == null && !isKnownToBeUnset(name)) {
            return null;
        }
        String expected = a.propertyValue;
        if (expected != null && !expected.isEmpty()) {
            boolean other = expected.startsWith("!");
            return other != (other ? expected.substring(1) : expected).equals(actual);
        }
        return absent != (actual != null && !actual.isEmpty());
    }

    private Boolean file(PomFile.Activation a, PomFile pom, PomFile module) {
        boolean exists = a.fileExists != null && !a.fileExists.isEmpty();
        String raw = exists ? a.fileExists : a.fileMissing;
        if (raw == null || raw.isEmpty()) {
            return Boolean.FALSE;
        }
        Path basedir = module.getFile().getParent();
        Matcher m = EXPRESSION.matcher(raw);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String name = m.group(1);
            String value;
            if ("basedir".equals(name) || "project.basedir".equals(name)) {
                if (externalPom) {
                    return Boolean.FALSE;
                }
                value = basedir.toString();
            } else {
                PomFile.Property own = pom.getProperties().get(name);
                value = own != null ? own.getValue() : value(name);
            }
            if (value == null && isKnownToBeUnset(name)) {
                value = m.group(); // Maven lässt den Ausdruck stehen und sucht einen Ordner dieses Namens
            } else if (value == null || value.contains("${")) {
                return null;
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(value));
        }
        m.appendTail(sb);
        // Der Pfad kommt aus einer womöglich fremden POM: keine Netzwerkpfade öffnen
        Path path = Text.localPath(sb.toString());
        if (path == null) {
            return null;
        }
        if (externalPom && !path.isAbsolute()) {
            return Boolean.FALSE;
        }
        return exists == Files.exists(basedir.resolve(path));
    }

    /** Wert wie in Mavens User- und System-Properties; {@code null}, wenn nicht gesetzt oder nicht bekannt. */
    private String value(String name) {
        if (userProperties.containsKey(name)) {
            return userProperties.get(name);
        }
        if (name.startsWith("env.")) {
            return env.get(name.substring("env.".length()));
        }
        if ("java.version".equals(name)) {
            return javaVersion;
        }
        if ("user.home".equals(name)) {
            return userHome == null ? null : userHome.toString();
        }
        return "os.name".equals(name) ? osName : "os.arch".equals(name) ? osArch : "os.version".equals(name) ? osVersion : null;
    }

    private boolean isKnownToBeUnset(String name) {
        return environmentKnown && !RUNTIME_PROPERTY.matcher(name).matches();
    }

    /** Sammelt, was über den Lauf bekannt ist; alles ist freiwillig. */
    public static final class Builder {
        private final Set<String> on = new HashSet<String>();
        private final Set<String> off = new HashSet<String>();
        private final Map<String, String> userProperties = new HashMap<String, String>();
        private final Map<String, String> env = new HashMap<String, String>();
        private boolean externalPom;
        private boolean environmentKnown;
        private String javaVersion;
        private Path userHome;
        private String osName;
        private String osArch;
        private String osVersion;

        private Builder() {
        }

        /** Mit {@code -P} an- und abgeschaltete Profile; abgeschaltet gewinnt. */
        public Builder explicit(Collection<String> active, Collection<String> inactive) {
            on.addAll(active);
            off.addAll(inactive);
            return this;
        }

        /** {@code -D}-Properties des Laufs. */
        public Builder userProperties(Map<String, String> properties) {
            userProperties.putAll(properties);
            return this;
        }

        /** Version des JDK, mit dem Maven läuft, etwa {@code 17.0.9}; {@code null}: unbekannt. */
        public Builder javaVersion(String version) {
            this.javaVersion = version == null || version.isEmpty() ? null : version;
            return this;
        }

        /**
         * Umgebung, in der Maven läuft. Danach gelten auch nicht gesetzte Properties als bekannt.
         *
         * @param userHome {@code null}, wenn unbekannt
         */
        public Builder environment(Map<String, String> variables, Path userHome) {
            this.env.putAll(variables);
            this.userHome = userHome;
            this.environmentKnown = true;
            return this;
        }

        /** Betriebssystem wie in den System-Properties {@code os.name}, {@code os.arch}, {@code os.version}. */
        public Builder os(String name, String arch, String version) {
            this.osName = name;
            this.osArch = arch;
            this.osVersion = version;
            return this;
        }

        public ProfileContext build() {
            return new ProfileContext(this);
        }
    }
}
