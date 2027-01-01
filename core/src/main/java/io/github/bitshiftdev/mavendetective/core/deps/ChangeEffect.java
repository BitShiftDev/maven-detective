package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.Texts;
import io.github.bitshiftdev.mavendetective.core.base.MavenVersion;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator.Delta;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator.ModuleResult;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator.Risk;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator.Step;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Was eine Änderung an den POMs für ein Artifact und den Rest des Classpath bedeutet, in Worten und je Modul: zuerst
 * das Artifact selbst, dann was sich sonst ändert, riskante Konflikte und was dem Ergebnis fehlt.
 */
public final class ChangeEffect {

    /** Mehr fehlende POMs nennt der Satz nicht einzeln. */
    private static final int MAX_NAMED = 5;

    /** Art einer Zeile. */
    public enum Kind {
        /** Welche Stelle sich ändert und warum gerade diese. */
        PLACE,
        /** Was für das Artifact selbst gilt, oder dass sich nichts ändert. */
        RESULT,
        /** Ein anderes Artifact fällt weg, kommt dazu oder ändert sich. */
        CHANGE,
        /** Ein riskanter Konflikt, der entsteht oder sich verschärft, oder etwas, das sich nicht anwenden ließ. */
        RISK,
        /** Ein Konflikt von heute, den die Änderung nicht löst, aber auch nicht verschärft. */
        REMAINING,
        /** Warum das Ergebnis unvollständig oder unsicher ist. */
        GAP
    }

    /** Ein Satz. */
    public static final class Line {
        private final Kind kind;
        private final String text;

        private Line(Kind kind, String text) {
            this.kind = kind;
            this.text = text;
        }

        public Kind getKind() { return kind; }
        public String getText() { return text; }
    }

    /** Wirkung in einem Modul. */
    public static final class Module {
        private final String name;
        private final List<Line> lines;

        private Module(String name, List<Line> lines) {
            this.name = name;
            this.lines = lines;
        }

        public String getName() { return name; }
        public List<Line> getLines() { return Collections.unmodifiableList(lines); }
    }

    private final List<Line> general = new ArrayList<Line>();
    private final List<Module> modules = new ArrayList<Module>();
    private final List<String> unchanged = new ArrayList<String>();
    private boolean incomplete;
    private boolean risky;

    private ChangeEffect() {
    }

    /**
     * Fasst eine Simulation zusammen.
     *
     * @param module Modul, von dem die Aktion ausgeht; es steht vorn und auch dann da, wenn sich nichts ändert
     * @param ga     das Artifact, um das es geht, als {@code groupId:artifactId}
     */
    public static ChangeEffect of(PomSimulation.Result result, PomFile module, String ga) {
        ChangeEffect effect = new ChangeEffect();
        for (PlanProblem problem : result.getPlanProblems()) {
            effect.general.add(new Line(Kind.RISK, problem.getReason()));
            effect.risky = true;
        }
        for (Step step : result.getSteps()) {
            if (step.getReason() != null) {
                effect.general.add(new Line(Kind.PLACE, Texts.t("effect.place", step.getDescription(), place(step), step.getReason())));
            }
        }
        if (result.getSteps().isEmpty() && !result.getProblems().isEmpty()) {
            return effect;   // nichts ließ sich anwenden; „ändert sich nichts“ je Modul sagte nichts Neues
        }
        ModuleResult own = result.module(module);
        if (own != null) {
            effect.add(own, ga, result.request());
        }
        for (ModuleResult m : result.getModules()) {
            if (m == own || !m.isTouched()) {
                continue;
            }
            if (m.isUnchanged() && !hasGaps(m)) {
                effect.unchanged.add(m.getName());
            } else {
                effect.add(m, ga, null);
            }
        }
        if (effect.modules.isEmpty() && effect.unchanged.isEmpty() && effect.general.isEmpty()) {
            effect.general.add(new Line(Kind.RESULT, Texts.t("effect.no.module")));
        }
        return effect;
    }

    /** Was für die Änderung als Ganzes gilt, z. B. dass sich ein Schritt nicht anwenden ließ. */
    public List<Line> getGeneral() { return Collections.unmodifiableList(general); }

    /** Module, in denen sich etwas ändert oder das Ergebnis unvollständig ist; das auslösende steht vorn. */
    public List<Module> getModules() { return Collections.unmodifiableList(modules); }

    /** Satz über die Module, die die geänderte POM auch lesen, sich aber nicht ändern; {@code null}, wenn es keine gibt. */
    public String getUnchanged() {
        return unchanged.isEmpty() ? null : Texts.t("effect.unchanged.modules", UpgradeSimulator.join(unchanged, ", "));
    }

    /** Dem Ergebnis fehlen POMs, oder ein Baum war zu groß. */
    public boolean isIncomplete() { return incomplete; }

    /** Ein riskanter Konflikt entsteht oder verschärft sich, oder ein Schritt ließ sich nicht anwenden. */
    public boolean isRisky() { return risky; }

    /** @param request Version, die in diesem Modul gelten soll; {@code null}, wenn hier keine gewünscht ist */
    private void add(ModuleResult m, String ga, UpgradeSimulator.Request request) {
        List<Line> lines = new ArrayList<Line>();
        if (m.isUnchanged() && !m.isIncomplete()) {   // bei neuen Lücken meldet der Vergleich nicht alles
            lines.add(new Line(Kind.RESULT, Texts.t("effect.nothing")));
        }
        int colon = ga.indexOf(':');
        boolean arrives = request == null || PomSimulation.arrives(m, request);
        if (arrives || !m.isIncomplete()) {
            addTarget(lines, m, ga.substring(0, colon), ga.substring(colon + 1));
        } else {   // die Version im Baum käme nur daher, dass eine POM fehlt
            lines.add(new Line(Kind.RESULT, Texts.t("effect.open", ga, request.getVersion())));
        }
        if (!arrives && !m.isIncomplete()) {
            lines.add(new Line(Kind.RISK, Texts.t("effect.not.arriving", request.getVersion(), ga)));
            risky = true;
        }
        for (Delta d : m.getDeltas()) {
            if (!ga.equals(d.ga()) || d.getKind() == UpgradeSimulator.Kind.ADDED || d.getKind() == UpgradeSimulator.Kind.SCOPE) {
                lines.add(new Line(Kind.CHANGE, d.message()));
            }
        }
        for (Line below : belowRequested(m, ga)) {
            lines.add(below);
            risky |= below.kind == Kind.RISK;
        }
        for (Risk r : m.getRisks()) {
            lines.add(new Line(Kind.RISK, r.describe()));
            risky = true;
        }
        for (Risk r : m.getRemaining()) {
            lines.add(new Line(Kind.REMAINING, r.describe()));
        }
        if (!m.getGaps().isEmpty()) {
            lines.add(new Line(Kind.GAP, Texts.t("effect.incomplete", m.getGaps().size(), named(m.getGaps()))));
        }
        if (m.isTruncated()) {
            lines.add(new Line(Kind.GAP, Texts.t("effect.truncated")));
        }
        incomplete |= hasGaps(m);
        if (m.getDeviation() != null) {
            lines.add(new Line(Kind.GAP, m.getDeviation()));
        }
        modules.add(new Module(m.getName(), lines));
    }

    /** Je Variante (Typ, Classifier) des Artifacts ein Satz; direkt aus den Bäumen, damit auch „bleibt“ dasteht. */
    private static void addTarget(List<Line> lines, ModuleResult m, String groupId, String artifactId) {
        Map<String, DepNode> after = variants(m.getAfter(), groupId, artifactId);
        for (Map.Entry<String, DepNode> e : variants(m.getBefore(), groupId, artifactId).entrySet()) {
            DepNode old = e.getValue();
            DepNode now = after.get(e.getKey());
            String text;
            if (now == null) {
                text = Texts.t("effect.removed", e.getKey() + ":" + version(old));
            } else if (version(old).equals(version(now))) {
                text = Texts.t("effect.stays", e.getKey(), version(now), via(now));
            } else {
                text = Texts.t("effect.version", e.getKey(), version(old), version(now), via(now));
            }
            lines.add(new Line(Kind.RESULT, text));
        }
    }

    /**
     * Stellen, an denen das {@code dependencyManagement} das Artifact nach der Änderung unter die verlangte Version
     * drückt. Im Baum fallen sie nicht auf: Dort steht nur die verwaltete Version, kein Konflikt. Gab es dieselbe
     * Stelle schon, zählt sie wie bei {@link Risk}.
     */
    private static List<Line> belowRequested(ModuleResult m, String ga) {
        int colon = ga.indexOf(':');
        List<DepNode> below = new ArrayList<DepNode>();
        for (DepNode n : m.getAfter().findAll(ga.substring(0, colon), ga.substring(colon + 1))) {
            String wanted = n.getPremanagedVersion();
            String used = DisplacedVersions.effective(n);
            // Konflikte, die der Baum zeigt, stehen schon unter den riskanten
            if (wanted != null && used != null && n.depth() > 1 && MavenVersion.compare(wanted, used) > 0
                    && !UpgradeSimulator.isLoser(n)) {
                below.add(n);
            }
        }
        DisplacedVersions before = DisplacedVersions.of(m.getBefore());
        List<Line> out = new ArrayList<Line>();
        for (DepNode n : DisplacedVersions.highest(below)) {
            DisplacedVersions.Change change = before.change(n);
            if (change == DisplacedVersions.Change.NONE) {
                continue;
            }
            boolean remains = change == DisplacedVersions.Change.REMAINS;
            out.add(new Line(remains ? Kind.REMAINING : Kind.RISK, Texts.t(remains ? "effect.below.remains" : "effect.below",
                    ga, DisplacedVersions.effective(n), n.getParent().gav(), n.getPremanagedVersion())));
        }
        return out;
    }

    /** {@code modul/pom.xml:12}; bei vielen gleichnamigen POMs braucht es das Verzeichnis. */
    private static String place(Step step) {
        Path file = Paths.get(step.getFile());
        Path dir = file.getParent() == null ? null : file.getParent().getFileName();
        return (dir == null ? "" : dir + "/") + file.getFileName() + (step.getLine() > 0 ? ":" + step.getLine() : "");
    }

    private static Map<String, DepNode> variants(DepNode root, String groupId, String artifactId) {
        Map<String, DepNode> out = new LinkedHashMap<String, DepNode>();
        for (DepNode n : UpgradeSimulator.included(root).values()) {
            if (groupId.equals(n.getGroupId()) && artifactId.equals(n.getArtifactId())) {
                String classifier = n.getClassifier() == null || n.getClassifier().isEmpty() ? "" : ":" + n.getClassifier();
                out.put(n.ga() + classifier + ("jar".equals(n.getType()) ? "" : " (" + n.getType() + ")"), n);
            }
        }
        return out;
    }

    private static String version(DepNode n) {
        return n.getVersion() == null ? "?" : n.getVersion();
    }

    private static String via(DepNode n) {
        return n.depth() <= 1 ? Texts.t("upgrade.direct") : Texts.t("upgrade.via", n.pathText());
    }

    private static boolean hasGaps(ModuleResult m) {
        return !m.getGaps().isEmpty() || m.isTruncated();
    }

    private static String named(List<String> all) {
        if (all.size() <= MAX_NAMED) {
            return UpgradeSimulator.join(all, ", ");
        }
        return Texts.t("effect.more", UpgradeSimulator.join(all.subList(0, MAX_NAMED), ", "), all.size() - MAX_NAMED);
    }
}
