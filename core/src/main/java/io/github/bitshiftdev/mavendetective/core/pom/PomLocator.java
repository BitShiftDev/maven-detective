package io.github.bitshiftdev.mavendetective.core.pom;

import io.github.bitshiftdev.mavendetective.core.Texts;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Findet POMs wie Maven: Parent über {@code relativePath}, sonst im Reactor, sonst im lokalen
 * Repository. Geht nie ins Netz – fehlt eine POM lokal, steht das in {@link #getMissing()}.
 */
public final class PomLocator {

    private final ProjectPoms reactor;
    private final Path localRepository;
    private final ProfileContext profiles;
    private final ProfileContext externalProfiles;
    /** Modelle der Projekt-POMs und eigenständiger POMs aus dem Repository, je Datei. */
    private final Map<Path, EffectiveModel> models = new HashMap<Path, EffectiveModel>();
    /** Modelle importierter BOMs: ohne die mit {@code -P} gewählten Profile, siehe {@link #importedModel}. */
    private final Map<Path, EffectiveModel> importedModels = new HashMap<Path, EffectiveModel>();
    private final Set<String> missing = new LinkedHashSet<String>();
    /** Reactor-POMs nach {@code groupId:artifactId}; lazy, siehe {@link #reactor(String, String)}. */
    private Map<String, List<ReactorPom>> reactorIndex;
    /** POMs, deren Inhalt nur im Speicher geändert ist (Upgrade-Simulation); gehen vor die Platte. */
    private final Map<Path, PomFile> overrides;
    /** Wenn gesetzt: jede gelesene POM und jede Datei eines benutzten Modells (Kette, BOMs) landet hier. */
    private Set<Path> touched;

    /**
     * Ohne Wissen über den Lauf: Von den Profilen gelten nur die mit {@code activeByDefault}.
     *
     * @param projectRoot     Wurzel des Reactors (darf {@code null} sein)
     * @param localRepository lokales Repository, meist {@code ~/.m2/repository}
     */
    public PomLocator(Path projectRoot, Path localRepository) {
        this(new ProjectPoms(projectRoot), localRepository, ProfileContext.UNKNOWN);
    }

    /**
     * Teilt sich die gelesenen POMs mit {@code reactor}; dessen {@code Cancellation} wird vor jedem Dateizugriff geprüft,
     * damit eine IDE-Inspection abbrechen kann (die Exception des Aufrufers geht unverändert durch).
     *
     * @param profiles entscheidet, welche Profile in die Modelle eingehen
     */
    public PomLocator(ProjectPoms reactor, Path localRepository, ProfileContext profiles) {
        if (reactor == null || profiles == null) {
            throw new IllegalArgumentException("reactor und profiles dürfen nicht null sein");
        }
        this.reactor = reactor;
        this.localRepository = localRepository;
        this.profiles = profiles;
        this.externalProfiles = profiles.forExternalPom();
        this.overrides = Collections.emptyMap();
    }

    /** Die gelesenen POMs bleiben, effektive Modelle nicht: Sie können von einer geänderten Datei abhängen. */
    private PomLocator(PomLocator base, Map<Path, PomFile> overrides) {
        this.reactor = base.reactor;
        this.localRepository = base.localRepository;
        this.profiles = base.profiles;
        this.externalProfiles = base.externalProfiles;
        this.overrides = overrides;
    }

    /**
     * Ein Locator, der dieselben POMs findet, für die angegebenen Dateien aber den übergebenen Text
     * liest statt der Platte – „was wäre, wenn die POM so aussähe?“ (Modul A6). Gelesene POMs werden
     * übernommen, effektive Modelle nicht, damit keines der alten Fassung übrig bleibt.
     *
     * @throws IllegalArgumentException wenn ein Text kein gültiges XML ist
     */
    public PomLocator withOverrides(Map<Path, String> contents) {
        Map<Path, PomFile> parsed = new HashMap<Path, PomFile>(overrides);
        for (Map.Entry<Path, String> e : contents.entrySet()) {
            Path key = e.getKey().toAbsolutePath().normalize();
            try {
                parsed.put(key, PomFile.parse(key, e.getValue()));
            } catch (Exception ex) {
                throw new IllegalArgumentException(Texts.t("pom.invalid.after.change", key, ex.getMessage()), ex);
            }
        }
        PomLocator changed = new PomLocator(this, parsed);
        for (Path key : new ArrayList<Path>(parsed.keySet())) {
            changed.completeParent(key, new HashSet<Path>());
        }
        return changed;
    }

    /** Ergänzt einer geänderten POM die Koordinaten, die ihr {@code <parent>} weglässt (Modell 4.1.0). */
    private void completeParent(Path key, Set<Path> seen) {
        PomFile pom = overrides.get(key);
        if (pom == null || !pom.needsParentCoordinates() || !seen.add(key)) {
            return;
        }
        Path parent = ProjectPoms.parentFile(pom);
        completeParent(parent, seen);
        overrides.put(key, pom.withParent(load(parent)));
    }

    public Path getLocalRepository() { return localRepository; }

    /**
     * Ab jetzt jede POM merken, die gelesen oder über ein Modell (Parent-Kette, BOM-Importe) benutzt wird;
     * {@code null} beendet das. Damit weiß die Upgrade-Simulation, welche Module eine Änderung überhaupt sehen.
     * Nicht thread-sicher (wie der ganze Locator).
     */
    public void recordTouched(Set<Path> sink) {
        this.touched = sink;
    }

    private void touch(EffectiveModel m, Set<EffectiveModel> seen) {
        if (!seen.add(m)) {
            return;
        }
        for (PomFile p : m.getChain()) {
            touched.add(p.getFile());
        }
        for (EffectiveModel.ImportStep step : m.getImports()) {
            if (step.model != null) {
                touched.add(step.bom.getFile());
                touch(step.model, seen);
            }
        }
    }

    /** Alle lesbaren POMs des Projekts, siehe {@link ProjectPoms#all()}. */
    public List<PomFile> reactorPoms() {
        List<PomFile> out = new ArrayList<PomFile>();
        for (ProjectPoms.Pom p : reactor.all()) {
            PomFile f = load(p.file);
            if (f != null) {
                out.add(f);
            }
        }
        return out;
    }

    /** Koordinaten, deren POM weder im Projekt noch im lokalen Repository lag. */
    public List<String> getMissing() {
        return Collections.unmodifiableList(new ArrayList<String>(missing));
    }

    /** Wurden nicht alle Module des Projekts gelesen, siehe {@link ProjectPoms#isTruncated()}? */
    public boolean isTruncated() { return reactor.isTruncated(); }

    /** Liest eine POM-Datei (gecacht); {@code null}, wenn sie fehlt oder kaputt ist. */
    public PomFile load(Path file) {
        Path key = file.toAbsolutePath().normalize();
        // bekannte Datei ohne Dateisystem-Aufruf: load() läuft je Modell und je Parent-Suche, bei Hunderten Modulen oft
        if (!overrides.containsKey(key) && !reactor.isRead(key) && Files.isDirectory(key)) {
            key = key.resolve("pom.xml");
        }
        if (touched != null) {
            touched.add(key);
        }
        if (overrides.containsKey(key)) {
            return overrides.get(key);
        }
        ProjectPoms.Pom pom = reactor.read(key);
        return pom == null ? null : pom.model();
    }

    /**
     * Effektives Modell (Vererbung, aktive Profile, BOM-Importe) einer POM, gecacht pro Datei. Für POMs aus dem lokalen
     * Repository gelten die mit {@code -P} gewählten Profile nicht.
     */
    public EffectiveModel model(PomFile pom) {
        boolean external = localRepository != null && pom.getFile().startsWith(localRepository.toAbsolutePath().normalize());
        return external ? importedModel(pom) : model(pom, models, profiles);
    }

    /** Modell eines importierten BOMs: Maven baut es für sich, ohne {@code -P} – auch wenn es ein Modul des Projekts ist. */
    EffectiveModel importedModel(PomFile pom) {
        return model(pom, importedModels, externalProfiles);
    }

    private EffectiveModel model(PomFile pom, Map<Path, EffectiveModel> built, ProfileContext context) {
        EffectiveModel m = built.get(pom.getFile());
        if (m == null) {
            m = new EffectiveModel(pom, this, context);
            built.put(pom.getFile(), m);
            m.build();
        }
        if (touched != null) {
            touch(m, new HashSet<EffectiveModel>());
        }
        return m;
    }

    /** Ergänzt {@code pom}, was der Reactor über weggelassene Koordinaten weiß (Modell 4.1.0). */
    PomFile withInferredDependencies(PomFile pom) {
        return pom.withInferredDependencies(new PomFile.Reactor() {
            @Override
            public PomFile module(String groupId, String artifactId) {
                if (groupId == null) {
                    ProjectPoms.Pom found = reactor.find(null, artifactId);
                    return found == null ? null : found.model();
                }
                List<ReactorPom> found = reactor(groupId, artifactId);
                return found.isEmpty() ? null : found.get(0).model;
            }
        });
    }

    /** Parent-POM; {@code null}, wenn es keinen gibt oder er lokal nicht zu finden ist. */
    public PomFile parentOf(PomFile child) {
        if (!child.hasParent()) {
            return null;
        }
        String rel = child.getParentRelativePath();
        if (rel == null || !rel.isEmpty()) {
            Path candidate = child.getFile().getParent().resolve(rel == null ? "../pom.xml" : rel);
            PomFile p = load(candidate);
            if (p != null && matches(p, child.getParentGroupId(), child.getParentArtifactId(), child.getParentVersion())) {
                return p;
            }
        }
        return byCoordinates(child.getParentGroupId(), child.getParentArtifactId(), child.getParentVersion());
    }

    /**
     * POM zu Koordinaten: erst Reactor, dann lokales Repository. Reactor-POMs mit Ausdruck in der Version
     * (CI-friendly {@code ${revision}}) werden im eigenen Modell interpoliert; bleibt dort oder in der verlangten
     * Version ein {@code ${…}} offen, reicht {@code groupId:artifactId} (wie Mavens Reactor).
     */
    public PomFile byCoordinates(String groupId, String artifactId, String version) {
        if (groupId == null || artifactId == null || version == null) {
            return null;
        }
        boolean open = version.contains("${");
        for (ReactorPom r : reactor(groupId, artifactId)) {
            String v = reactorVersion(r);
            if (open || version.equals(v) || v == null || v.contains("${")) {
                PomFile f = load(r.model.getFile());
                if (f != null) {
                    return f;
                }
            }
        }
        if (localRepository != null && !open) {
            Path dir = localRepository;
            for (String segment : groupId.split("\\.")) {
                dir = dir.resolve(segment);
            }
            PomFile f = load(dir.resolve(artifactId).resolve(version).resolve(artifactId + "-" + version + ".pom"));
            if (f != null) {
                return f;
            }
        }
        missing.add(groupId + ":" + artifactId + ":" + version);
        return null;
    }

    /** Eine POM des Reactors mit (einmal) interpolierter Version. */
    private static final class ReactorPom {
        final PomFile model;
        String version;
        boolean resolved;
        boolean resolving;

        ReactorPom(PomFile model) {
            this.model = model;
        }
    }

    private List<ReactorPom> reactor(String groupId, String artifactId) {
        if (reactorIndex == null) {
            Map<String, List<ReactorPom>> index = new HashMap<String, List<ReactorPom>>();
            for (ProjectPoms.Pom p : reactor.all()) {
                if (!p.isParseable() || p.model().getArtifactId() == null || p.model().getGroupId() == null) {
                    continue;
                }
                String key = p.model().getGroupId() + ":" + p.model().getArtifactId();
                List<ReactorPom> list = index.get(key);
                if (list == null) {
                    list = new ArrayList<ReactorPom>(1);
                    index.put(key, list);
                }
                list.add(new ReactorPom(p.model()));
            }
            reactorIndex = index;
        }
        List<ReactorPom> found = reactorIndex.get(groupId + ":" + artifactId);
        return found == null ? Collections.<ReactorPom>emptyList() : found;
    }

    /**
     * Version einer Reactor-POM; {@code ${revision}} usw. im Modell der POM selbst aufgelöst. Während das Modell
     * gebaut wird (Parent im Reactor über Koordinaten), gilt die rohe Version – dann vergleicht der Aufrufer nur g:a.
     */
    private String reactorVersion(ReactorPom r) {
        if (r.resolved || r.resolving) {
            return r.resolved ? r.version : r.model.getVersion();
        }
        String v = r.model.getVersion();
        if (v != null && v.contains("${")) {
            r.resolving = true;
            try {
                PomFile f = load(r.model.getFile());
                if (f != null) {
                    String interpolated = model(f).interpolate(v).value;
                    if (interpolated != null) {
                        v = interpolated;
                    }
                }
            } finally {
                r.resolving = false;
            }
        }
        r.version = v;
        r.resolved = true;
        return v;
    }

    private static boolean matches(PomFile p, String groupId, String artifactId, String version) {
        if (!artifactId.equals(p.getArtifactId()) || groupId != null && !groupId.equals(p.getGroupId())) {
            return false;
        }
        return version == null || version.contains("${") || p.getVersion() == null || version.equals(p.getVersion());
    }
}
