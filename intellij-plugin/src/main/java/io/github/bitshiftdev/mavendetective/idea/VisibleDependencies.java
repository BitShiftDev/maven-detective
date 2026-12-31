package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.deps.ConflictReport;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Conflict;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Occurrence;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Was der Scope-Filter von {@link ModuleDependencies} übrig lässt und wie die Artefakte heißen, ohne Swing. Blendet nur
 * aus: Einteilung der Konflikte, geltende Versionen und Zählungen stammen immer aus dem ganzen Baum.
 */
final class VisibleDependencies {

    private final ModuleDependencies data;
    private final DependencyViewOptions options;
    /** Einträge mit gewähltem Scope samt ihren Eltern; {@code null} ohne Filter. */
    private final @Nullable Set<DepNode> kept;
    /** {@code artifactId}s, die mehrere {@code groupId}s haben: Dort bleibt die {@code groupId} stehen. */
    private final Set<String> ambiguous;
    private final List<Conflict> conflicts;
    private final List<ModuleDependencies.Entry> entries;
    private final List<DepNode> artifacts;

    VisibleDependencies(@NotNull ModuleDependencies data, @NotNull DependencyViewOptions options) {
        this.data = data;
        this.options = options;
        kept = options.isFiltered() ? kept() : null;
        ambiguous = options.groupIds() ? Set.of() : ambiguous(data);
        conflicts = visibleConflicts();
        entries = visibleEntries();
        artifacts = visibleArtifacts();
    }

    private Set<DepNode> kept() {
        Set<DepNode> out = new HashSet<>();
        DepNode root = data.tree();
        if (root != null) {
            keep(root, out);
        }
        return out;
    }

    /** Tiefe des Baums ist die der Dependencies, also klein. */
    private boolean keep(DepNode n, Set<DepNode> out) {
        boolean keep = n.getParent() != null && shows(n);
        for (DepNode c : n.getChildren()) {
            keep |= keep(c, out);
        }
        if (keep) {
            out.add(n);
        }
        return keep;
    }

    private static Set<String> ambiguous(ModuleDependencies data) {
        Map<String, String> groups = new HashMap<>();
        Set<String> out = new HashSet<>();
        if (data.tree() != null) {
            groups.put(data.tree().getArtifactId(), data.tree().getGroupId());
        }
        for (DepNode n : data.artifacts()) {
            String known = groups.putIfAbsent(n.getArtifactId(), n.getGroupId());
            if (known != null && !known.equals(n.getGroupId())) {
                out.add(n.getArtifactId());
            }
        }
        return out;
    }

    private List<Conflict> visibleConflicts() {
        if (data.conflicts() == null) {
            return List.of();
        }
        List<Conflict> out = new ArrayList<>();
        for (Conflict c : data.conflicts().getConflicts()) {
            if (shows(c)) {
                out.add(c);
            }
        }
        return Collections.unmodifiableList(out);
    }

    private List<ModuleDependencies.Entry> visibleEntries() {
        List<ModuleDependencies.Entry> out = new ArrayList<>();
        for (ModuleDependencies.Entry e : data.entries()) {
            for (DepNode variant : data.variants(e.node().ga())) {
                if (shows(variant)) {
                    out.add(variant == e.node() ? e : new ModuleDependencies.Entry(variant, e.displaced()));
                    break;
                }
            }
        }
        if (!options.groupIds()) {
            out.sort(Comparator.comparing((ModuleDependencies.Entry e) -> gaName(e.node())));
        }
        return Collections.unmodifiableList(out);
    }

    private List<DepNode> visibleArtifacts() {
        List<DepNode> out = new ArrayList<>();
        for (DepNode n : data.artifacts()) {
            if (shows(n) || !requests(ModuleConflicts.key(n)).isEmpty()) {
                out.add(n);
            }
        }
        if (!options.groupIds()) {
            out.sort(Comparator.comparing(this::name));
        }
        return Collections.unmodifiableList(out);
    }

    @NotNull ModuleDependencies data() {
        return data;
    }

    boolean isFiltered() {
        return options.isFiltered();
    }

    /** Der Scope des Eintrags selbst ist gewählt. */
    boolean shows(@NotNull DepNode node) {
        return options.scopes().contains(DependencyScope.of(node));
    }

    /** Ein Konflikt bleibt ganz stehen, sobald eine seiner Stellen einen gewählten Scope hat. */
    private boolean shows(Conflict conflict) {
        for (Occurrence o : conflict.getOccurrences()) {
            if (shows(o.getNode())) {
                return true;
            }
        }
        return false;
    }

    /** Sichtbare Konflikte in der Reihenfolge des Kerns; leer auch, wenn die POM des Moduls nicht lesbar ist. */
    @NotNull List<Conflict> conflicts() {
        return conflicts;
    }

    /** Einträge der Liste; hat eine andere Variante des Artefakts den gewählten Scope, steht diese da. */
    @NotNull List<ModuleDependencies.Entry> entries() {
        return entries;
    }

    /** Artefakte des Baums, von denen mindestens eine Stelle sichtbar ist. */
    @NotNull List<DepNode> artifacts() {
        return artifacts;
    }

    /** Der Eintrag steht im Baum, auch wenn nur als Elternteil eines sichtbaren. */
    boolean isKept(@NotNull DepNode node) {
        return kept == null || kept.contains(node);
    }

    @NotNull List<DepNode> children(@NotNull DepNode node) {
        if (kept == null) {
            return node.getChildren();
        }
        List<DepNode> out = new ArrayList<>();
        for (DepNode c : node.getChildren()) {
            if (kept.contains(c)) {
                out.add(c);
            }
        }
        return out;
    }

    /** Stellen von {@code key} mit gewähltem Scope ({@link ModuleDependencies#occurrences}). */
    @NotNull List<DepNode> requests(@NotNull String key) {
        List<DepNode> all = data.occurrences(key);
        if (kept == null) {
            return all;
        }
        List<DepNode> out = new ArrayList<>();
        for (DepNode n : all) {
            if (shows(n)) {
                out.add(n);
            }
        }
        return out;
    }

    /** Zeile der Liste zu {@code node}; {@code null}, wenn der Filter das Artefakt verbirgt oder die Liste es nicht hat. */
    @Nullable ModuleDependencies.Entry entry(@NotNull DepNode node) {
        for (ModuleDependencies.Entry e : entries) {
            if (e.node().ga().equals(node.ga())) {
                return shows(node) || ModuleConflicts.key(e.node()).equals(ModuleConflicts.key(node)) ? e : null;
            }
        }
        return null;
    }

    /** Die Ansicht hätte {@code node} ohne Filter gezeigt und zeigt ihn mit Filter nicht. */
    boolean hides(@NotNull DependencyViews.Kind kind, @NotNull DepNode node) {
        if (kept == null || data.tree() == null) {
            return false;
        }
        String key = ModuleConflicts.key(node);
        return switch (kind) {
            case CONFLICTS -> data.conflicts() != null && has(data.conflicts().getConflicts(), key) && !has(conflicts, key);
            case LIST -> !data.variants(node.ga()).isEmpty() && entry(node) == null;
            case TREE -> !isKept(node);
            case REVERSE -> data.byKey(key) != null && !shows(data.byKey(key)) && requests(key).isEmpty();
        };
    }

    private static boolean has(List<Conflict> conflicts, String key) {
        for (Conflict c : conflicts) {
            if (c.getKey().equals(key)) {
                return true;
            }
        }
        return false;
    }

    /** Die Ansicht hätte ohne Filter Zeilen zu dieser Suche; {@code query} klein geschrieben. */
    boolean matchesWithoutFilter(@NotNull DependencyViews.Kind kind, @NotNull String query) {
        List<DepNode> nodes = new ArrayList<>();
        switch (kind) {
            case CONFLICTS -> {
                for (Conflict c : data.conflicts() == null ? List.<Conflict>of() : data.conflicts().getConflicts()) {
                    nodes.add(c.getOccurrences().get(0).getNode());
                }
            }
            case LIST -> {
                for (ModuleDependencies.Entry e : data.entries()) {
                    nodes.add(e.node());
                }
            }
            case TREE, REVERSE -> nodes.addAll(data.artifacts());
        }
        for (DepNode n : nodes) {
            if (ModuleDependencies.matches(n, query)) {
                return true;
            }
        }
        return false;
    }

    // ---- Namen ------------------------------------------------------------------------------

    /** {@link ModuleConflicts#label}, ohne {@code groupId}, wenn sie ausgeblendet und die {@code artifactId} eindeutig ist. */
    @NotNull @Nls String name(@NotNull DepNode node) {
        return shorten(node, ModuleConflicts.label(node));
    }

    /** Wie {@link #name}, ohne Typ und Classifier. */
    @NotNull @Nls String gaName(@NotNull DepNode node) {
        return shorten(node, node.ga());
    }

    private @Nls String shorten(DepNode node, String full) {
        return options.groupIds() || ambiguous.contains(node.getArtifactId()) ? full
                : full.substring(node.getGroupId().length() + 1);
    }

    /** {@link ConflictReport#place} mit den Namen der Ansicht. */
    @NotNull @Nls String place(@NotNull Occurrence occurrence) {
        String full = ConflictReport.place(occurrence);
        if (options.groupIds() || occurrence.isDirect()) {
            return full;
        }
        DepNode by = occurrence.getNode().getParent();
        List<String> steps = new ArrayList<>();
        for (DepNode n : by.path()) {
            steps.add(shorten(n, n.gav()));
        }
        return String.join(" → ", steps) + full.substring(by.pathText().length());
    }
}
