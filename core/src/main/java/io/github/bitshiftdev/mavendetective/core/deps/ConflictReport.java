package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.Texts;
import io.github.bitshiftdev.mavendetective.core.base.MavenVersion;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Conflict;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Kind;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Occurrence;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Origin;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Bericht über die {@link ModuleConflicts} mehrerer Module, als Text für die Konsole und als Markdown. Nennt Lücken
 * in den Daten immer mit: „Keine Konflikte“ steht nur da, wenn alles gelesen werden konnte.
 */
public final class ConflictReport {

    /** So viele fehlende POMs nennt der Bericht ohne {@code all}. */
    private static final int SHOWN_MISSING = 8;

    /** Absteigend; gleichwertige Schreibweisen ({@code 1.0}, {@code 1.0.0}) bleiben getrennt. */
    private static final Comparator<String> HIGHEST_FIRST = new Comparator<String>() {
        @Override
        public int compare(String a, String b) {
            int c = MavenVersion.compare(b, a);
            return c != 0 ? c : b.compareTo(a);
        }
    };

    private final Path projectRoot;
    private final List<ModuleConflicts> modules = new ArrayList<ModuleConflicts>();
    /** Module, die im übergebenen Baum fehlen und deshalb aus den POMs nachgebaut sind. */
    private final List<String> notInTree = new ArrayList<String>();
    /** Zahl der gelesenen POMs, wenn das Projekt mehr hat; sonst 0. */
    private final int readPoms;
    private final boolean omissionsListed;

    private ConflictReport(Path projectRoot, int readPoms, boolean omissionsListed) {
        this.projectRoot = projectRoot;
        this.readPoms = readPoms;
        this.omissionsListed = omissionsListed;
    }

    /**
     * @param poms  Module, die ausgewertet werden
     * @param trees fertige Bäume je {@code groupId:artifactId}; Module ohne Baum baut {@link DependencyResolver} nach
     */
    public static ConflictReport build(PomLocator locator, Path projectRoot, List<PomFile> poms, Map<String, DepNode> trees) {
        // Fehlende Module sind nur eine Lücke, wenn das ganze Projekt gefragt ist, nicht ein einzelnes Modul
        boolean cut = locator.isTruncated() && poms.size() == locator.reactorPoms().size();
        ConflictReport report = new ConflictReport(projectRoot.toAbsolutePath().normalize(), cut ? poms.size() : 0,
                listsOmissions(trees.values()));
        for (PomFile pom : poms) {
            DepNode tree = trees.get(pom.getGroupId() + ":" + pom.getArtifactId());
            report.modules.add(tree != null ? ModuleConflicts.of(locator, pom, tree) : ModuleConflicts.resolve(locator, pom));
            if (tree == null && !trees.isEmpty()) {
                report.notInTree.add(pom.getArtifactId());
            }
        }
        return report;
    }

    /**
     * Ohne {@code -Dverbose} lässt {@code dependency:tree} alles Verdrängte weg. Erkennbar ist das nur daran, dass kein
     * einziger Eintrag ausgelassen oder festgelegt ist, obwohl es transitive gibt.
     */
    private static boolean listsOmissions(Collection<DepNode> trees) {
        boolean transitive = false;
        Deque<DepNode> queue = new ArrayDeque<DepNode>(trees);
        while (!queue.isEmpty()) {
            DepNode n = queue.poll();
            if (n.getState() != DepNode.State.INCLUDED || n.getPremanagedVersion() != null || n.getPremanagedScope() != null) {
                return true;
            }
            transitive |= n.depth() > 1;
            queue.addAll(n.getChildren());
        }
        return !transitive;
    }

    public List<ModuleConflicts> getModules() { return Collections.unmodifiableList(modules); }

    public boolean hasRisks() { return count(Kind.RISKY) > 0; }

    /** Alles gelesen: Nur dann sind nicht genannte Konflikte ausgeschlossen. */
    public boolean isComplete() { return readPoms == 0 && omissionsListed && incompleteModules().isEmpty(); }

    private int count(Kind kind) {
        int n = 0;
        for (ModuleConflicts m : modules) {
            n += m.count(kind);
        }
        return n;
    }

    // ------------------------------------------------------------------ Ausgabe

    /** Konsolenausgabe; {@code all}: auch harmlose Konflikte, alle Stellen mit der geltenden Version und alle Lücken. */
    public List<String> lines(boolean all) {
        List<String> out = new ArrayList<String>();
        out.add(Texts.t("conflicts.title") + ": " + summary());
        List<String> gaps = gaps(all);
        if (!gaps.isEmpty()) {
            out.add(Texts.t("conflicts.incomplete"));
            for (String gap : gaps) {
                out.add("    " + gap);
            }
        }
        if (!notInTree.isEmpty()) {
            out.add(notInTreeNote());
        }
        for (ModuleConflicts m : modules) {
            if (m.getConflicts().isEmpty()) {
                continue;
            }
            out.add("");
            out.add(Texts.t("conflicts.module", m.getModule().getArtifactId()) + " – " + counts(m));
            for (Conflict c : visible(m, all)) {
                addLines(out, c, all);
            }
        }
        String end = ending(all);
        if (end != null) {
            out.add("");
            out.add(end);
        }
        return out;
    }

    private void addLines(List<String> out, Conflict c, boolean all) {
        out.add("  " + Texts.t("conflicts.headline", kind(c.getKind()), c.getLabel(), c.getVersion()));
        out.add("      " + Texts.t("conflicts.origin", origin(c.getOrigin(), "")));
        if (hasHint(c)) {
            out.add("      ! " + hint(c));
        }
        for (Map.Entry<String, List<Occurrence>> e : byRequested(c).entrySet()) {
            List<Occurrence> shown = shown(c, e.getKey(), e.getValue(), all);
            out.add("      " + Texts.t("conflicts.requested", version(c, e.getKey(), e.getValue())));
            for (Occurrence o : shown) {
                out.add("        " + place(o));
            }
            if (shown.size() < e.getValue().size()) {
                out.add("        " + Texts.t("conflicts.more.places", e.getValue().size() - shown.size()));
            }
        }
    }

    /** Markdown mit einer Tabelle je Modul. */
    public String markdown(boolean all) {
        StringBuilder sb = new StringBuilder("### ").append(Texts.t("conflicts.title")).append("\n\n");
        sb.append(summary()).append('\n');
        List<String> gaps = gaps(all);
        if (!gaps.isEmpty()) {
            sb.append("\n> ⚠ **").append(Texts.t("conflicts.incomplete")).append("**\n>\n");
            for (String gap : gaps) {
                sb.append("> - ").append(gap).append('\n');
            }
        }
        if (!notInTree.isEmpty()) {
            sb.append("\n> ").append(notInTreeNote()).append('\n');
        }
        for (ModuleConflicts m : modules) {
            if (m.getConflicts().isEmpty()) {
                continue;
            }
            sb.append("\n#### ").append(Texts.t("conflicts.module", "`" + m.getModule().getArtifactId() + "`")).append(" – ")
                    .append(counts(m)).append('\n');
            List<Conflict> visible = visible(m, all);
            if (visible.isEmpty()) {
                continue;
            }
            sb.append('\n').append(Texts.t("conflicts.md.table")).append("\n|---|---|---|---|---|\n");
            for (Conflict c : visible) {
                addRow(sb, c, all);
            }
        }
        String end = ending(all);
        return end == null ? sb.toString() : sb.append('\n').append(end).append('\n').toString();
    }

    private void addRow(StringBuilder sb, Conflict c, boolean all) {
        String kind = kind(c.getKind());
        sb.append("| ").append(c.getKind() == Kind.RISKY ? "**" + kind + "**" : kind);
        if (hasHint(c)) {
            sb.append("<br>⚠ ").append(cell(hint(c)));
        }
        sb.append(" | `").append(cell(c.getLabel())).append("` | ").append(cell(c.getVersion())).append(" | ")
                .append(cell(origin(c.getOrigin(), "`"))).append(" | ");
        boolean first = true;
        for (Map.Entry<String, List<Occurrence>> e : byRequested(c).entrySet()) {
            List<Occurrence> shown = shown(c, e.getKey(), e.getValue(), all);
            sb.append(first ? "" : "<br>").append("**").append(cell(version(c, e.getKey(), e.getValue()))).append("**");
            first = false;
            for (Occurrence o : shown) {
                sb.append("<br>• ").append(cell(place(o)));
            }
            if (shown.size() < e.getValue().size()) {
                sb.append("<br>• ").append(Texts.t("conflicts.more.places", e.getValue().size() - shown.size()));
            }
        }
        sb.append(" |\n");
    }

    private static String cell(String text) {
        return text.replace("|", "\\|");
    }

    // ------------------------------------------------------------------ Bausteine

    private String summary() {
        return Texts.t("conflicts.summary", modules.size(), count(Kind.RISKY), count(Kind.MANAGED), count(Kind.HARMLESS));
    }

    private static String counts(ModuleConflicts m) {
        return Texts.t("conflicts.counts", m.count(Kind.RISKY), m.count(Kind.MANAGED), m.count(Kind.HARMLESS));
    }

    private String notInTreeNote() {
        return Texts.t("conflicts.not.in.tree", join(notInTree));
    }

    /** Schlusszeile oder {@code null}, wenn alles Gefundene schon dasteht. */
    private String ending(boolean all) {
        int harmless = count(Kind.HARMLESS);
        if (harmless == 0 && count(Kind.RISKY) == 0 && count(Kind.MANAGED) == 0) {
            return Texts.t(isComplete() ? "conflicts.none" : "conflicts.none.incomplete");
        }
        return all || harmless == 0 ? null : Texts.t("conflicts.harmless.hidden", harmless);
    }

    private static List<Conflict> visible(ModuleConflicts m, boolean all) {
        if (all) {
            return m.getConflicts();
        }
        List<Conflict> out = new ArrayList<Conflict>();
        for (Conflict c : m.getConflicts()) {
            if (c.getKind() != Kind.HARMLESS) {
                out.add(c);
            }
        }
        return out;
    }

    private List<ModuleConflicts> incompleteModules() {
        List<ModuleConflicts> out = new ArrayList<ModuleConflicts>();
        for (ModuleConflicts m : modules) {
            if (!m.isComplete()) {
                out.add(m);
            }
        }
        return out;
    }

    /** Was in den Daten fehlt, je Grund eine Zeile. */
    private List<String> gaps(boolean all) {
        List<String> out = new ArrayList<String>();
        Set<String> missing = new LinkedHashSet<String>();
        List<String> affected = new ArrayList<String>();
        List<String> truncated = new ArrayList<String>();
        for (ModuleConflicts m : incompleteModules()) {
            if (!m.getMissing().isEmpty()) {
                missing.addAll(m.getMissing());
                affected.add(m.getModule().getArtifactId());
            }
            if (m.isTruncated()) {
                truncated.add(m.getModule().getArtifactId());
            }
        }
        if (!missing.isEmpty()) {
            List<String> names = new ArrayList<String>(missing);
            boolean cut = !all && names.size() > SHOWN_MISSING;
            out.add(Texts.t("conflicts.gap.missing", join(affected),
                    join(cut ? names.subList(0, SHOWN_MISSING) : names) + (cut ? ", …" : "")));
        }
        if (!truncated.isEmpty()) {
            out.add(Texts.t("conflicts.gap.truncated", join(truncated), DependencyResolver.MAX_NODES));
        }
        if (!omissionsListed) {
            out.add(Texts.t("conflicts.gap.not.verbose"));
        }
        if (readPoms > 0) {
            out.add(Texts.t("pom.truncated", readPoms));
        }
        return out;
    }

    private static String kind(Kind kind) {
        switch (kind) {
            case RISKY: return Texts.t("conflicts.kind.risky");
            case MANAGED: return Texts.t("conflicts.kind.managed");
            default: return Texts.t("conflicts.kind.harmless");
        }
    }

    private static boolean hasHint(Conflict c) {
        return c.getKind() == Kind.MANAGED && c.isBelowRequested();
    }

    private static String hint(Conflict c) {
        return Texts.t("conflicts.hint.below", c.getVersion(), byRequested(c).keySet().iterator().next());
    }

    /** @param quote Zeichen um den Ort, im Markdown ein Backtick */
    private String origin(Origin origin, String quote) {
        if (origin == null) {
            return Texts.t("conflicts.origin.unknown");
        }
        String place = origin.getFile() == null ? Texts.t("conflicts.place.unknown")
                : quote + place(origin.getFile()) + ":" + origin.getLine() + quote;
        switch (origin.getType()) {
            case DIRECT: return Texts.t("conflicts.origin.direct", place);
            case MANAGED: return Texts.t("conflicts.origin.managed", place);
            case BOM: return Texts.t("conflicts.origin.bom", origin.getName(), place);
            default: return Texts.t("conflicts.origin.transitive", origin.getName(), place);
        }
    }

    private String place(Path file) {
        Path f = file.toAbsolutePath().normalize();
        return f.startsWith(projectRoot) ? projectRoot.relativize(f).toString() : f.toString();
    }

    private static String version(Conflict c, String requested, List<Occurrence> occurrences) {
        String shown = requested.isEmpty() ? Texts.t("conflicts.version.unknown") : requested;
        return c.isHigher(occurrences.get(0)) ? Texts.t("conflicts.higher", shown) : shown;
    }

    private static String place(Occurrence o) {
        String by = o.isDirect() ? Texts.t("conflicts.direct") : o.getNode().getParent().pathText();
        String scope = o.getScope() == null ? "" : " (" + o.getScope() + ")";
        return by + scope + (o.isReplaced() ? " – " + Texts.t("conflicts.replaced", o.getNode().getVersion()) : "");
    }

    /** Vorkommen je verlangter Version, die höchste zuerst; Schlüssel leer = Version unbekannt. */
    private static Map<String, List<Occurrence>> byRequested(Conflict c) {
        Map<String, List<Occurrence>> out = new TreeMap<String, List<Occurrence>>(HIGHEST_FIRST);
        for (Occurrence o : c.getOccurrences()) {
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

    /** Bei abweichenden Versionen jede Stelle; wer ohnehin die geltende verlangt, wird ohne {@code all} nur gezählt. */
    private static List<Occurrence> shown(Conflict c, String requested, List<Occurrence> occurrences, boolean all) {
        return all || !requested.equals(c.getVersion()) ? occurrences : occurrences.subList(0, 1);
    }

    private static String join(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            sb.append(sb.length() == 0 ? "" : ", ").append(p);
        }
        return sb.toString();
    }
}
