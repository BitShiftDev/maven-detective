package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.base.MavenVersion;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Welche verlangten Versionen in einem Baum hinter einer niedrigeren zurückstehen. Der Vergleich zweier Bäume unterscheidet
 * damit einen neuen Konflikt von einem, den es schon gab. Ein Konflikt ist derselbe, wenn derselbe Verlangende dasselbe
 * Artifact verlangt; die Versionen aller drei dürfen sich ändern. Verlangt er es mehrfach, zählt die höchste Version.
 */
final class DisplacedVersions {

    /** Was eine Änderung an den POMs aus einem Konflikt macht. */
    enum Change {
        /** Vorher war die verlangte Version nicht verdrängt. */
        NEW,
        /** Die geltende Version sinkt, oder die verlangte steigt. */
        WORSE,
        /** Eine der beiden Versionen hat sich geändert, ohne dass es schlimmer wird. */
        REMAINS,
        /** Beide Versionen sind gleich geblieben. */
        NONE
    }

    /** Eine verlangte Version und die niedrigere, die stattdessen gilt. */
    static final class Displaced {
        final String requested;
        final String effective;

        private Displaced(String requested, String effective) {
            this.requested = requested;
            this.effective = effective;
        }
    }

    private final Map<String, Displaced> byRequester = new HashMap<String, Displaced>();

    private DisplacedVersions() {
    }

    static DisplacedVersions of(DepNode root) {
        List<DepNode> displaced = new ArrayList<DepNode>();
        Deque<DepNode> queue = new ArrayDeque<DepNode>(root.getChildren());
        while (!queue.isEmpty()) {
            DepNode n = queue.poll();
            if (isDisplaced(n)) {
                displaced.add(n);
            }
            queue.addAll(n.getChildren());
        }
        DisplacedVersions out = new DisplacedVersions();
        for (DepNode n : highest(displaced)) {
            out.byRequester.put(key(n), new Displaced(requested(n), effective(n)));
        }
        return out;
    }

    private static boolean isDisplaced(DepNode n) {
        String requested = requested(n);
        String applies = effective(n);
        return requested != null && applies != null && MavenVersion.compare(requested, applies) > 0;
    }

    /** Je Konflikt die Stelle mit der höchsten verlangten Version, in der Reihenfolge von {@code displaced}. */
    static Collection<DepNode> highest(List<DepNode> displaced) {
        Map<String, DepNode> out = new LinkedHashMap<String, DepNode>();
        for (DepNode n : displaced) {
            DepNode other = out.get(key(n));
            if (other == null || MavenVersion.compare(requested(n), requested(other)) > 0) {
                out.put(key(n), n);
            }
        }
        return out.values();
    }

    /**
     * Derselbe Konflikt in diesem Baum; {@code null}, wenn es ihn hier nicht gab.
     *
     * @param n Stelle in einem anderen Baum, an der die höhere Version verlangt wird
     */
    Displaced get(DepNode n) {
        return byRequester.get(key(n));
    }

    /**
     * Was aus dem Konflikt dieses Baums geworden ist.
     *
     * @param after Stelle im Baum nach der Änderung, aus {@link #highest}
     */
    Change change(DepNode after) {
        Displaced before = get(after);
        if (before == null) {
            return Change.NEW;
        }
        int requested = MavenVersion.compare(requested(after), before.requested);
        int applies = MavenVersion.compare(effective(after), before.effective);
        if (applies < 0 || requested > 0) {
            return Change.WORSE;
        }
        return applies > 0 || requested < 0 ? Change.REMAINS : Change.NONE;
    }

    /** Version, die für das Artefakt an dieser Stelle gilt; {@code null}, wenn der Baum sie nicht nennt. */
    static String effective(DepNode n) {
        return n.getState() == DepNode.State.CONFLICT ? n.getRelatedVersion() : n.getVersion();
    }

    /**
     * Version, die an dieser Stelle verlangt wird, auch wenn das {@code dependencyManagement} sie senkt; {@code null},
     * wenn der Baum keine nennt.
     */
    static String requested(DepNode n) {
        String own = n.getPremanagedVersion();
        String managed = n.getVersion();
        return own == null || managed != null && MavenVersion.compare(managed, own) > 0 ? managed : own;
    }

    private static String key(DepNode n) {
        return ModuleConflicts.key(n) + "|" + (n.getParent() == null ? "" : n.getParent().ga());
    }
}
