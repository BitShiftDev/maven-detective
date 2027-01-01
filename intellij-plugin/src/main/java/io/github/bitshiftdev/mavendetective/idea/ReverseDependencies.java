package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Der Dependency-Baum umgekehrt, ohne Swing: oben jedes Artefakt, darunter, wer es mitbringt, bis hinauf zum Modul.
 *
 * <p>Ein doppelter oder verdrängter Eintrag hat im Baum keine Kinder. Wer ein Artefakt mitbringt, steht deshalb nicht
 * nur über {@link DepNode#getParent()} fest: Es zählen die Eltern <i>aller</i> Stellen des Artefakts. Die Zahl der Wege
 * wächst dabei exponentiell, darum entstehen Zeilen nur auf Nachfrage.
 *
 * <p>Der Scope-Filter gilt für die Artefakte ganz oben und die Stellen, an denen sie jemand mitbringt. Der Weg von dort
 * bis zum Modul bleibt vollständig, so wie im Baum die Eltern sichtbarer Einträge stehen bleiben.
 */
final class ReverseDependencies {

    /** Eine Zeile. Zwei Zeilen sind nie gleich, auch wenn sie dasselbe Artefakt zeigen. */
    static final class Item {
        private final @Nullable Item broughtItem;
        private final DepNode node;
        private final @Nullable DepNode brought;
        private final String key;

        private Item(@Nullable Item broughtItem, @NotNull DepNode node, @Nullable DepNode brought) {
            this.broughtItem = broughtItem;
            this.node = node;
            this.brought = brought;
            this.key = ModuleConflicts.key(node);
        }

        /** Das Artefakt der Zeile; beim Modul die Wurzel des Baums. */
        @NotNull DepNode node() {
            return node;
        }

        /** Die Stelle, an der {@link #node} das Artefakt der Zeile darüber mitbringt; ganz oben {@code null}. */
        @Nullable DepNode brought() {
            return brought;
        }

        @NotNull String key() {
            return key;
        }

        boolean isModule() {
            return node.getParent() == null;
        }

        /** Dasselbe Artefakt steht weiter oben im Zweig: Hier geht es nur im Kreis weiter. */
        boolean isRepeated() {
            for (Item i = isModule() ? null : broughtItem; i != null; i = i.broughtItem) {
                if (i.key.equals(key)) {
                    return true;
                }
            }
            return false;
        }
    }

    private final VisibleDependencies data;
    private final List<Item> top = new ArrayList<>();

    /** @param query klein geschrieben; leer zeigt alle Artefakte */
    ReverseDependencies(@NotNull VisibleDependencies data, @NotNull String query) {
        this.data = data;
        for (DepNode n : data.artifacts()) {
            if (ModuleDependencies.matches(n, query)) {
                top.add(new Item(null, n, null));
            }
        }
    }

    /** Die Artefakte des Baums, je Typ und Classifier eines, alphabetisch. */
    @NotNull List<Item> top() {
        return top;
    }

    /** Wer das Artefakt der Zeile mitbringt, der nächste am Modul zuerst; dieselbe Forderung nur einmal. */
    @NotNull List<Item> children(@NotNull Item item) {
        List<Item> out = new ArrayList<>();
        if (isLeaf(item)) {
            return out;
        }
        Set<List<String>> seen = new HashSet<>();
        for (DepNode occurrence : occurrences(item)) {
            DepNode by = occurrence.getParent();
            if (seen.add(List.of(ModuleConflicts.key(by), String.valueOf(by.getVersion()), requested(occurrence),
                    String.valueOf(occurrence.getVersion())))) {
                out.add(new Item(item, by, occurrence));
            }
        }
        return out;
    }

    boolean isLeaf(@NotNull Item item) {
        return item.isModule() || item.isRepeated() || occurrences(item).isEmpty();
    }

    /** Schlüssel der direkten Dependencies, über die das Artefakt der Zeile kommt; es selbst, wenn es direkt ist. */
    @NotNull Set<String> directs(@NotNull Item item) {
        Set<String> out = new HashSet<>();
        Set<String> seen = new HashSet<>();
        Deque<String> open = new ArrayDeque<>();
        open.add(item.key);
        while (!open.isEmpty()) {
            String key = open.remove();
            if (!seen.add(key)) {
                continue;
            }
            for (DepNode occurrence : data.data().occurrences(key)) {
                if (occurrence.depth() <= 1) {
                    out.add(key);
                } else {
                    open.add(ModuleConflicts.key(occurrence.getParent()));   // auch wo er als Duplikat ohne Kinder steht
                }
            }
        }
        return out;
    }

    private List<DepNode> occurrences(Item item) {
        return item.brought == null ? data.requests(item.key) : data.data().occurrences(item.key);
    }

    /** Verlangte Version, bevor {@code dependencyManagement} sie ersetzt hat. */
    static @NotNull String requested(@NotNull DepNode occurrence) {
        String before = occurrence.getPremanagedVersion();
        return String.valueOf(before != null ? before : occurrence.getVersion());
    }
}
