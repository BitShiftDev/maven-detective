package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.base.MavenVersion;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator;
import io.github.bitshiftdev.mavendetective.core.pom.EffectiveModel;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.TreeMap;
import java.util.TreeSet;

/** Eingaben des Upgrade-Simulators (A6) ohne Swing: Vorschläge, neuere lokale Version, Anfrage aus den Feldern. */
final class UpgradeInput {

    private UpgradeInput() {
    }

    /**
     * Was sich heben lässt, mit allen heute geltenden Versionen: alles im Classpath (eingebundene Knoten der Bäume),
     * Parents und importierte BOMs der Projekt-POMs. Nach {@code g:a} sortiert, die Versionen aufsteigend; leer, wenn
     * keine bekannt ist.
     */
    static @NotNull Map<String, List<String>> suggestions(@NotNull Collection<DepNode> trees, @NotNull List<PomFile> poms,
                                                    @NotNull PomLocator locator) {
        Map<String, NavigableSet<String>> found = new TreeMap<>();
        for (DepNode tree : trees) {
            collect(tree, found);
        }
        for (PomFile p : poms) {
            if (p.hasParent()) {
                add(found, p.getParentGroupId() + ":" + p.getParentArtifactId(), p.getParentVersion());
            }
            for (EffectiveModel.ImportStep s : locator.model(p).getImports()) {
                add(found, s.declaration.ga(), s.version.value);
            }
        }
        Map<String, List<String>> out = new TreeMap<>();
        for (Map.Entry<String, NavigableSet<String>> e : found.entrySet()) {
            out.put(e.getKey(), List.copyOf(e.getValue()));
        }
        return out;
    }

    private static void add(Map<String, NavigableSet<String>> found, String ga, @Nullable String version) {
        NavigableSet<String> versions = found.computeIfAbsent(ga, k -> new TreeSet<>(MavenVersion::compare));
        if (version != null) {
            versions.add(version);
        }
    }

    private static void collect(DepNode n, Map<String, NavigableSet<String>> out) {
        for (DepNode c : n.getChildren()) {
            if (c.getState() == DepNode.State.INCLUDED) {
                add(out, c.ga(), c.getVersion());
                collect(c, out);
            }
        }
    }

    /** {@code g:a} aus dem Feld, sonst {@code null} (Property, unvollständig, mehr Teile). */
    static String @Nullable [] ga(@NotNull String text) {
        String[] p = text.trim().split(":", -1);
        return p.length == 2 && !p[0].isEmpty() && !p[1].isEmpty() ? p : null;
    }

    /**
     * Höchste lokale Version, wenn sie über der niedrigsten in {@code current} (aufsteigend) liegt: Dann hebt sie mindestens
     * ein Modul. Sonst {@code null}, auch ohne bekannte heutige Version.
     */
    static @Nullable String newer(@NotNull List<String> local, @NotNull List<String> current) {
        if (current.isEmpty() || local.isEmpty()) {
            return null;
        }
        String best = MavenVersion.max(local);
        return best != null && MavenVersion.compare(best, current.get(0)) > 0 ? best : null;
    }

    /** Geltende Versionen (aufsteigend, mindestens eine) für die Statuszeile; ab drei nur die niedrigste und die höchste. */
    static @Nls @NotNull String versions(@NotNull List<String> current) {
        String lowest = current.get(0);
        String highest = current.get(current.size() - 1);
        return switch (current.size()) {
            case 1 -> lowest;
            case 2 -> MavenDetectiveBundle.message("upgrade.versions.two", lowest, highest);
            default -> MavenDetectiveBundle.message("upgrade.versions.range", lowest, highest);
        };
    }

    /**
     * Anfrage aus den Feldern „Was“ ({@code g:a}, {@code ${property}} oder Property-Name) und „Version“.
     *
     * @param manage „unter dependencyManagement festlegen“ (gilt nicht für Properties)
     * @throws IllegalArgumentException mit einem Satz für die Statuszeile
     */
    static @NotNull UpgradeSimulator.Request request(@Nullable String what, @Nullable String version, boolean manage) {
        String w = what == null ? "" : what.trim();
        String v = version == null ? "" : version.trim();
        if (w.isEmpty() || v.isEmpty()) {
            throw new IllegalArgumentException(MavenDetectiveBundle.message("upgrade.missing.input"));
        }
        if (v.contains("=") || v.contains(":") || v.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException(MavenDetectiveBundle.message("upgrade.invalid.version", v));
        }
        UpgradeSimulator.Request r = w.startsWith("${") || !w.contains(":") ? UpgradeSimulator.Request.parse(w + "=" + v)
                : UpgradeSimulator.Request.parse(w + ":" + v);
        return manage && !r.isProperty() ? r.pinned() : r;
    }

    /** Wie ein Knoten im Vorher/Nachher steht: direkt mit Scope, sonst der Pfad dorthin. */
    static @NotNull String path(@NotNull DepNode n) {
        String scope = n.getScope() == null || "compile".equals(n.getScope()) ? null : n.getScope();
        return n.depth() <= 1 ? n.gav() + " (" + MavenDetectiveBundle.message("upgrade.editor.direct") + (scope == null ? "" : ", " + scope) + ")"
                : n.pathText() + (scope == null ? "" : " (" + scope + ")");
    }
}
