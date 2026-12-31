package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.base.MavenVersion;
import io.github.bitshiftdev.mavendetective.core.pom.EffectiveModel;
import io.github.bitshiftdev.mavendetective.core.pom.EffectiveModel.Declared;
import io.github.bitshiftdev.mavendetective.core.pom.EffectiveModel.ImportStep;
import io.github.bitshiftdev.mavendetective.core.pom.EffectiveModel.Interpolated;
import io.github.bitshiftdev.mavendetective.core.pom.EffectiveModel.Managed;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Versionskonflikte eines Moduls: Artefakte, bei denen im Baum verschiedene Versionen verlangt werden, mit der
 * Version, die gilt, deren Herkunft und allen Stellen, die das Artefakt verlangen.
 *
 * <p>Verlangt ist die Version vor dem Eingriff von {@code dependencyManagement}. Ein Konflikt liegt vor, wenn ein
 * Vorkommen verdrängt wurde (nearest wins) oder das Management eine verlangte Version ersetzt hat. Das zweite sieht
 * man dem Baum sonst nicht an: Dort steht überall schon die festgelegte Version, auch wenn sie unter der verlangten
 * liegt. Gleiche Versionen an mehreren Stellen und Zyklen sind keine Konflikte.
 *
 * <p>Artefakte unterscheidet wie bei Maven der Schlüssel aus groupId, artifactId, Endung und Classifier. Liest nur
 * POMs aus dem Projekt und dem lokalen Repository, geht nie ins Netz. Unveränderlich, sobald gebaut.
 */
public final class ModuleConflicts {

    /** Einteilung eines Konflikts, die dringendste zuerst. */
    public enum Kind {
        /** Ein verdrängtes Vorkommen verlangt eine höhere Version als die, die gilt. */
        RISKY,
        /** Nicht riskant, aber {@code dependencyManagement} (eigene POM, Parent oder BOM) hat eine Version ersetzt. */
        MANAGED,
        /** Verdrängt wurden nur niedrigere Versionen. */
        HARMLESS
    }

    /** Eine Stelle im Baum, die das Artefakt verlangt. */
    public static final class Occurrence {
        private final DepNode node;
        private final boolean displaced;

        Occurrence(DepNode node, boolean displaced) {
            this.node = node;
            this.displaced = displaced;
        }

        public DepNode getNode() { return node; }

        /** Verlangte Version vor dem Management; {@code null}, wenn sie sich nicht bestimmen ließ. */
        public String getRequested() { return requested(node); }

        public String getScope() { return node.getScope(); }

        /** Pfad vom Modul (exklusive) bis zu diesem Vorkommen (inklusive). */
        public List<DepNode> getPath() { return Collections.unmodifiableList(node.path()); }

        /** Hier gilt die Version einer anderen Stelle. */
        public boolean isDisplaced() { return displaced; }

        /** {@code dependencyManagement} hat die verlangte Version ersetzt. */
        public boolean isReplaced() { return replaced(node); }

        /** Direkt im Modul angegeben, nicht über eine andere Dependency. */
        public boolean isDirect() { return direct(node); }
    }

    /** Woher die geltende Version kommt. */
    public static final class Origin {

        /** Art der Angabe, die die Version bestimmt. */
        public enum Type { DIRECT, MANAGED, BOM, TRANSITIVE }

        private final Type type;
        private final String name;
        private final Path file;
        private final int line;

        Origin(Type type, String name, Path file, int line) {
            this.type = type;
            this.name = name;
            this.file = file;
            this.line = line;
        }

        public Type getType() { return type; }
        /** Koordinaten des BOMs bzw. der Dependency, die die Version mitbringt; {@code null} bei den übrigen Arten. */
        public String getName() { return name; }
        /** POM mit der Angabe; {@code null}, wenn sie lokal fehlt oder nicht zum Baum passt. */
        public Path getFile() { return file; }
        /** Zeile der Angabe ab 1; {@code -1} ohne {@link #getFile()}. */
        public int getLine() { return line; }
    }

    /** Ein Artefakt mit verschiedenen verlangten Versionen. */
    public static final class Conflict {
        private final String key;
        private final String label;
        private final DepNode node;
        private final String version;
        private final List<Occurrence> occurrences;
        private final Origin origin;
        private final Kind kind;
        private final boolean belowRequested;

        Conflict(String key, String version, List<Occurrence> occurrences, Origin origin) {
            this.key = key;
            this.node = occurrences.get(0).node;
            this.label = label(node);
            this.version = version;
            this.occurrences = Collections.unmodifiableList(occurrences);
            this.origin = origin;
            boolean risky = false;
            boolean managed = false;
            boolean below = false;
            for (Occurrence o : occurrences) {
                boolean higher = isHigher(o);
                below |= higher;
                risky |= higher && o.isDisplaced();
                managed |= o.isReplaced();
            }
            this.kind = risky ? Kind.RISKY : managed ? Kind.MANAGED : Kind.HARMLESS;
            this.belowRequested = below;
        }

        public String getGroupId() { return node.getGroupId(); }
        public String getArtifactId() { return node.getArtifactId(); }
        /** Schlüssel wie {@link ModuleConflicts#key(DepNode)}, gleich für alle Vorkommen. */
        public String getKey() { return key; }
        /** Wie {@link ModuleConflicts#label(DepNode)}. */
        public String getLabel() { return label; }
        /** Die Version, die gilt. */
        public String getVersion() { return version; }
        /** Alle Stellen, die das Artefakt verlangen, auch die mit der geltenden Version; die nächste zuerst. */
        public List<Occurrence> getOccurrences() { return occurrences; }
        /** {@code null}, wenn der Baum die geltende Stelle nicht zeigt und die POMs sie nicht erklären. */
        public Origin getOrigin() { return origin; }
        public Kind getKind() { return kind; }
        /** Mindestens eine Stelle verlangt eine höhere Version als die geltende. */
        public boolean isBelowRequested() { return belowRequested; }

        /** Diese Stelle verlangt eine höhere Version als die geltende. */
        public boolean isHigher(Occurrence o) {
            return o.getRequested() != null && MavenVersion.compare(o.getRequested(), version) > 0;
        }

        /** Vorkommen je verlangter Version, die höchste zuerst; Schlüssel leer = Version unbekannt. */
        public Map<String, List<Occurrence>> byRequestedVersion() {
            Map<String, List<Occurrence>> out = new TreeMap<String, List<Occurrence>>(HIGHEST_FIRST);
            for (Occurrence o : occurrences) {
                String requested = o.getRequested() == null ? "" : o.getRequested();
                List<Occurrence> same = out.get(requested);
                if (same == null) {
                    same = new ArrayList<Occurrence>();
                    out.put(requested, same);
                }
                same.add(o);
            }
            return out;
        }

        private int rank() {
            if (kind == Kind.MANAGED) {
                return belowRequested ? 1 : 2;
            }
            return kind == Kind.RISKY ? 0 : 3;
        }
    }

    /** Absteigend; gleichwertige Schreibweisen ({@code 1.0}, {@code 1.0.0}) bleiben getrennt. */
    private static final Comparator<String> HIGHEST_FIRST = new Comparator<String>() {
        @Override
        public int compare(String a, String b) {
            int c = MavenVersion.compare(b, a);
            return c != 0 ? c : b.compareTo(a);
        }
    };

    /** Riskante zuerst, dann festgelegte unter der verlangten Version, übrige festgelegte und harmlose. */
    private static final Comparator<Conflict> BY_URGENCY = new Comparator<Conflict>() {
        @Override
        public int compare(Conflict a, Conflict b) {
            return a.rank() != b.rank() ? Integer.compare(a.rank(), b.rank()) : a.label.compareTo(b.label);
        }
    };

    private final PomFile module;
    private final List<Conflict> conflicts;
    private final List<String> missing;
    private final boolean truncated;

    private ModuleConflicts(PomFile module, List<Conflict> conflicts, Collection<String> missing, boolean truncated) {
        this.module = module;
        this.conflicts = Collections.unmodifiableList(conflicts);
        this.missing = Collections.unmodifiableList(new ArrayList<String>(missing));
        this.truncated = truncated;
    }

    /** Konflikte in einem fertigen Baum (Wurzel = Modul), z. B. aus {@code mvn dependency:tree -Dverbose}. */
    public static ModuleConflicts of(PomLocator locator, PomFile module, DepNode tree) {
        return of(locator, module, tree, Cancellation.NONE);
    }

    /** Wie oben; {@code cancellation} wird je Knoten und je Konflikt gefragt. */
    public static ModuleConflicts of(PomLocator locator, PomFile module, DepNode tree, Cancellation cancellation) {
        return new ModuleConflicts(module, find(locator, module, tree, cancellation), Collections.<String>emptyList(), false);
    }

    /** Konflikte im Baum, den {@link DependencyResolver} aus lokalen POMs nachbaut. */
    public static ModuleConflicts resolve(PomLocator locator, PomFile module) {
        DependencyResolver.Tree tree = DependencyResolver.resolve(locator, module);
        Set<String> missing = ownGaps(locator, locator.model(module));
        missing.addAll(tree.getMissing());
        return new ModuleConflicts(module, find(locator, module, tree.getRoot(), Cancellation.NONE), missing, tree.isTruncated());
    }

    public PomFile getModule() { return module; }
    /** Die dringendsten zuerst, sonst nach Koordinaten. */
    public List<Conflict> getConflicts() { return conflicts; }
    /** Was lokal fehlte; dahinter können weitere Konflikte liegen. Leer bei einem fertigen Baum. */
    public List<String> getMissing() { return missing; }
    /** Der Baum war zu groß und wurde abgeschnitten. */
    public boolean isTruncated() { return truncated; }
    /** Ohne Lücken: Nur dann heißt eine leere Liste, dass es keine Konflikte gibt. */
    public boolean isComplete() { return missing.isEmpty() && !truncated; }

    public int count(Kind kind) {
        int n = 0;
        for (Conflict c : conflicts) {
            n += c.kind == kind ? 1 : 0;
        }
        return n;
    }

    /**
     * Wo dieses Vorkommen verlangt wird: die {@code <dependency>} im Modul (oder dessen Parent) bzw. in der POM der
     * Dependency darüber. Ohne {@link Origin#getFile()}, wenn die POM lokal fehlt oder nicht zum Baum passt.
     */
    public static Origin requestedAt(PomLocator locator, PomFile module, DepNode node) {
        EffectiveModel model = locator.model(module);
        if (!direct(node)) {
            return OriginFinder.transitive(locator, key(node), node.getParent());
        }
        for (Declared d : model.getDependencies().values()) {
            if (key(d.dep).equals(key(node))) {
                return new Origin(Origin.Type.DIRECT, null, d.declaredIn.getFile(), d.dep.getVersionLine());
            }
        }
        return OriginFinder.unknownPlace(Origin.Type.DIRECT);
    }

    /** Fehlende Parents und BOMs des Moduls selbst; {@link DependencyResolver} meldet nur die der Dependencies. */
    private static Set<String> ownGaps(PomLocator locator, EffectiveModel model) {
        Set<String> gaps = new LinkedHashSet<String>();
        List<PomFile> chain = model.getChain();
        PomFile last = chain.get(chain.size() - 1);
        if (last.hasParent() && locator.parentOf(last) == null) {
            gaps.add(last.parentGav());
        }
        for (ImportStep s : model.getMissingImports()) {
            gaps.add(s.declaration.ga() + ":" + (s.version.value == null ? "?" : s.version.value));
        }
        return gaps;
    }

    // ------------------------------------------------------------------ Baum auswerten

    /** Alle Vorkommen eines Artefakts in Breitensuche. */
    private static final class Group {
        final List<DepNode> nodes = new ArrayList<DepNode>();
        /** Der Knoten im Classpath; {@code null}, wenn der Baum ihn nicht zeigt. */
        DepNode winner;

        /** Geltende Version; {@code null}, wenn sie unbekannt ist. */
        String version() {
            if (winner != null) {
                return winner.getVersion();
            }
            for (DepNode n : nodes) {
                if (n.getRelatedVersion() != null) {
                    return n.getRelatedVersion();
                }
            }
            return null;
        }
    }

    private static List<Conflict> find(PomLocator locator, PomFile module, DepNode root, Cancellation cancellation) {
        List<Conflict> out = new ArrayList<Conflict>();
        OriginFinder origins = new OriginFinder(locator, locator.model(module));
        for (Map.Entry<String, Group> e : groups(root, cancellation).entrySet()) {
            cancellation.check();
            Group g = e.getValue();
            String version = g.version();
            if (version == null) {
                continue; // steht als Lücke in getMissing()
            }
            boolean conflict = false;
            List<Occurrence> occurrences = new ArrayList<Occurrence>();
            for (DepNode n : g.nodes) {
                Occurrence o = new Occurrence(n, n.getVersion() != null && !n.getVersion().equals(version));
                conflict |= o.displaced || o.isReplaced();
                occurrences.add(o);
            }
            if (conflict) {
                out.add(new Conflict(e.getKey(), version, occurrences, origins.find(e.getKey(), g.winner, version)));
            }
        }
        Collections.sort(out, BY_URGENCY);
        return out;
    }

    /** Vorkommen je Artefakt, ohne ausgeschlossene, Zyklen und Wege zurück zum Modul. */
    private static Map<String, Group> groups(DepNode root, Cancellation cancellation) {
        Map<String, Group> groups = new LinkedHashMap<String, Group>();
        Deque<DepNode> queue = new ArrayDeque<DepNode>(root.getChildren());
        while (!queue.isEmpty()) {
            cancellation.check();
            DepNode n = queue.poll();
            if (n.getState() == DepNode.State.EXCLUDED || n.ga().equals(root.ga()) || isCycle(n)) {
                continue;
            }
            String key = key(n);
            Group g = groups.get(key);
            if (g == null) {
                g = new Group();
                groups.put(key, g);
            }
            g.nodes.add(n);
            if (g.winner == null && n.getState() == DepNode.State.INCLUDED) {
                g.winner = n;
            }
            queue.addAll(n.getChildren());
        }
        return groups;
    }

    /**
     * Dasselbe Artefakt steht schon weiter oben im Pfad. {@link DepNode.State#CYCLE} reicht dafür nicht:
     * {@code dependency:tree} schreibt dann „omitted for conflict“ oder „omitted for duplicate“, und
     * {@link DependencyResolver} vergibt den Zustand auch bei anderem Classifier.
     */
    private static boolean isCycle(DepNode n) {
        if (n.getState() == DepNode.State.INCLUDED) {
            return false;
        }
        for (DepNode p = n.getParent(); p != null; p = p.getParent()) {
            if (p.getArtifactId().equals(n.getArtifactId()) && key(p).equals(key(n))) {
                return true;
            }
        }
        return false;
    }

    private static String requested(DepNode n) {
        return n.getPremanagedVersion() != null ? n.getPremanagedVersion() : n.getVersion();
    }

    private static boolean replaced(DepNode n) {
        return n.getPremanagedVersion() != null && !n.getPremanagedVersion().equals(n.getVersion());
    }

    private static boolean direct(DepNode n) {
        return n.getParent() == null || n.getParent().getParent() == null;
    }

    // ------------------------------------------------------------------ Schlüssel

    /** Schlüssel, über den Maven Konflikte erkennt: {@code groupId:artifactId:endung:classifier}. */
    private static String key(String ga, String type, String classifier) {
        String[] archive = archive(type, classifier);
        return ga + ":" + archive[0] + ":" + archive[1];
    }

    /** Schlüssel des Artefakts ohne Version, z. B. um dasselbe Artefakt in einem anderen Baum wiederzufinden. */
    public static String key(DepNode n) {
        return key(n.ga(), n.getType(), n.getClassifier());
    }

    private static String key(PomFile.Dep d) {
        return key(d.ga(), d.getType(), d.getClassifier());
    }

    /** {@code groupId:artifactId}, bei anderer Endung als {@code jar} oder mit Classifier samt beidem. */
    public static String label(DepNode n) {
        String[] archive = archive(n.getType(), n.getClassifier());
        if (!archive[1].isEmpty()) {
            return n.ga() + ":" + archive[0] + ":" + archive[1];
        }
        return n.ga() + ("jar".equals(archive[0]) ? "" : ":" + archive[0]);
    }

    /**
     * Endung und Classifier (leer = keiner) eines Typs wie in Mavens {@code ArtifactTypeRegistry}. Der Baum von Maven
     * nennt {@code test-jar:tests}, die POM {@code test-jar} oder {@code jar} mit Classifier {@code tests}.
     */
    private static String[] archive(String type, String classifier) {
        String t = type == null || type.isEmpty() ? "jar" : type;
        String c = classifier == null ? "" : classifier;
        if ("test-jar".equals(t)) {
            return new String[] {"jar", c.isEmpty() ? "tests" : c};
        }
        if ("ejb-client".equals(t)) {
            return new String[] {"jar", c.isEmpty() ? "client" : c};
        }
        if ("java-source".equals(t)) {
            return new String[] {"jar", c.isEmpty() ? "sources" : c};
        }
        if ("javadoc".equals(t)) {
            return new String[] {"jar", c.isEmpty() ? "javadoc" : c};
        }
        return new String[] {"ejb".equals(t) || "maven-plugin".equals(t) ? "jar" : t, c};
    }

    // ------------------------------------------------------------------ Herkunft

    /** Sucht die Angabe hinter der geltenden Version; Einträge, die nicht zum Baum passen, zählen nicht. */
    private static final class OriginFinder {
        private final PomLocator locator;
        private final EffectiveModel model;
        private final Map<String, Declared> declared = new HashMap<String, Declared>();
        private final Map<String, Managed> managed = new HashMap<String, Managed>();

        OriginFinder(PomLocator locator, EffectiveModel model) {
            this.locator = locator;
            this.model = model;
            for (Declared d : model.getDependencies().values()) {
                declared.put(key(d.dep), d);
            }
            for (Managed m : model.getManaged().values()) {
                String key = key(m.dep);
                if (m.dep.getVersion() != null && !managed.containsKey(key)) {
                    managed.put(key, m);
                }
            }
        }

        /** @param winner der geltende Knoten oder {@code null}, wenn der Baum ihn nicht zeigt */
        Origin find(String key, DepNode winner, String version) {
            Declared own = winner != null && direct(winner) ? declared.get(key) : null;
            if (own != null && own.dep.getVersion() != null) {
                return fits(model.interpolate(own.dep.getVersion()), version)
                        ? new Origin(Origin.Type.DIRECT, null, own.declaredIn.getFile(), own.dep.getVersionLine())
                        : unknownPlace(Origin.Type.DIRECT);
            }
            Managed entry = managed.get(key);
            if (entry != null && fits(entry.version(), version)) {
                return managed(entry);
            }
            if (winner == null) {
                return null;
            }
            if (direct(winner)) {
                return unknownPlace(Origin.Type.DIRECT); // z. B. aus einem Profil, das nur im Lauf von Maven aktiv war
            }
            return replaced(winner) ? unknownPlace(Origin.Type.MANAGED) : transitive(locator, key, winner.getParent());
        }

        private static Origin unknownPlace(Origin.Type type) {
            return new Origin(type, null, null, -1);
        }

        /** Ein offener Ausdruck oder ein Versionsbereich kann jede Version ergeben. */
        private static boolean fits(Interpolated declaredVersion, String version) {
            String fixed = declaredVersion.fixedVersion();
            return fixed == null || fixed.equals(version);
        }

        private static Origin managed(Managed m) {
            if (m.via.isEmpty()) {
                return new Origin(Origin.Type.MANAGED, null, m.declaredIn.getFile(), m.dep.getVersionLine());
            }
            ImportStep bom = m.via.get(m.via.size() - 1);
            return new Origin(Origin.Type.BOM, bom.declaration.ga() + ":" + bom.version.value, m.declaredIn.getFile(),
                    m.dep.getVersionLine());
        }

        /** Die Angabe in der POM von {@code via}, bei fehlender Version dort in deren Management. */
        private static Origin transitive(PomLocator locator, String key, DepNode via) {
            PomFile pom = locator.byCoordinates(via.getGroupId(), via.getArtifactId(), via.getVersion());
            if (pom != null) {
                EffectiveModel owner = locator.model(pom);
                for (Declared d : owner.getDependencies().values()) {
                    if (!key(d.dep).equals(key)) {
                        continue;
                    }
                    Managed inner = d.dep.getVersion() == null ? owner.managed(d.dep) : null;
                    PomFile file = inner == null ? d.declaredIn : inner.declaredIn;
                    int line = inner == null ? d.dep.getVersionLine() : inner.dep.getVersionLine();
                    return new Origin(Origin.Type.TRANSITIVE, via.gav(), file.getFile(), line);
                }
            }
            return new Origin(Origin.Type.TRANSITIVE, via.gav(), null, -1);
        }
    }
}
