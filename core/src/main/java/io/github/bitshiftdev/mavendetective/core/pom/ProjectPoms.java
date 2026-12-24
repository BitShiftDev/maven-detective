package io.github.bitshiftdev.mavendetective.core.pom;

import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.base.Text;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Die POMs eines Projekts, je Instanz einmal eingelesen, und die einzige Suche nach den Modulen des Reactors.
 *
 * <p>Gefunden werden Module wie bei Maven über {@code <modules>} bzw. {@code <subprojects>}, gleich wie ihr Ordner
 * heißt. {@link #reactor(ProfileContext)} liefert genau die Module eines Laufs, {@link #all()} die des Projekts: auch
 * aus Profilen, die gerade nicht aktiv sind. Nur wo es keine lesbare POM zum Verfolgen gibt, durchsucht {@link #all()}
 * stattdessen die Ordner.
 */
public final class ProjectPoms {

    /** Schützt vor Endlos-Projekten; weit über den größten bekannten Reactors (gut 1.500 Module). */
    static final int MAX_POMS = 10000;
    /** Nur für die Ordner-Suche ohne {@code <modules>}. */
    private static final int MAX_DEPTH = 6;
    private static final Set<String> SKIP_DIRS = new HashSet<String>(Arrays.asList(
            "target", "node_modules", "build", "out", "src"));

    /** Eine POM-Datei: ihr Text und, sofern lesbar, das Modell. */
    public static final class Pom {
        public final Path file;
        private final PomFile model;
        private List<String> lines;

        Pom(Path file, PomFile model) {
            this.file = file;
            this.model = model;
        }

        /** Gelesene POM; {@code null}, wenn die Datei kein gültiges XML ist. */
        public PomFile model() { return model; }

        public boolean isParseable() { return model != null; }

        /** Textzeilen, beim ersten Zugriff gelesen; leer, wenn die Datei inzwischen fehlt. */
        public List<String> lines() {
            if (lines == null) {
                try {
                    lines = Arrays.asList(new String(Files.readAllBytes(file), StandardCharsets.UTF_8).split("\\r?\\n", -1));
                } catch (IOException e) {
                    lines = Collections.emptyList();
                }
            }
            return lines;
        }

        /** Erste Zeile (ab 1), die den Text enthält, oder -1. */
        public int lineOf(String needle) {
            List<String> all = lines();
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).contains(needle)) {
                    return i + 1;
                }
            }
            return -1;
        }
    }

    /** Fundstelle in einer POM. */
    public static final class Location {
        public final Pom pom;
        public final int line;

        public Location(Pom pom, int line) {
            this.pom = pom;
            this.line = line;
        }
    }

    private final Path root;
    private final Cancellation cancellation;
    private List<Pom> poms;
    private int limit = MAX_POMS;
    private boolean truncated;
    private final Map<Path, Pom> cache = new HashMap<Path, Pom>();
    /** Gelesene POMs über mehrere Instanzen hinweg (IDE: jeder Highlighting-Lauf baut eine neue). */
    private final PomCache shared;

    public ProjectPoms(Path root) {
        this(root, Cancellation.NONE);
    }

    /** Wie oben; {@code cancellation} wird je POM und je durchsuchtem Verzeichnis geprüft (IDE). */
    public ProjectPoms(Path root, Cancellation cancellation) {
        this(root, cancellation, null);
    }

    /** Wie oben; liest die POMs über {@code shared}, solange sie sich nicht ändern. */
    public ProjectPoms(Path root, Cancellation cancellation, PomCache shared) {
        // absolut, damit relativize() gegen die (absoluten) POM-Pfade funktioniert
        this.root = root == null ? null : root.toAbsolutePath().normalize();
        this.cancellation = cancellation == null ? Cancellation.NONE : cancellation;
        this.shared = shared;
    }

    /** Für Tests: andere Obergrenze als {@value #MAX_POMS}. */
    ProjectPoms limit(int poms) {
        this.limit = poms;
        return this;
    }

    public Path root() { return root; }

    /**
     * Alle Module des Projekts, Wurzel zuerst, auch aus nicht aktiven Profilen. Fehlt die Wurzel-POM oder ist eine
     * Sammel-POM kaputt, kommen die POMs aus den Ordnern darunter dazu.
     */
    public List<Pom> all() {
        if (poms == null) {
            Map<Path, Pom> found = follow(null);
            if (root != null && !found.containsKey(root.resolve("pom.xml"))) {
                scan(root, 0, found);
            }
            for (Pom p : new ArrayList<Pom>(found.values())) {
                if (!p.isParseable()) {
                    scan(p.file.getParent(), 0, found);
                }
            }
            poms = Collections.unmodifiableList(new ArrayList<Pom>(found.values()));
        }
        return poms;
    }

    /**
     * Die Module, die Maven mit {@code profiles} baut, Wurzel zuerst; leer ohne Wurzel-POM. Kaputte POMs stehen drin,
     * ihre Module nicht. Andere {@code pom.xml} unterhalb des Projekts (Beispiele, Testdaten) zählen nicht.
     */
    public List<Pom> reactor(ProfileContext profiles) {
        if (profiles == null) {
            throw new IllegalArgumentException("profiles darf nicht null sein");
        }
        return Collections.unmodifiableList(new ArrayList<Pom>(follow(profiles).values()));
    }

    /** Wurden bei einer Suche mehr als {@value #MAX_POMS} POMs gefunden und der Rest weggelassen? */
    public boolean isTruncated() { return truncated; }

    /** Folgt den Modulen in der Reihenfolge, in der sie notiert sind; {@code profiles == null}: aus allen Profilen. */
    private Map<Path, Pom> follow(ProfileContext profiles) {
        Map<Path, Pom> found = new LinkedHashMap<Path, Pom>();
        if (root == null) {
            return found;
        }
        Deque<Path> open = new ArrayDeque<Path>();
        open.push(root.resolve("pom.xml"));
        while (!open.isEmpty()) {
            cancellation.check();
            Path file = open.pop();
            Pom pom = found.containsKey(file) ? null : read(file);
            if (pom == null || isFull(found)) {
                continue;
            }
            found.put(file, pom);
            if (pom.isParseable()) {
                List<PomFile.ModuleEntry> modules = modules(pom.model(), profiles);
                for (int i = modules.size() - 1; i >= 0; i--) {
                    Path module = moduleFile(pom.model(), modules.get(i));
                    if (module != null) {
                        open.push(module);
                    }
                }
            }
        }
        return found;
    }

    private boolean isFull(Map<Path, Pom> found) {
        if (found.size() < limit) {
            return false;
        }
        truncated = true;
        return true;
    }

    /**
     * Module einer POM unter {@code profiles} ({@code null}: aus allen Profilen). Ab Modell 4.1.0 sucht Maven 4 bei
     * {@code packaging pom} ohne eigene Liste die direkten Unterordner mit {@code pom.xml} ab.
     */
    public List<PomFile.ModuleEntry> modules(PomFile pom, ProfileContext profiles) {
        List<PomFile.ModuleEntry> all = new ArrayList<PomFile.ModuleEntry>();
        if (profiles != null) {
            all.addAll(pom.withProfiles(profiles.select(pom, pom)).getModules());
        } else {
            all.addAll(pom.getModules());
            for (PomFile.Profile p : pom.getProfiles()) {
                all.addAll(p.getModules());
            }
        }
        if (pom.getModules().isEmpty() && !pom.isModel400() && "pom".equals(pom.getPackaging())) {
            all.addAll(discovered(pom));
        }
        return all;
    }

    private static List<PomFile.ModuleEntry> discovered(PomFile pom) {
        List<PomFile.ModuleEntry> out = new ArrayList<PomFile.ModuleEntry>();
        for (Path child : directories(pom.getFile().getParent())) {
            if (Files.isRegularFile(child.resolve("pom.xml"))) {
                out.add(new PomFile.ModuleEntry(String.valueOf(child.getFileName()), 1));
            }
        }
        return out;
    }

    /**
     * POM-Datei zu einem Moduleintrag, ob es sie gibt oder nicht; {@code null}, wenn der Pfad hier nicht bestimmbar ist
     * (offener Ausdruck, Netzwerkpfad, ungültige Zeichen).
     */
    public static Path moduleFile(PomFile pom, PomFile.ModuleEntry module) {
        String path = module.getPath();
        for (PomFile.Property p : pom.getProperties().values()) {
            if (path.contains("${")) {
                path = path.replace("${" + p.getName() + "}", p.getValue());
            }
        }
        Path relative = path.contains("${") ? null : Text.localPath(path);
        if (relative == null) {
            return null;
        }
        Path target = pom.getFile().getParent().resolve(relative).normalize();
        return Files.isDirectory(target) ? target.resolve("pom.xml") : target;
    }

    /** Ordner-Suche ohne {@code <modules>}: überspringt Ordner, in denen meist Erzeugtes oder Testdaten liegen. */
    private void scan(Path dir, int depth, Map<Path, Pom> found) {
        cancellation.check();
        Path file = dir.resolve("pom.xml");
        Pom pom = found.containsKey(file) ? null : read(file);
        if (pom != null && !isFull(found)) {
            found.put(file, pom);
        }
        if (depth >= MAX_DEPTH || truncated) {
            return;
        }
        for (Path child : directories(dir)) {
            if (!SKIP_DIRS.contains(String.valueOf(child.getFileName()))) {
                scan(child, depth + 1, found);
            }
        }
    }

    /** Sichtbare Unterordner nach Namen; leer, wenn {@code dir} nicht lesbar ist. */
    private static List<Path> directories(Path dir) {
        List<Path> out = new ArrayList<Path>();
        try (DirectoryStream<Path> children = Files.newDirectoryStream(dir)) {
            for (Path child : children) {
                if (Files.isDirectory(child) && !String.valueOf(child.getFileName()).startsWith(".")) {
                    out.add(child);
                }
            }
        } catch (IOException | DirectoryIteratorException ignored) {
            // unlesbares Verzeichnis: ohne seine Unterordner weiter
        }
        Collections.sort(out);
        return out;
    }

    public Pom rootPom() {
        return root == null ? null : read(root.resolve("pom.xml"));
    }

    /** Liest eine beliebige POM (auch außerhalb des Projekts); {@code null}, wenn sie nicht existiert. */
    public Pom read(Path file) {
        Path key = file.toAbsolutePath().normalize();
        if (cache.containsKey(key)) {
            return cache.get(key);
        }
        cancellation.check();
        PomFile model = parse(key);
        Pom pom = model != null || Files.isRegularFile(key) ? new Pom(key, model) : null;
        cache.put(key, pom);
        if (model != null && model.needsParentCoordinates()) {
            // schon im Cache: ein Ring aus relativePath endet so bei der noch unvollständigen POM
            pom = new Pom(key, withParent(model));
            cache.put(key, pom);
        }
        return pom;
    }

    /** Hat {@link #read} diese (absolute, normalisierte) Datei schon angesehen? */
    boolean isRead(Path key) {
        return cache.containsKey(key);
    }

    private PomFile withParent(PomFile child) {
        Pom parent = read(parentFile(child));
        return parent == null ? child : child.withParent(parent.model());
    }

    /** Datei, auf die {@code relativePath} zeigt (Vorgabe {@code ../pom.xml}), ob es sie gibt oder nicht. */
    static Path parentFile(PomFile child) {
        String rel = child.getParentRelativePath();
        Path target = child.getFile().getParent().resolve(rel == null ? "../pom.xml" : rel).normalize();
        return Files.isDirectory(target) ? target.resolve("pom.xml") : target;
    }

    private PomFile parse(Path key) {
        if (shared != null) {
            return shared.load(key);
        }
        if (!Files.isRegularFile(key)) {
            return null;
        }
        try {
            return PomFile.read(key);
        } catch (Exception e) {
            return null; // kaputte POM: bleibt als Text erhalten
        }
    }

    /** Lesbares Modul mit diesen Koordinaten; {@code groupId} darf {@code null} sein (beliebig). */
    public Pom find(String groupId, String artifactId) {
        for (Pom p : all()) {
            if (p.isParseable() && artifactId.equals(p.model().getArtifactId())
                    && (groupId == null || groupId.equals(p.model().getGroupId()))) {
                return p;
            }
        }
        return null;
    }

    /** Alle Stellen in Projekt-POMs, die den Text enthalten. */
    public List<Location> findText(String needle) {
        List<Location> out = new ArrayList<Location>();
        for (Pom p : all()) {
            List<String> lines = p.lines();
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).contains(needle)) {
                    out.add(new Location(p, i + 1));
                }
            }
        }
        return out;
    }

    /**
     * Zeilen mit ausgeblendeten Kommentaren (und auf Wunsch {@code <profiles>}-Blöcken): jedes ausgeblendete Zeichen wird
     * zum Leerzeichen, Zeilen und Spalten bleiben gleich. Für Textsuchen, die nur wirksame Angaben sehen sollen.
     */
    public static List<String> codeLines(List<String> lines, boolean withoutProfiles) {
        List<String> out = new ArrayList<String>(lines.size());
        boolean comment = false;
        int profiles = 0;
        for (String line : lines) {
            StringBuilder sb = new StringBuilder(line.length());
            int i = 0;
            while (i < line.length()) {
                if (comment) {
                    int end = line.indexOf("-->", i);
                    int stop = end < 0 ? line.length() : end + 3;
                    blank(sb, stop - i);
                    i = stop;
                    comment = end < 0;
                } else if (line.startsWith("<!--", i)) {
                    comment = true;
                    blank(sb, 4);
                    i += 4;
                } else if (withoutProfiles && opens(line, i, "profiles")) {
                    profiles++;
                    blank(sb, 1);
                    i++;
                } else if (profiles > 0 && line.startsWith("</profiles>", i)) {
                    profiles--;
                    blank(sb, 11);
                    i += 11;
                } else if (profiles > 0) {
                    blank(sb, 1);
                    i++;
                } else {
                    sb.append(line.charAt(i++));
                }
            }
            out.add(sb.toString());
        }
        return out;
    }

    /** {@code <name>} oder {@code <name attr…>} an dieser Stelle, nicht selbstschließend. */
    private static boolean opens(String line, int i, String name) {
        if (!line.startsWith("<" + name, i)) {
            return false;
        }
        int j = i + 1 + name.length();
        if (j >= line.length()) {
            return true;
        }
        char c = line.charAt(j);
        if (c == '>') {
            return true;
        }
        if (!Character.isWhitespace(c)) {
            return false;
        }
        int close = line.indexOf('>', j);
        return close < 0 || line.charAt(close - 1) != '/';
    }

    private static void blank(StringBuilder sb, int n) {
        for (int k = 0; k < n; k++) {
            sb.append(' ');
        }
    }
}
