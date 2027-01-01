package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.project.Project;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Was die Ansichten Konflikte, Liste und Baum ({@link DependencyViews}) über ein Modul zeigen, ohne Swing: der Baum aus
 * dem IDE-Modell, die Konflikte des Kerns dazu und ein Index der Artefakte. Unveränderlich; entsteht im Hintergrund.
 */
final class ModuleDependencies {

    enum State {
        /** Die IDE kennt kein Maven-Modul. */
        NO_PROJECT,
        /** Die IDE hat das Maven-Projekt noch nicht geladen oder ist gerade dabei. */
        NOT_IMPORTED,
        /** Die IDE wollte das Maven-Projekt laden und kennt danach trotzdem kein Modul. */
        IMPORT_FAILED,
        /** Die IDE kennt Maven-Module, aber die POM gehört zu keinem. */
        NO_MODULE,
        LOADING,
        /** Der Nutzer hat das Laden abgebrochen. */
        CANCELLED,
        /** Kein aufgelöster Baum: Über Konflikte lässt sich nichts sagen. */
        NOT_LOADED,
        /** Aufgelöst, das Modul hat keine Dependencies. */
        EMPTY,
        LOADED
    }

    /** Eintrag der Liste: die Dependency im Classpath und wie viele Stellen mit anderer Version verdrängt sind. */
    record Entry(@NotNull DepNode node, int displaced) {
    }

    private final State state;
    private final @Nullable DepNode tree;
    private final @Nullable ModuleConflicts conflicts;
    private final List<Entry> entries;
    /** Je {@link ModuleConflicts#key} der Knoten im Classpath, sonst der erste. */
    private final Map<String, DepNode> byKey;
    /** Je Schlüssel alle Stellen im Baum, die nächste am Modul zuerst; ausgeschlossene fehlen. */
    private final Map<String, List<DepNode>> occurrences;
    /** Je {@code groupId:artifactId} die Einträge im Classpath, der nächste am Modul zuerst; mehrere bei Classifiern. */
    private final Map<String, List<DepNode>> variants;
    private final List<DepNode> artifacts;

    private ModuleDependencies(@NotNull State state, @Nullable DepNode tree, @Nullable ModuleConflicts conflicts,
                               @NotNull Map<String, List<DepNode>> variants, @NotNull List<Entry> entries,
                               @NotNull Map<String, DepNode> byKey, @NotNull Map<String, List<DepNode>> occurrences) {
        this.state = state;
        this.tree = tree;
        this.conflicts = conflicts;
        this.entries = Collections.unmodifiableList(entries);
        this.byKey = byKey;
        this.occurrences = occurrences;
        this.variants = variants;
        List<DepNode> all = new ArrayList<>(byKey.values());
        all.sort(Comparator.comparing(ModuleConflicts::label));
        this.artifacts = Collections.unmodifiableList(all);
    }

    static @NotNull ModuleDependencies without(@NotNull State state) {
        return new ModuleDependencies(state, null, null, Map.of(), List.of(), Map.of(), Map.of());
    }

    /** Lädt und wertet aus (Hintergrund-Thread; liest nur Dateien). */
    static @NotNull ModuleDependencies load(@NotNull Project project, @NotNull Path pom, @NotNull Cancellation cancellation) {
        DepNode tree = IdeMaven.dependencyTree(project, pom, cancellation);
        cancellation.check();
        PomLocator locator = DependenciesPanel.locator(project, IdeMaven.reactorRoot(project), IdeCaches.POMS, cancellation);
        return of(locator, locator.load(pom), tree, cancellation);
    }

    /**
     * @param module POM des Moduls; {@code null}, wenn nicht lesbar (dann ohne Konflikte)
     * @param tree   Baum des Moduls; {@code null}, wenn keiner vorliegt
     */
    static @NotNull ModuleDependencies of(@NotNull PomLocator locator, @Nullable PomFile module, @Nullable DepNode tree,
                                          @NotNull Cancellation cancellation) {
        if (tree == null) {
            return without(State.NOT_LOADED);
        }
        if (tree.getChildren().isEmpty()) {
            // Nach einem gescheiterten Import ist der Baum ebenso leer wie ohne Dependencies; das verrät nur die POM
            boolean declares = module == null || !locator.model(module).getDependencies().isEmpty();
            return without(declares ? State.NOT_LOADED : State.EMPTY);
        }
        ModuleConflicts conflicts = module == null ? null : ModuleConflicts.of(locator, module, tree, cancellation);
        Map<String, DepNode> byKey = new HashMap<>();
        Map<String, List<DepNode>> occurrences = new HashMap<>();
        Map<String, List<DepNode>> included = new LinkedHashMap<>();
        Map<String, Integer> displaced = new HashMap<>();
        Deque<DepNode> queue = new ArrayDeque<>(tree.getChildren());
        while (!queue.isEmpty()) {
            cancellation.check();
            DepNode n = queue.poll();
            String key = ModuleConflicts.key(n);
            DepNode known = byKey.get(key);
            if (known == null || !isIncluded(known) && isIncluded(n)) {
                byKey.put(key, n);
            }
            if (n.getState() != DepNode.State.EXCLUDED) {
                occurrences.computeIfAbsent(key, k -> new ArrayList<>()).add(n);
            }
            if (isIncluded(n)) {
                included.computeIfAbsent(n.ga(), k -> new ArrayList<>(1)).add(n);
            } else if (n.getState() == DepNode.State.CONFLICT) {
                displaced.merge(n.ga(), 1, Integer::sum);
            }
            queue.addAll(n.getChildren());
        }
        List<Entry> entries = new ArrayList<>();
        for (List<DepNode> variants : included.values()) {
            DepNode n = variants.get(0);
            entries.add(new Entry(n, displaced.getOrDefault(n.ga(), 0)));
        }
        entries.sort(Comparator.comparing((Entry e) -> e.node().ga()));
        return new ModuleDependencies(State.LOADED, tree, conflicts, included, entries, byKey, occurrences);
    }

    private static boolean isIncluded(DepNode n) {
        return n.getState() == DepNode.State.INCLUDED;
    }

    @NotNull State state() {
        return state;
    }

    /** Nur bei {@link State#LOADED}. */
    @Nullable DepNode tree() {
        return tree;
    }

    /** Nur bei {@link State#LOADED}, und auch dann {@code null}, wenn die POM des Moduls nicht lesbar ist. */
    @Nullable ModuleConflicts conflicts() {
        return conflicts;
    }

    /** Die POM des Moduls lässt sich nicht lesen; der Baum stammt dann vom letzten Import, bei dem das noch ging. */
    boolean isPomUnreadable() {
        return state == State.LOADED && conflicts == null;
    }

    /** Jedes {@code groupId:artifactId} im Classpath einmal, alphabetisch. */
    @NotNull List<Entry> entries() {
        return entries;
    }

    /** Einträge von {@code groupId:artifactId} im Classpath, je Typ und Classifier einer. */
    @NotNull List<DepNode> variants(@NotNull String ga) {
        return variants.getOrDefault(ga, List.of());
    }

    /** Knoten im Classpath zu {@code key}, ersatzweise der erste im Baum; {@code null}, wenn es das Artefakt nicht gibt. */
    @Nullable DepNode byKey(@NotNull String key) {
        return byKey.get(key);
    }

    /** Jedes Artefakt des Baums einmal ({@link #byKey}), je Typ und Classifier getrennt, alphabetisch. */
    @NotNull List<DepNode> artifacts() {
        return artifacts;
    }

    /** Alle Stellen, an denen jemand {@code key} mitbringt oder verlangt, auch doppelte und verdrängte. */
    @NotNull List<DepNode> occurrences(@NotNull String key) {
        return occurrences.getOrDefault(key, List.of());
    }

    /** Knoten zu {@code groupId:artifactId}: das normale JAR, sonst die Variante mit Typ oder Classifier aus der Liste. */
    @Nullable DepNode find(@NotNull String groupId, @NotNull String artifactId) {
        DepNode jar = byKey.get(ModuleConflicts.key(new DepNode(groupId, artifactId, null, null, null, null)));
        if (jar != null) {
            return jar;
        }
        for (Entry e : entries) {
            if (e.node().getGroupId().equals(groupId) && e.node().getArtifactId().equals(artifactId)) {
                return e.node();
            }
        }
        return null;
    }

    /** Herkunft der geltenden Version, wenn {@code node} sie in einem Konflikt durchsetzt; sonst {@code null}. */
    @Nullable ModuleConflicts.Origin conflictOrigin(@NotNull DepNode node) {
        String key = ModuleConflicts.key(node);
        if (conflicts == null || byKey.get(key) != node) {
            return null;
        }
        for (ModuleConflicts.Conflict c : conflicts.getConflicts()) {
            if (c.getKey().equals(key)) {
                return c.getOrigin();
            }
        }
        return null;
    }

    /**
     * Dasselbe wie {@code old} aus einem anderen Stand oder Modul: für die geltende Dependency wieder die geltende, für
     * eine verdrängte dieselbe Stelle im Baum, sofern es sie noch gibt. {@code null}: Das Artefakt gibt es hier nicht.
     */
    @Nullable DepNode counterpart(@NotNull DepNode old) {
        if (tree == null) {
            return null;
        }
        if (!isIncluded(old)) {
            DepNode at = tree;
            for (DepNode step : old.path()) {
                at = child(at, ModuleConflicts.key(step));
                if (at == null) {
                    break;
                }
            }
            if (at != null) {
                return at;
            }
        }
        return byKey.get(ModuleConflicts.key(old));
    }

    private static @Nullable DepNode child(DepNode parent, String key) {
        for (DepNode c : parent.getChildren()) {
            if (ModuleConflicts.key(c).equals(key)) {
                return c;
            }
        }
        return null;
    }

    /** Ob die Suche {@code n} trifft; {@code query} klein geschrieben, leer trifft alles. */
    static boolean matches(@NotNull DepNode n, @NotNull String query) {
        return query.isEmpty() || ModuleConflicts.label(n).toLowerCase(Locale.ROOT).contains(query);
    }
}
