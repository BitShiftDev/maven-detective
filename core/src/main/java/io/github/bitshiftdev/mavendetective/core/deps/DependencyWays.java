package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.DependencyResolver.Expansion;
import io.github.bitshiftdev.mavendetective.core.deps.DependencyResolver.N;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Alle direkten Dependencies eines Moduls, über die ein Artifact hereinkommen kann.
 *
 * <p>Der Baum allein reicht dafür nicht: Ein doppelter Eintrag hat dort keine Kinder, und was unter einer verdrängten
 * Version hängt, fehlt ganz. Fällt der Gewinner später weg, kommt das Artifact über genau diese Stellen zurück. Deshalb
 * verfolgt die Suche jede verlangte Version, nicht nur die Gewinner. Exclusions, Management und Scopes gelten dabei wie
 * im Baum.
 *
 * <p>Zyklen bricht sie erst ab, wenn sich nichts Neues mehr ergibt, Maven schon beim ersten Wiederkehren eines
 * Artifacts. In einem Zyklus mit zwei Versionen kann sie deshalb einen Weg zu viel nennen, aber keinen zu wenig.
 */
final class DependencyWays {

    /** Obergrenze je direkter Dependency; darüber gilt die Suche als unvollständig. */
    private static final int MAX_STATES = 20000;

    /** Eine direkte Dependency, die das Artifact mitbringt. */
    static final class Way {
        /** Die direkte Dependency samt Deklaration. */
        final N direct;
        /** Kürzester Weg von der direkten Dependency bis zum Artifact, beide eingeschlossen. */
        final List<N> path;
        /** Knoten auf dem Weg, dessen Version heute nicht gewinnt; {@code null}, wenn der Weg heute schon gilt. */
        final N overruled;

        Way(N target, N overruled) {
            List<N> up = new ArrayList<N>();
            for (N n = target; n.parent != null; n = n.parent) {
                up.add(n);
            }
            Collections.reverse(up);
            this.direct = up.get(0);
            this.path = up;
            this.overruled = overruled;
        }
    }

    /** Was die Suche gefunden hat. */
    static final class Found {
        final List<Way> ways = new ArrayList<Way>();
        /** Direkte Deklarationen des Artifacts selbst. */
        final List<N> declared = new ArrayList<N>();
        /** Varianten ({@code type} bzw. {@code type:classifier}), die hereinkommen können. */
        final Set<String> variants = new TreeSet<String>();
        /** Was lokal fehlte; darunter kann es weitere Wege geben. */
        final List<String> missing = new ArrayList<String>();
        boolean truncated;
    }

    private final Expansion expansion;
    /** Version je Artifact, die heute gewinnt. */
    private final Map<String, String> winners;
    private final String groupId;
    private final String artifactId;
    private final Found found = new Found();

    private DependencyWays(Expansion expansion, Map<String, String> winners, String groupId, String artifactId) {
        this.expansion = expansion;
        this.winners = winners;
        this.groupId = groupId;
        this.artifactId = artifactId;
    }

    /** Sucht im Modul alle Wege zu {@code groupId:artifactId}, in der Reihenfolge der Deklaration. */
    static Found find(PomLocator locator, PomFile module, String ga, Cancellation cancel) {
        Map<String, String> winners = new HashMap<String, String>();
        for (DepNode n : UpgradeSimulator.included(DependencyResolver.resolve(locator, module, cancel).getRoot()).values()) {
            winners.put(key(n.getGroupId(), n.getArtifactId(), n.getType(), n.getClassifier()), n.getVersion());
        }
        int colon = ga.indexOf(':');
        Expansion expansion = new Expansion(locator, module);
        DependencyWays search = new DependencyWays(expansion, winners, ga.substring(0, colon), ga.substring(colon + 1));
        N root = expansion.root();
        for (N direct : expansion.directs(root)) {
            if (search.isTarget(direct)) {
                search.found.declared.add(direct);
            } else {
                search.follow(direct, cancel);
            }
        }
        search.found.missing.addAll(expansion.missing);
        return search.found;
    }

    private void follow(N direct, Cancellation cancel) {
        Way active = null;
        Way latent = null;
        // je Artifact samt Version die Exclusions, mit denen es schon verfolgt wurde
        Map<String, List<Set<String>>> seen = new HashMap<String, List<Set<String>>>();
        List<N> queue = new ArrayList<N>();
        List<N> overruledAt = new ArrayList<N>();   // parallel zu queue
        queue.add(direct);
        overruledAt.add(null);
        for (int i = 0; i < queue.size(); i++) {
            if (i >= MAX_STATES) {
                found.truncated = true;
                break;
            }
            cancel.check();
            N n = queue.get(i);
            if (n.version == null) {
                continue;
            }
            for (N child : expansion.children(n)) {
                N overruled = overruledAt.get(i);
                if (isTarget(child)) {
                    found.variants.add(child.classifier == null ? child.type : child.type + ":" + child.classifier);
                    if (overruled == null && active == null) {
                        active = new Way(child, null);
                    } else if (overruled != null && latent == null) {
                        latent = new Way(child, overruled);
                    }
                    continue;   // mit dem Artifact fällt auch alles weg, was darunter hängt
                }
                if (isModule(child, direct)) {
                    continue;
                }
                if (overruled == null && !wins(child)) {
                    overruled = child;
                }
                if (isNew(seen, child, overruled == null)) {
                    queue.add(child);
                    overruledAt.add(overruled);
                }
            }
        }
        Way way = active != null ? active : latent;
        if (way != null) {
            found.ways.add(way);
        }
    }

    private boolean isTarget(N n) {
        return groupId.equals(n.groupId) && artifactId.equals(n.artifactId);
    }

    /** Führt zurück zum Modul selbst; Maven lässt das als Zyklus weg. */
    private static boolean isModule(N n, N direct) {
        N root = direct.parent;
        return root.groupId.equals(n.groupId) && root.artifactId.equals(n.artifactId);
    }

    /** Ein Artifact, das heute fehlt (seine Stelle hängt unter einer verdrängten Version), gewinnt auch nicht. */
    private boolean wins(N n) {
        return n.version != null && n.version.equals(winners.get(n.key()));
    }

    /** Merkt sich den Zustand; {@code false}, wenn ein früherer mit denselben oder weniger Exclusions ihn abdeckt. */
    private static boolean isNew(Map<String, List<Set<String>>> seen, N n, boolean active) {
        String state = n.key() + ":" + n.version + (active ? "|a" : "|l");
        List<Set<String>> before = seen.get(state);
        if (before == null) {
            before = new ArrayList<Set<String>>();
            seen.put(state, before);
        }
        Set<String> exclusions = new HashSet<String>();
        for (PomFile.Exclusion e : n.exclusions) {
            exclusions.add(e.ga());
        }
        for (Set<String> b : before) {
            if (exclusions.containsAll(b)) {
                return false;
            }
        }
        before.add(exclusions);
        return true;
    }

    private static String key(String groupId, String artifactId, String type, String classifier) {
        return groupId + ":" + artifactId + ":" + type + ":" + (classifier == null ? "" : classifier);
    }
}
