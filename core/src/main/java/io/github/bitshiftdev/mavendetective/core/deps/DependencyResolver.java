package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.Texts;
import io.github.bitshiftdev.mavendetective.core.pom.EffectiveModel;
import io.github.bitshiftdev.mavendetective.core.pom.EffectiveModel.Declared;
import io.github.bitshiftdev.mavendetective.core.pom.EffectiveModel.Managed;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Baut den kompletten Dependency-Baum eines Moduls aus POMs nach – so, wie {@code mvn dependency:tree
 * -Dverbose} ihn zeigt, aber ohne Maven und ohne Netz. Grundlage für den Upgrade-Simulator (Modul A6):
 * Er rechnet denselben Baum einmal mit den POMs auf der Platte und einmal mit der geänderten Fassung,
 * damit Unterschiede nur von der Änderung kommen und nicht von Abweichungen zwischen zwei Verfahren.
 *
 * <p>Nachgebaut wird Mavens Collector: Breitensuche, nearest wins (bei gleicher Tiefe gewinnt, was
 * zuerst deklariert ist), {@code dependencyManagement} des Moduls gilt für Version, Scope und
 * Exclusions transitiver Dependencies, transitive {@code test}/{@code provided}- und
 * {@code optional}-Dependencies fallen weg ({@code system} bleibt wie im {@code ScopeDependencySelector}), Exclusions gelten für den ganzen Teilbaum, Scopes werden
 * wie im {@code JavaScopeDeriver} abgeleitet und bei Konflikten wie im {@code JavaScopeSelector}
 * gewählt. Fehlt eine POM lokal, endet der Ast dort und die Koordinaten stehen in
 * {@link Tree#getMissing()}.
 */
public final class DependencyResolver {

    static final int MAX_NODES = 20000;

    /** Ergebnis: Baum (Wurzel = Modul) und was lokal fehlte. */
    public static final class Tree {
        private final DepNode root;
        private final List<String> missing;
        private final boolean truncated;

        Tree(DepNode root, List<String> missing, boolean truncated) {
            this.root = root;
            this.missing = missing;
            this.truncated = truncated;
        }

        public DepNode getRoot() { return root; }
        /** Koordinaten ({@code g:a:v}) bzw. Beschreibungen dessen, was fehlte; leer = vollständig. */
        public List<String> getMissing() { return Collections.unmodifiableList(missing); }
        /** Mehr als {@value #MAX_NODES} Knoten – der Rest wurde nicht mehr verfolgt. */
        public boolean isTruncated() { return truncated; }
    }

    /** Knoten während des Aufbaus; Scope und Gewinner werden erst am Ende endgültig. */
    static final class N {
        final String groupId;
        final String artifactId;
        final String type;
        final String classifier;
        final String version;
        /** Scope nach Management, vor der Ableitung über den Parent. */
        final String declaredScope;
        final String premanagedVersion;
        final String premanagedScope;
        final N parent;
        final int depth;
        final List<PomFile.Exclusion> exclusions;
        /** Die Deklaration im Modul; nur bei direkten Dependencies, sonst {@code null}. */
        Declared declared;
        final List<N> children = new ArrayList<N>();
        /** Alle Vorkommen desselben Artifacts (nur beim Gewinner gefüllt, inklusive ihm selbst). */
        final List<N> occurrences = new ArrayList<N>();
        /**
         * Scope kommt aus dem Management des Moduls: Maven leitet ihn nicht über den Parent ab
         * ({@code MANAGED_SCOPE} im {@code ConflictResolver}), sondern übernimmt ihn wörtlich.
         */
        boolean scopeManaged;
        String scope;
        N winner;

        N(String groupId, String artifactId, String type, String classifier, String version, String declaredScope,
          String premanagedVersion, String premanagedScope, N parent, List<PomFile.Exclusion> exclusions) {
            this.groupId = groupId;
            this.artifactId = artifactId;
            this.type = type == null || type.isEmpty() ? "jar" : type;
            this.classifier = classifier == null || classifier.isEmpty() ? null : classifier;
            this.version = version;
            this.declaredScope = declaredScope;
            this.premanagedVersion = premanagedVersion;
            this.premanagedScope = premanagedScope;
            this.parent = parent;
            this.depth = parent == null ? 0 : parent.depth + 1;
            this.exclusions = exclusions;
        }

        String key() {
            return groupId + ":" + artifactId + ":" + type + ":" + (classifier == null ? "" : classifier);
        }

        boolean isWinner() {
            return winner == this;
        }
    }

    private DependencyResolver() {
    }

    /** Parents und BOMs, die dem Modul zu {@code model} selbst fehlen, wie sie in {@link Tree#getMissing()} stehen. */
    static List<String> gaps(EffectiveModel model) {
        List<String> out = new ArrayList<String>(model.getMissingParents());
        for (EffectiveModel.ImportStep s : model.getMissingImports()) {
            out.add(gap(s));
        }
        return out;
    }

    private static String gap(EffectiveModel.ImportStep missing) {
        return missing.declaration.ga() + ":" + (missing.version.value == null ? "?" : missing.version.value);
    }

    /** Baum des Moduls {@code module}, nur aus POMs im Projekt und im lokalen Repository. */
    public static Tree resolve(PomLocator locator, PomFile module) {
        return resolve(locator, module, Cancellation.NONE);
    }

    public static Tree resolve(PomLocator locator, PomFile module, Cancellation cancellation) {
        Cancellation cancel = cancellation == null ? Cancellation.NONE : cancellation;
        Expansion expansion = new Expansion(locator, module);
        N root = expansion.root();
        Map<String, N> winners = new LinkedHashMap<String, N>(); // Reihenfolge = Breitensuche
        List<N> queue = new ArrayList<N>();
        int count = 0;

        for (N n : expansion.directs(root)) {
            offer(root, n, winners, queue);
            count++;
        }
        for (int i = 0; i < queue.size(); i++) {
            N n = queue.get(i);
            if (n.version == null) {
                continue;
            }
            if (count >= MAX_NODES) {
                return finish(root, winners, expansion.missing, true);
            }
            cancel.check();
            for (N child : expansion.children(n)) {
                offer(n, child, winners, queue);
                count++;
            }
        }
        return finish(root, winners, expansion.missing, false);
    }

    /**
     * Was ein Knoten mitbringt, noch ohne die Wahl zwischen mehreren Versionen: Management des Moduls, Scopes,
     * {@code optional} und Exclusions sind berücksichtigt. Darauf bauen der Baum und {@link DependencyWays} auf.
     */
    static final class Expansion {
        private final PomLocator locator;
        private final PomFile module;
        private final EffectiveModel consumer;
        /** Was beim Aufklappen lokal fehlte, wie in {@link Tree#getMissing()}. */
        final Set<String> missing = new LinkedHashSet<String>();

        Expansion(PomLocator locator, PomFile module) {
            this.locator = locator;
            this.module = module;
            this.consumer = locator.model(module);
            addGaps(consumer, null);   // fehlt ein Parent oder BOM des Moduls, sind alle Versionen von dort offen
        }

        /** @param of Dependency, zu der {@code model} gehört; {@code null}: das Modul selbst */
        private void addGaps(EffectiveModel model, N of) {
            missing.addAll(model.getMissingParents());
            for (EffectiveModel.ImportStep s : model.getMissingImports()) {
                missing.add(gap(s) + (of == null ? "" : " (" + Texts.t("resolver.bom.for", of.groupId + ":" + of.artifactId) + ")"));
            }
        }

        N root() {
            return new N(module.getGroupId(), module.getArtifactId(), module.getPackaging(), null, module.getVersion(), null, null, null,
                    null, Collections.<PomFile.Exclusion>emptyList());
        }

        /** Die direkten Dependencies des Moduls in der Reihenfolge der Deklaration. */
        List<N> directs(N root) {
            List<N> out = new ArrayList<N>();
            for (Declared d : consumer.getDependencies().values()) {
                PomFile.Dep dep = d.dep;
                if (dep.isImport()) {
                    continue;
                }
                Managed managed = consumer.managed(dep);
                String scope = dep.getScope() != null && !dep.getScope().isEmpty() ? dep.getScope()
                        : managed != null && managed.dep.getScope() != null ? managed.dep.getScope() : "compile";
                if ("import".equals(scope)) {
                    continue;
                }
                String version = consumer.versionOf(dep);
                List<PomFile.Exclusion> exclusions = new ArrayList<PomFile.Exclusion>(dep.getExclusionEntries());
                if (managed != null) {
                    exclusions.addAll(managed.dep.getExclusionEntries()); // Maven mischt Exclusions aus dem Management ein
                }
                N n = new N(dep.getGroupId(), dep.getArtifactId(), dep.getType(), dep.getClassifier(), version, scope, null, null, root,
                        exclusions);
                if (version == null) {
                    missing.add(Texts.t("resolver.version.undetermined", dep.ga(), module.getArtifactId()));
                }
                n.declared = d;
                out.add(n);
            }
            return out;
        }

        /** Die Dependencies von {@code n}; leer, wenn seine POM lokal fehlt. */
        List<N> children(N n) {
            List<N> out = new ArrayList<N>();
            PomFile pom = locator.byCoordinates(n.groupId, n.artifactId, n.version);
            if (pom == null) {
                missing.add(n.groupId + ":" + n.artifactId + ":" + n.version);
                return out;
            }
            EffectiveModel owner = locator.model(pom);
            addGaps(owner, n);
            for (Declared d : owner.getDependencies().values()) {
                PomFile.Dep dep = d.dep;
                if (dep.isOptional() || dep.isImport() || excluded(n.exclusions, dep)) {
                    continue;
                }
                Managed own = owner.managed(dep);
                String ownScope = dep.getScope() != null && !dep.getScope().isEmpty() ? dep.getScope()
                        : own != null && own.dep.getScope() != null ? own.dep.getScope() : "compile";
                if ("test".equals(ownScope) || "provided".equals(ownScope)) {
                    continue;   // nicht transitiv
                }
                String ownVersion = owner.versionOf(dep);
                Managed cm = consumer.managed(dep);
                String version = ownVersion;
                String scope = ownScope;
                String premanagedVersion = null;
                String premanagedScope = null;
                boolean scopeManaged = false;
                List<PomFile.Exclusion> exclusions = new ArrayList<PomFile.Exclusion>(n.exclusions);
                exclusions.addAll(dep.getExclusionEntries());
                if (dep.getExclusionEntries().isEmpty() && own != null) {
                    // das Model-Building der Dependency-POM übernimmt Exclusions aus ihrem Management,
                    // wenn die Deklaration selbst keine hat
                    exclusions.addAll(own.dep.getExclusionEntries());
                }
                if (cm != null) {
                    String managedVersion = cm.version().fixedVersion();
                    if (managedVersion != null && !managedVersion.equals(ownVersion)) {
                        premanagedVersion = ownVersion;
                        version = managedVersion;
                    }
                    String ms = cm.dep.getScope();
                    if (ms != null && !ms.isEmpty() && !"import".equals(ms)) {
                        scopeManaged = true;
                        if (!ms.equals(ownScope)) {
                            premanagedScope = ownScope;
                            scope = ms;
                        }
                    }
                    exclusions.addAll(cm.dep.getExclusionEntries());
                }
                N child = new N(dep.getGroupId(), dep.getArtifactId(), dep.getType(), dep.getClassifier(), version, scope,
                        premanagedVersion, premanagedScope, n, exclusions);
                child.scopeManaged = scopeManaged;
                if (version == null) {
                    missing.add(dep.ga() + " (" + Texts.t("excl.missing.undetermined", n.groupId + ":" + n.artifactId + ":" + n.version) + ")");
                }
                out.add(child);
            }
            return out;
        }
    }

    /** Hängt den Knoten an; der erste mit diesem Schlüssel gewinnt und wird weiter verfolgt. */
    private static void offer(N parent, N child, Map<String, N> winners, List<N> queue) {
        parent.children.add(child);
        N w = winners.get(child.key());
        if (w == null) {
            // Rückweg zum Modul selbst: Maven lässt ihn als Zyklus weg, das Modul gewinnt immer
            N root = parent;
            while (root.parent != null) {
                root = root.parent;
            }
            if (root.groupId.equals(child.groupId) && root.artifactId.equals(child.artifactId)) {
                child.winner = root;
                return;
            }
        }
        if (w == null) {
            child.winner = child;
            child.occurrences.add(child);
            winners.put(child.key(), child);
            if (!isAncestor(child, parent)) {
                queue.add(child);
            }
        } else {
            child.winner = w;
            w.occurrences.add(child);
        }
    }

    private static boolean isAncestor(N n, N from) {
        for (N p = from; p != null; p = p.parent) {
            if (p.groupId.equals(n.groupId) && p.artifactId.equals(n.artifactId)) {
                return true;
            }
        }
        return false;
    }

    private static Tree finish(N root, Map<String, N> winners, Set<String> missing, boolean truncated) {
        // Scopes von oben nach unten ableiten (winners ist nach Tiefe sortiert); der Gewinner nimmt den
        // weitesten seiner Vorkommen. Ein paar Runden, weil ein Vorkommen tiefer hängen kann als sein Gewinner.
        for (int round = 0; round < 10; round++) {
            boolean changed = false;
            for (N w : winners.values()) {
                String s;
                if (w.depth == 1 || "system".equals(w.declaredScope)) {
                    s = w.declaredScope; // JavaScopeSelector: ein system-Gewinner behält system
                } else {
                    Set<String> scopes = new LinkedHashSet<String>();
                    for (N o : w.occurrences) {
                        String ps = o.parent.depth == 0 ? null : o.parent.winner.scope;
                        if (o.scopeManaged) {
                            scopes.add(o.declaredScope);
                        } else if (o.parent.depth == 0 || ps != null) {
                            scopes.add(derive(ps, o.declaredScope));
                        }
                    }
                    s = choose(scopes);
                }
                if (s != null && !s.equals(w.scope)) {
                    w.scope = s;
                    changed = true;
                }
            }
            if (!changed) {
                break;
            }
        }
        DepNode out = new DepNode(root.groupId, root.artifactId, root.type, null, root.version, null);
        for (N c : root.children) {
            convert(out, c, 0);
        }
        return new Tree(out, new ArrayList<String>(missing), truncated);
    }

    private static void convert(DepNode parent, N n, int depth) {
        String scope = n.isWinner() ? n.scope : n.scopeManaged ? n.declaredScope
                : derive(n.parent.depth == 0 ? null : n.parent.winner.scope, n.declaredScope);
        DepNode d = parent.add(new DepNode(n.groupId, n.artifactId, n.type, n.classifier, n.version, scope));
        d.setPremanagedVersion(n.premanagedVersion).setPremanagedScope(n.premanagedScope);
        if (!n.isWinner()) {
            boolean same = n.version == null ? n.winner.version == null : n.version.equals(n.winner.version);
            if (isAncestor(n, n.parent)) {
                d.setState(DepNode.State.CYCLE);
            } else if (same) {
                d.setState(DepNode.State.DUPLICATE);
            } else {
                d.setState(DepNode.State.CONFLICT).setRelatedVersion(n.winner.version);
            }
            return;
        }
        if (depth < 60) {
            for (N c : n.children) {
                convert(d, c, depth + 1);
            }
        }
    }

    /** Scope eines Kindes unter einem Parent mit {@code parentScope} ({@code null} = direkt). */
    static String derive(String parentScope, String scope) {
        String s = scope == null || scope.isEmpty() ? "compile" : scope;
        if ("system".equals(s) || "test".equals(s) || parentScope == null || "compile".equals(parentScope)) {
            return s;
        }
        if ("test".equals(parentScope) || "runtime".equals(parentScope)) {
            return parentScope;
        }
        if ("system".equals(parentScope) || "provided".equals(parentScope)) {
            return "provided";
        }
        return "runtime";
    }

    /** Der weiteste Scope bei einem Konflikt. */
    private static String choose(Set<String> scopes) {
        if (scopes.isEmpty()) {
            return null;
        }
        if (scopes.size() > 1) {
            scopes.remove("system");
        }
        if (scopes.size() == 1) {
            return scopes.iterator().next();
        }
        for (String s : new String[] {"compile", "runtime", "provided", "test"}) {
            if (scopes.contains(s)) {
                return s;
            }
        }
        return scopes.iterator().next();
    }

    private static boolean excluded(List<PomFile.Exclusion> exclusions, PomFile.Dep d) {
        for (PomFile.Exclusion e : exclusions) {
            if (e.matches(d.getGroupId(), d.getArtifactId())) {
                return true;
            }
        }
        return false;
    }
}
