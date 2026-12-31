package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Suche im Dependency-Baum ohne Swing: Sichtbar bleiben die Treffer, ihre Eltern und alles, was ein Treffer mitbringt.
 * Aufgeklappt werden nur die Wege zu den ersten {@link #MAX_OPENED} Treffern.
 */
final class DependencyTreeSearch {

    /** So viele Treffer klappt eine Suche höchstens auf; die übrigen bleiben im zugeklappten Teil erreichbar. */
    static final int MAX_OPENED = 200;

    private final VisibleDependencies data;
    private final boolean active;
    private final Set<DepNode> hits = new HashSet<>();
    /** Treffer und alle ihre Eltern. */
    private final Set<DepNode> onPath = new HashSet<>();
    private final List<DepNode> opened = new ArrayList<>();

    /**
     * @param data  mit Baum; Treffer sind nur Einträge, deren Scope der Filter zeigt
     * @param query klein geschrieben; leer zeigt den ganzen Baum
     */
    DependencyTreeSearch(@NotNull VisibleDependencies data, @NotNull String query) {
        this.data = data;
        active = !query.isEmpty();
        if (!active) {
            return;
        }
        // Tiefensuche in der Reihenfolge der Anzeige, damit „die ersten“ Treffer die obersten sind
        Deque<DepNode> stack = new ArrayDeque<>();
        pushChildren(stack, data.data().tree());
        while (!stack.isEmpty()) {
            DepNode n = stack.pop();
            if (data.shows(n) && ModuleDependencies.matches(n, query)) {
                hits.add(n);
                if (opened.size() < MAX_OPENED) {
                    opened.add(n);
                }
                for (DepNode p = n; p != null && onPath.add(p); p = p.getParent()) {
                    // jeder Knoten kommt nur einmal dazu: insgesamt linear
                }
            }
            pushChildren(stack, n);
        }
    }

    private void pushChildren(Deque<DepNode> stack, DepNode n) {
        List<DepNode> children = data.children(n);
        for (int i = children.size() - 1; i >= 0; i--) {
            stack.push(children.get(i));
        }
    }

    /** Es wird gesucht (nicht: es gibt Treffer). */
    boolean isActive() {
        return active;
    }

    int hits() {
        return hits.size();
    }

    boolean isHit(@NotNull DepNode n) {
        return hits.contains(n);
    }

    /** Treffer, zu denen der Baum aufgeklappt wird. */
    @NotNull List<DepNode> opened() {
        return opened;
    }

    boolean isVisible(@NotNull DepNode n) {
        return data.isKept(n) && (!active || onPath.contains(n) || belowHit(n));
    }

    @NotNull List<DepNode> children(@NotNull DepNode n) {
        if (!active || belowHit(n)) {
            return data.children(n);
        }
        List<DepNode> out = new ArrayList<>();
        for (DepNode c : data.children(n)) {
            if (onPath.contains(c)) {
                out.add(c);
            }
        }
        return out;
    }

    boolean isLeaf(@NotNull DepNode n) {
        if (data.children(n).isEmpty()) {
            return true;
        }
        // Was sichtbar ist und kein Treffer (oder darunter), liegt auf dem Weg zu einem Treffer und hat also Kinder
        return active && !onPath.contains(n) && !belowHit(n);
    }

    /** {@code n} ist ein Treffer oder hängt unter einem. */
    private boolean belowHit(DepNode n) {
        for (DepNode p = n; p != null; p = p.getParent()) {
            if (hits.contains(p)) {
                return true;
            }
        }
        return false;
    }
}
