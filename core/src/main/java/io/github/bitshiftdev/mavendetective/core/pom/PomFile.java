package io.github.bitshiftdev.mavendetective.core.pom;

import org.xml.sax.Attributes;
import org.xml.sax.Locator;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.XMLConstants;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Eine POM, wie sie auf der Platte steht (ohne Vererbung, ohne Interpolation), mit Zeilennummern
 * für jede Fundstelle. Grundlage für „Warum diese Version?“: Jede Station der Kette soll zur
 * richtigen Zeile springen können, auch in einer Parent-POM oder einem BOM im lokalen Repository.
 *
 * <p>Gelesen werden die Modelle 4.0.0 und 4.1.0 (Maven 4: {@code <subprojects>}, leerer {@code <parent/>}). Profile
 * stehen einzeln in {@link #getProfiles()}; welche gelten, entscheidet erst ein {@link ProfileContext}. In der Kette
 * eines {@link EffectiveModel} sind die aktiven schon eingemischt ({@link #getActiveProfiles()}).
 *
 * <p>Zwei Instanzen sind gleich, wenn sie dieselbe Datei beschreiben: Eine POM bleibt sie selbst, ob mit oder ohne
 * eingemischte Profile.
 */
public final class PomFile extends PomSection {

    /** Modell, das jedes Maven versteht. */
    public static final String MODEL_4_0_0 = "4.0.0";
    private static final String NAMESPACE_PREFIX = "http://maven.apache.org/POM/";

    /** Ein {@code <module>} bzw. {@code <subproject>} mit Zeile. */
    public static final class ModuleEntry {
        final String path;
        final int line;

        ModuleEntry(String path, int line) {
            this.path = path;
            this.line = line;
        }

        /** Wie notiert: Ordner oder POM-Datei, relativ zum Ordner dieser POM; ggf. mit {@code ${…}}. */
        public String getPath() { return path; }
        public int getLine() { return line; }

        @Override
        public String toString() { return path; }
    }

    /** Ein {@code <exclusion>} mit Zeile; {@code groupId}/{@code artifactId} dürfen {@code *} sein. */
    public static final class Exclusion {
        final String groupId;
        final String artifactId;
        final int line;

        Exclusion(String groupId, String artifactId, int line) {
            this.groupId = groupId;
            this.artifactId = artifactId;
            this.line = line;
        }

        public String getGroupId() { return groupId; }
        public String getArtifactId() { return artifactId; }
        /** Zeile von {@code <exclusion>}. */
        public int getLine() { return line; }
        public String ga() { return groupId + ":" + artifactId; }

        /** Schließt diese Exclusion {@code groupId:artifactId} aus (mit {@code *} als Platzhalter)? */
        public boolean matches(String g, String a) {
            return ("*".equals(groupId) || groupId != null && groupId.equals(g))
                    && ("*".equals(artifactId) || artifactId != null && artifactId.equals(a));
        }
    }

    /** Eine {@code <dependency>} aus {@code dependencies} oder {@code dependencyManagement}. */
    public static final class Dep {
        String groupId;
        String artifactId;
        String version;
        String type;
        String classifier;
        String scope;
        String optional;
        /** Id des Profils, das den Eintrag mitbringt; {@code null}: steht direkt unter {@code project}. */
        String profile;
        int line;
        int versionLine;
        final List<String> exclusions = new ArrayList<String>();
        final List<Exclusion> exclusionEntries = new ArrayList<Exclusion>();

        public String getGroupId() { return groupId; }
        public String getArtifactId() { return artifactId; }
        /** Roh, also ggf. mit {@code ${…}}; {@code null}, wenn keine Version angegeben ist. */
        public String getVersion() { return version; }
        public String getType() { return type == null ? "jar" : type; }
        public String getClassifier() { return classifier; }
        public String getScope() { return scope; }
        /**
         * Id des {@code <profile>}, in dem der Eintrag steht, sonst {@code null}. {@code PomEditor} ändert nur Einträge
         * direkt unter {@code project}; für die anderen bleibt der Sprung zur Zeile.
         */
        public String getProfile() { return profile; }
        /** Zeile von {@code <dependency>}. */
        public int getLine() { return line; }
        /** Zeile von {@code <version>}, sonst die von {@code <dependency>}. */
        public int getVersionLine() { return versionLine > 0 ? versionLine : line; }
        /** Ausgeschlossene {@code groupId:artifactId} (auch mit {@code *}). */
        public List<String> getExclusions() { return Collections.unmodifiableList(exclusions); }
        /** Die Exclusions mit Zeilennummer. */
        public List<Exclusion> getExclusionEntries() { return Collections.unmodifiableList(exclusionEntries); }
        /** {@code <optional>true</optional>} – wird nicht transitiv weitergegeben. */
        public boolean isOptional() { return "true".equalsIgnoreCase(optional); }

        public String ga() { return groupId + ":" + artifactId; }

        /** Schlüssel, unter dem Maven verwaltete Einträge zusammenführt. */
        public String managementKey() {
            return groupId + ":" + artifactId + ":" + getType() + (classifier == null || classifier.isEmpty() ? "" : ":" + classifier);
        }

        public boolean isImport() {
            return "import".equals(scope) && "pom".equals(type);
        }

        /** Ob groupId, artifactId, type oder classifier noch einen Ausdruck {@code ${…}} enthalten. */
        boolean hasCoordinateExpression() {
            return contains(groupId) || contains(artifactId) || contains(type) || contains(classifier);
        }

        private static boolean contains(String s) {
            return s != null && s.contains("${");
        }

        /**
         * Doppelter Eintrag derselben POM im {@code dependencyManagement}: wie Maven (Model-Builder und
         * {@code ClassicDependencyManager}) je Attribut der erste Wert – Version und Scope von hier, wenn gesetzt,
         * sonst von {@code later}; Exclusions aus beiden.
         */
        Dep mergedWith(Dep later) {
            Dep copy = withCoordinates(groupId, artifactId, type, classifier);
            if (copy.version == null) {
                copy.version = later.version;
                copy.versionLine = later.versionLine > 0 ? later.versionLine : later.line;
            }
            if (copy.scope == null) {
                copy.scope = later.scope;
            }
            for (Exclusion e : later.exclusionEntries) {
                if (!copy.exclusions.contains(e.ga())) {
                    copy.exclusions.add(e.ga());
                    copy.exclusionEntries.add(e);
                }
            }
            return copy;
        }

        /** Kopie mit anderen Koordinaten (eingesetzte Ausdrücke); Version, Scope, Zeilen und Exclusions bleiben. */
        Dep withCoordinates(String g, String a, String t, String c) {
            Dep copy = new Dep();
            copy.groupId = g;
            copy.artifactId = a;
            copy.version = version;
            copy.type = t;
            copy.classifier = c;
            copy.scope = scope;
            copy.optional = optional;
            copy.profile = profile;
            copy.line = line;
            copy.versionLine = versionLine;
            copy.exclusions.addAll(exclusions);
            copy.exclusionEntries.addAll(exclusionEntries);
            return copy;
        }

        /** Kopie mit Koordinaten eines Reactor-Moduls, wo die Angabe fehlt (Modell 4.1.0). */
        Dep inferredFrom(String moduleGroupId, String moduleVersion) {
            Dep copy = withCoordinates(groupId == null ? moduleGroupId : groupId, artifactId, type, classifier);
            copy.version = version == null ? moduleVersion : version;
            return copy;
        }
    }

    /** Ein {@code <profile>}: id, Bedingungen und Inhalt. Ob es gilt, entscheidet {@link ProfileContext}. */
    public static final class Profile extends PomSection {
        /** Platzhalter für Profile ohne {@code <id>} (Maven nennt sie {@code default}). */
        static final String DEFAULT_ID = "default";

        String id = DEFAULT_ID;
        boolean activeByDefault;
        Activation activation;

        public String getId() { return id; }

        /** Setzt das Profil Properties oder {@code dependencyManagement}, kann also Versionen ändern? */
        public boolean touchesVersions() {
            return !properties.isEmpty() || !managed.isEmpty();
        }

        /** Bringt das Profil Dependencies oder {@code dependencyManagement} mit? */
        public boolean bringsDependencies() {
            return !dependencies.isEmpty() || !managed.isEmpty();
        }
    }

    /** Bedingungen aus {@code <activation>} außer {@code activeByDefault}; nicht gesetzte Teile sind {@code null}. */
    static final class Activation {
        String jdk;
        boolean os;
        String osName;
        String osFamily;
        String osArch;
        String osVersion;
        boolean property;
        String propertyName;
        String propertyValue;
        boolean file;
        String fileExists;
        String fileMissing;
        String packaging;
        /** Ausdruck aus Modell 4.1.0, den wir nicht auswerten. */
        String condition;
    }

    /** Eine Property mit ihrer Zeile. */
    public static final class Property {
        final String name;
        final String value;
        final int line;
        final String profile;

        Property(String name, String value, int line, String profile) {
            this.name = name;
            this.value = value;
            this.line = line;
            this.profile = profile;
        }

        public String getName() { return name; }
        public String getValue() { return value; }
        public int getLine() { return line; }
        /** Id des Profils, das die Property setzt; {@code null}: steht direkt unter {@code project}. */
        public String getProfile() { return profile; }
    }

    private final Path file;
    String groupId;
    String artifactId;
    String version;
    String packaging;
    String parentGroupId;
    String parentArtifactId;
    String parentVersion;
    String parentRelativePath;
    boolean parentRelativePathSet;
    boolean parentElement;
    int parentLine;
    String modelVersion;
    int modelVersionLine;
    /** Dependencies ohne {@code groupId}: ab Modell 4.1.0 erlaubt, wenn das Artifact ein Modul des Reactors ist. */
    final List<Dep> withoutGroupId = new ArrayList<Dep>();
    final List<Dep> managedWithoutGroupId = new ArrayList<Dep>();
    final List<Profile> profiles = new ArrayList<Profile>();
    final List<Profile> activeProfiles = new ArrayList<Profile>();
    final List<Profile> undecidedProfiles = new ArrayList<Profile>();
    boolean relocated;
    String relocationGroupId;
    String relocationArtifactId;
    String relocationVersion;

    private PomFile(Path file) {
        this.file = file;
    }

    private PomFile copy() {
        PomFile c = new PomFile(file);
        c.copyFrom(this);
        c.groupId = groupId;
        c.artifactId = artifactId;
        c.version = version;
        c.packaging = packaging;
        c.parentGroupId = parentGroupId;
        c.parentArtifactId = parentArtifactId;
        c.parentVersion = parentVersion;
        c.parentRelativePath = parentRelativePath;
        c.parentRelativePathSet = parentRelativePathSet;
        c.parentElement = parentElement;
        c.parentLine = parentLine;
        c.modelVersion = modelVersion;
        c.modelVersionLine = modelVersionLine;
        c.withoutGroupId.addAll(withoutGroupId);
        c.managedWithoutGroupId.addAll(managedWithoutGroupId);
        c.profiles.addAll(profiles);
        c.activeProfiles.addAll(activeProfiles);
        c.undecidedProfiles.addAll(undecidedProfiles);
        c.relocated = relocated;
        c.relocationGroupId = relocationGroupId;
        c.relocationArtifactId = relocationArtifactId;
        c.relocationVersion = relocationVersion;
        return c;
    }

    /** Diese POM mit eingemischten aktiven Profilen; ohne aktive und unentschiedene dieselbe Instanz. */
    PomFile withProfiles(ProfileContext.Selection selection) {
        if (selection.active.isEmpty() && selection.undecided.isEmpty()) {
            return this;
        }
        PomFile c = copy();
        for (Profile p : selection.active) {
            c.inject(p);
        }
        c.activeProfiles.addAll(selection.active);
        c.undecidedProfiles.addAll(selection.undecided);
        return c;
    }

    /** Fehlen dem {@code <parent>} Koordinaten, die sich aus der POM unter {@code relativePath} ergeben? */
    boolean needsParentCoordinates() {
        return parentElement && (parentGroupId == null || parentArtifactId == null || parentVersion == null)
                && !(parentRelativePathSet && parentRelativePath.isEmpty());
    }

    /** Diese POM mit den Koordinaten von {@code parent}, soweit die eigenen Angaben dazu passen; sonst dieselbe Instanz. */
    PomFile withParent(PomFile parent) {
        if (parent == null || parentGroupId != null && !parentGroupId.equals(parent.getGroupId())
                || parentArtifactId != null && !parentArtifactId.equals(parent.getArtifactId())
                || parentVersion != null && !parentVersion.equals(parent.getVersion())) {
            return this;
        }
        PomFile c = copy();
        c.parentGroupId = parent.getGroupId();
        c.parentArtifactId = parent.getArtifactId();
        c.parentVersion = parent.getVersion();
        return c;
    }

    /** Liefert zu Koordinaten die POM eines Reactor-Moduls, sonst {@code null}. */
    interface Reactor {
        /** {@code groupId} darf {@code null} sein. */
        PomFile module(String groupId, String artifactId);
    }

    /**
     * Ab Modell 4.1.0 dürfen Dependencies auf Module des Reactors Version und groupId weglassen; hier werden sie
     * ergänzt wie von Maven 4. Ist nichts zu ergänzen: dieselbe Instanz.
     */
    PomFile withInferredDependencies(Reactor reactor) {
        if (isModel400()) {
            return this;
        }
        List<Dep> deps = inferred(dependencies, withoutGroupId, reactor);
        List<Dep> management = inferred(managed, managedWithoutGroupId, reactor);
        if (deps == null && management == null) {
            return this;
        }
        PomFile c = copy();
        if (deps != null) {
            c.dependencies.clear();
            c.dependencies.addAll(deps);
        }
        if (management != null) {
            c.managed.clear();
            c.managed.addAll(management);
        }
        return c;
    }

    /** {@code null}, wenn nichts ergänzt wurde. */
    private static List<Dep> inferred(List<Dep> complete, List<Dep> withoutGroupId, Reactor reactor) {
        List<Dep> out = new ArrayList<Dep>();
        boolean changed = false;
        for (Dep d : complete) {
            PomFile module = d.version == null ? reactor.module(d.groupId, d.artifactId) : null;
            out.add(module == null ? d : d.inferredFrom(module.getGroupId(), module.getVersion()));
            changed |= module != null;
        }
        for (Dep d : withoutGroupId) {
            PomFile module = reactor.module(null, d.artifactId);
            if (module != null) {
                out.add(d.inferredFrom(module.getGroupId(), module.getVersion()));
                changed = true;
            }
        }
        if (!changed) {
            return null;
        }
        if (!withoutGroupId.isEmpty()) {
            // zurück in Dokumentreihenfolge: bei gleicher Tiefe gewinnt die erste Deklaration
            Collections.sort(out, new Comparator<Dep>() {
                @Override
                public int compare(Dep a, Dep b) {
                    return Integer.compare(a.line, b.line);
                }
            });
        }
        return out;
    }

    /** Liest die Datei; wirft bei fehlender Datei oder ungültigem XML. */
    public static PomFile read(Path file) throws Exception {
        PomFile pom = new PomFile(file.toAbsolutePath().normalize());
        SAXParserFactory f = SAXParserFactory.newInstance();
        f.setNamespaceAware(false);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        SAXParser parser = f.newSAXParser();
        parser.parse(pom.file.toFile(), new Handler(pom));
        return pom;
    }

    /**
     * Liest eine POM aus Text, als stünde er in {@code file} – für Simulationen, bei denen die
     * geänderte Fassung nur im Speicher existiert (Modul A6). Wirft bei ungültigem XML.
     */
    public static PomFile parse(Path file, String xml) throws Exception {
        PomFile pom = new PomFile(file.toAbsolutePath().normalize());
        SAXParserFactory f = SAXParserFactory.newInstance();
        f.setNamespaceAware(false);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        SAXParser parser = f.newSAXParser();
        // Text aus einer Datei mit UTF-8-BOM: der SAX-Parser kennt das Zeichen nur im Bytestrom
        String text = xml.startsWith("\uFEFF") ? xml.substring(1) : xml;
        parser.parse(new org.xml.sax.InputSource(new java.io.StringReader(text)), new Handler(pom));
        return pom;
    }

    public Path getFile() { return file; }
    public String getGroupId() { return groupId != null ? groupId : parentGroupId; }
    public String getArtifactId() { return artifactId; }
    public String getVersion() { return version != null ? version : parentVersion; }
    /** Version wie im POM notiert, ohne Rückgriff auf den Parent. */
    public String getDeclaredVersion() { return version; }
    public String getPackaging() { return packaging == null || packaging.isEmpty() ? "jar" : packaging; }

    /**
     * Modellversion aus {@code <modelVersion>}, sonst aus dem Namensraum (ab 4.1.0 darf das Element fehlen);
     * {@code null}, wenn beides fehlt.
     */
    public String getModelVersion() { return modelVersion; }
    /** Zeile der Angabe, aus der {@link #getModelVersion()} stammt. */
    public int getModelVersionLine() { return modelVersionLine; }

    /** Modell 4.0.0, auch wenn die Angabe fehlt. */
    public boolean isModel400() {
        return modelVersion == null || MODEL_4_0_0.equals(modelVersion);
    }

    /** Liest nur Maven 4 diese POM (neueres Modell oder {@code <subprojects>})? Maven 3 bricht damit ab. */
    public boolean needsMaven4() {
        return !isModel400() || !subprojects.isEmpty();
    }

    /** Zeile, an der {@link #needsMaven4()} liegt; 1, wenn es nicht zutrifft. */
    public int getMaven4Line() {
        return Math.max(1, !isModel400() ? modelVersionLine : subprojects.isEmpty() ? 1 : subprojects.get(0).line);
    }

    /** Ob ein Parent bekannt ist; ein leerer {@code <parent/>} zählt, sobald seine POM gefunden ist. */
    public boolean hasParent() { return parentArtifactId != null; }
    public String getParentGroupId() { return parentGroupId; }
    public String getParentArtifactId() { return parentArtifactId; }
    public String getParentVersion() { return parentVersion; }
    /** {@code null}, wenn nicht angegeben (Maven nimmt dann {@code ../pom.xml}); leer heißt „nur Repository“. */
    public String getParentRelativePath() { return parentRelativePathSet ? parentRelativePath : null; }
    public int getParentLine() { return parentLine; }
    /** Alle Profile der POM in Dokumentreihenfolge. */
    public List<Profile> getProfiles() { return Collections.unmodifiableList(profiles); }
    /** Eingemischte Profile; leer bei einer frisch gelesenen POM. */
    public List<Profile> getActiveProfiles() { return Collections.unmodifiableList(activeProfiles); }
    /** Profile, deren Bedingung sich hier nicht entscheiden lässt; ihr Inhalt fehlt im Modell. */
    public List<Profile> getUndecidedProfiles() { return Collections.unmodifiableList(undecidedProfiles); }
    /** Steht {@code distributionManagement/relocation} in der POM (Artefakt ist umgezogen)? */
    public boolean isRelocated() { return relocated; }

    /** Ziel der Relocation als {@code groupId:artifactId:version} (fehlende Teile wie diese POM); {@code null} ohne Relocation. */
    public String relocationTarget() {
        if (!relocated) {
            return null;
        }
        return (relocationGroupId != null ? relocationGroupId : getGroupId()) + ":"
                + (relocationArtifactId != null ? relocationArtifactId : artifactId) + ":"
                + (relocationVersion != null ? relocationVersion : getVersion());
    }

    public String gav() {
        return getGroupId() + ":" + artifactId + ":" + getVersion();
    }

    public String parentGav() {
        return parentGroupId + ":" + parentArtifactId + ":" + parentVersion;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof PomFile && file.equals(((PomFile) o).file);
    }

    @Override
    public int hashCode() {
        return file.hashCode();
    }

    @Override
    public String toString() {
        return gav() + " (" + file + ")";
    }

    /** SAX-Handler, der über den Elementpfad entscheidet, was wohin gehört. */
    private static final class Handler extends DefaultHandler {
        private static final String PROFILE = "project/profiles/profile";
        private static final String ACTIVATION = PROFILE + "/activation";

        private final PomFile pom;
        private final List<String> path = new ArrayList<String>();
        private final StringBuilder text = new StringBuilder();
        private Locator locator;
        private Dep dep;
        private boolean depManaged;
        private String exclusionGroup;
        private String exclusionArtifact;
        private int exclusionLine;
        private Profile profile;
        private int elementLine;

        Handler(PomFile pom) {
            this.pom = pom;
        }

        @Override
        public void setDocumentLocator(Locator locator) {
            this.locator = locator;
        }

        private int line() {
            return locator == null ? -1 : locator.getLineNumber();
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes attributes) {
            path.add(qName);
            text.setLength(0);
            elementLine = line();
            String p = joined();
            if ("project".equals(p)) {
                modelVersionFromNamespace(attributes.getValue("xmlns"));
            } else if (PROFILE.equals(p)) {
                profile = new Profile();
            } else if (p.startsWith(ACTIVATION + "/") && path.size() == 5 && !"activeByDefault".equals(qName)) {
                startCondition(qName);
            } else if ("project/parent".equals(p)) {
                pom.parentElement = true;
                pom.parentLine = line();
            } else if ("project/distributionManagement/relocation".equals(p)) {
                pom.relocated = true;
            } else if (dep != null && p.endsWith("/dependency/exclusions/exclusion")) {
                exclusionLine = line();
            } else if ("dependency".equals(qName) && isDependency(inSection(p))) {
                dep = new Dep();
                dep.line = line();
                dep.profile = profile == null ? null : profile.id;
                depManaged = inSection(p).startsWith("dependencyManagement/");
            }
        }

        private void modelVersionFromNamespace(String namespace) {
            if (namespace != null && namespace.startsWith(NAMESPACE_PREFIX)) {
                pom.modelVersion = namespace.substring(NAMESPACE_PREFIX.length());
                pom.modelVersionLine = line();
            }
        }

        /** Eine Bedingung zählt schon, wenn ihr Element dasteht (Mavens {@code presentInConfig}). */
        private void startCondition(String name) {
            if (profile.activation == null) {
                profile.activation = new Activation();
            }
            profile.activation.os |= "os".equals(name);
            profile.activation.property |= "property".equals(name);
            profile.activation.file |= "file".equals(name);
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            text.append(ch, start, length);
        }

        @Override
        public void endElement(String uri, String localName, String qName) {
            String p = joined();
            String value = text.toString().trim();
            if (dep != null) {
                endInDependency(inSection(p), qName, value);
            } else if (PROFILE.equals(p)) {
                pom.profiles.add(profile);
                profile = null;
            } else if (p.startsWith(ACTIVATION + "/")) {
                endActivation(p.substring(ACTIVATION.length() + 1), value);
            } else if ((PROFILE + "/id").equals(p)) {
                setProfileId(value);
            } else if (!endInSection(inSection(p), qName, value)) {
                endInProject(p, value);
            }
            path.remove(path.size() - 1);
            text.setLength(0);
        }

        /** {@code <id>} darf hinter dem Inhalt stehen: schon Gelesenes trägt sonst die falsche Id. */
        private void setProfileId(String id) {
            if (id.isEmpty()) {
                return;
            }
            profile.id = id;
            for (Dep d : profile.dependencies) {
                d.profile = id;
            }
            for (Dep d : profile.managed) {
                d.profile = id;
            }
            for (Property old : new ArrayList<Property>(profile.properties.values())) {
                profile.properties.put(old.name, new Property(old.name, old.value, old.line, id));
            }
        }

        private void endInDependency(String inSection, String name, String value) {
            if (inSection.endsWith("/dependency/exclusions/exclusion/groupId")) {
                exclusionGroup = value;
            } else if (inSection.endsWith("/dependency/exclusions/exclusion/artifactId")) {
                exclusionArtifact = value;
            } else if (inSection.endsWith("/dependency/exclusions/exclusion")) {
                dep.exclusions.add(exclusionGroup + ":" + exclusionArtifact);
                dep.exclusionEntries.add(new Exclusion(exclusionGroup, exclusionArtifact, exclusionLine));
                exclusionGroup = null;
                exclusionArtifact = null;
            } else if (isDependency(inSection)) {
                addDependency();
                dep = null;
            } else if (isDependency(inSection.substring(0, Math.max(0, inSection.lastIndexOf('/'))))) {
                setField(name, value);
            }
        }

        private void setField(String field, String value) {
            if ("groupId".equals(field)) {
                dep.groupId = value;
            } else if ("artifactId".equals(field)) {
                dep.artifactId = value;
            } else if ("version".equals(field)) {
                dep.version = value;
                dep.versionLine = elementLine;
            } else if ("type".equals(field)) {
                dep.type = value;
            } else if ("classifier".equals(field)) {
                dep.classifier = value;
            } else if ("scope".equals(field)) {
                dep.scope = value;
            } else if ("optional".equals(field)) {
                dep.optional = value;
            }
        }

        private void addDependency() {
            if (dep.artifactId == null) {
                return;
            }
            if (dep.groupId != null) {
                (depManaged ? section().managed : section().dependencies).add(dep);
            } else if (profile == null) {
                (depManaged ? pom.managedWithoutGroupId : pom.withoutGroupId).add(dep);
            }
        }

        private void endActivation(String condition, String value) {
            Activation a = profile.activation;
            if ("activeByDefault".equals(condition)) {
                profile.activeByDefault = "true".equalsIgnoreCase(value);
            } else if ("jdk".equals(condition)) {
                a.jdk = value;
            } else if ("os/name".equals(condition)) {
                a.osName = value;
            } else if ("os/family".equals(condition)) {
                a.osFamily = value;
            } else if ("os/arch".equals(condition)) {
                a.osArch = value;
            } else if ("os/version".equals(condition)) {
                a.osVersion = value;
            } else if ("property/name".equals(condition)) {
                a.propertyName = value;
            } else if ("property/value".equals(condition)) {
                a.propertyValue = value;
            } else if ("file/exists".equals(condition)) {
                a.fileExists = value;
            } else if ("file/missing".equals(condition)) {
                a.fileMissing = value;
            } else if ("packaging".equals(condition)) {
                a.packaging = value;
            } else if ("condition".equals(condition)) {
                a.condition = value;
            }
        }

        /** Gemeinsame Teile von Projekt und Profil; {@code false}, wenn das Element nicht dazugehört. */
        private boolean endInSection(String inSection, String name, String value) {
            if (inSection.startsWith("properties/") && inSection.indexOf('/', "properties/".length()) < 0) {
                // doppelt definiert: wie Maven gewinnt die letzte Angabe
                section().properties.put(name, new Property(name, value, elementLine, profile == null ? null : profile.id));
            } else if ("modules/module".equals(inSection)) {
                section().modules.add(new ModuleEntry(value, elementLine));
            } else if ("subprojects/subproject".equals(inSection)) {
                section().subprojects.add(new ModuleEntry(value, elementLine));
            } else {
                return false;
            }
            return true;
        }

        private void endInProject(String p, String value) {
            if ("project/modelVersion".equals(p)) {
                pom.modelVersion = value;
                pom.modelVersionLine = elementLine;
            } else if ("project/groupId".equals(p)) {
                pom.groupId = value;
            } else if ("project/artifactId".equals(p)) {
                pom.artifactId = value;
            } else if ("project/version".equals(p)) {
                pom.version = value;
            } else if ("project/packaging".equals(p)) {
                pom.packaging = value;
            } else if ("project/parent/groupId".equals(p)) {
                pom.parentGroupId = value;
            } else if ("project/parent/artifactId".equals(p)) {
                pom.parentArtifactId = value;
            } else if ("project/parent/version".equals(p)) {
                pom.parentVersion = value;
            } else if ("project/parent/relativePath".equals(p)) {
                pom.parentRelativePath = value;
                pom.parentRelativePathSet = true;
            } else if ("project/distributionManagement/relocation/groupId".equals(p)) {
                pom.relocationGroupId = value.isEmpty() ? null : value;
            } else if ("project/distributionManagement/relocation/artifactId".equals(p)) {
                pom.relocationArtifactId = value.isEmpty() ? null : value;
            } else if ("project/distributionManagement/relocation/version".equals(p)) {
                pom.relocationVersion = value.isEmpty() ? null : value;
            }
        }

        /** Wohin der gerade gelesene Inhalt gehört: in das offene Profil oder das Projekt. */
        private PomSection section() {
            return profile != null ? profile : pom;
        }

        /** Pfad unterhalb von {@code project} bzw. {@code project/profiles/profile}. */
        private String inSection(String p) {
            String prefix = profile != null ? PROFILE + "/" : "project/";
            return p.startsWith(prefix) ? p.substring(prefix.length()) : "";
        }

        private static boolean isDependency(String inSection) {
            return "dependencies/dependency".equals(inSection) || "dependencyManagement/dependencies/dependency".equals(inSection);
        }

        private String joined() {
            StringBuilder sb = new StringBuilder();
            for (String s : path) {
                if (sb.length() > 0) {
                    sb.append('/');
                }
                sb.append(s);
            }
            return sb.toString();
        }
    }
}
