package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.base.MavenVersion;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * Welche verlangten Versionen in einem Baum hinter einer niedrigeren zurückstehen. Der Vergleich zweier Bäume unterscheidet
 * damit einen neuen Konflikt von einem, den es schon gab und bei dem nur eine andere Version gilt.
 */
final class DisplacedVersions {

    private final Map<String, String> effective = new HashMap<String, String>();

    private DisplacedVersions() {
    }

    static DisplacedVersions of(DepNode root) {
        DisplacedVersions out = new DisplacedVersions();
        Deque<DepNode> queue = new ArrayDeque<DepNode>(root.getChildren());
        while (!queue.isEmpty()) {
            DepNode n = queue.poll();
            out.add(n, n.getVersion());
            out.add(n, n.getPremanagedVersion());
            queue.addAll(n.getChildren());
        }
        return out;
    }

    private void add(DepNode n, String requested) {
        String applies = effective(n);
        if (requested != null && applies != null && MavenVersion.compare(requested, applies) > 0) {
            effective.put(key(n, requested), applies);
        }
    }

    /**
     * Version, die in diesem Baum galt, obwohl derselbe Verlangende dieselbe höhere Version verlangte; {@code null},
     * wenn es diesen Konflikt hier nicht gab.
     *
     * @param n Stelle in einem anderen Baum, an der die höhere Version verlangt wird
     */
    String effectiveFor(DepNode n) {
        String byVersion = n.getVersion() == null ? null : effective.get(key(n, n.getVersion()));
        return byVersion != null || n.getPremanagedVersion() == null ? byVersion : effective.get(key(n, n.getPremanagedVersion()));
    }

    /** Version, die für das Artefakt an dieser Stelle gilt; {@code null}, wenn der Baum sie nicht nennt. */
    static String effective(DepNode n) {
        return n.getState() == DepNode.State.CONFLICT ? n.getRelatedVersion() : n.getVersion();
    }

    /** Der Verlangende zählt ohne Version: Wird er selbst gehoben und verlangt dasselbe, ist es derselbe Konflikt. */
    private static String key(DepNode n, String requested) {
        return ModuleConflicts.key(n) + "|" + requested + "|" + (n.getParent() == null ? "" : n.getParent().ga());
    }
}
