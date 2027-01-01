package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.Texts;
import io.github.bitshiftdev.mavendetective.core.base.MavenVersion;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Modul A6 – Upgrade-Simulator: „Was passiert, wenn ich X auf Version Y hebe?“ – bevor die POM
 * geändert wird.
 *
 * <p>Ablauf: Zuerst wird die Stelle gesucht, die die Version heute festlegt (direkte Angabe,
 * {@code dependencyManagement}, Property, BOM-Import, Parent; sonst ein neuer Eintrag im
 * {@code dependencyManagement} der obersten Projekt-POM). Diese Änderungen werden nur im Speicher
 * auf die POM-Texte angewendet ({@link PomEditor}, derselbe Weg wie beim späteren Übernehmen). Dann
 * baut der {@link DependencyResolver} für jedes Modul den Baum einmal mit den alten und einmal mit
 * den neuen POMs, und der Unterschied wird je Modul gezeigt: neue, wegfallende, gehobene und
 * gesenkte Artifacts, geänderte Scopes und Konflikte, bei denen eine verlangte höhere Version
 * verliert, getrennt nach neuen und solchen, die es schon gab. Geht nie ins Netz – fehlen POMs der
 * neuen Version lokal, sagt das Ergebnis welche
 * ({@link PomFetcher} lädt sie auf ausdrücklichen Wunsch).
 */
public final class UpgradeSimulator {


    /** Was gehoben werden soll. */
    public static final class Request {
        private final String groupId;
        private final String artifactId;
        private final String property;
        private final String version;
        private final boolean pin;

        private Request(String groupId, String artifactId, String property, String version, boolean pin) {
            this.groupId = groupId;
            this.artifactId = artifactId;
            this.property = property;
            this.version = version;
            this.pin = pin;
        }

        /** Artifact, BOM oder Parent {@code groupId:artifactId} auf {@code version}. */
        public static Request artifact(String groupId, String artifactId, String version) {
            return new Request(groupId, artifactId, null, version, false);
        }

        /** Property {@code name} auf {@code value} – z. B. {@code jackson-bom.version} bei Spring Boot. */
        public static Request property(String name, String value) {
            return new Request(null, null, name, value, false);
        }

        /**
         * {@code groupId:artifactId:version} oder {@code property=wert}.
         *
         * @throws IllegalArgumentException bei anderem Format
         */
        public static Request parse(String spec) {
            String s = spec == null ? "" : spec.trim();
            int eq = s.indexOf('=');
            if (eq > 0 && eq < s.length() - 1) {
                String name = s.substring(0, eq).trim();
                if (name.startsWith("${") && name.endsWith("}")) {
                    name = name.substring(2, name.length() - 1);
                }
                return property(name, s.substring(eq + 1).trim());
            }
            String[] p = s.split(":");
            if (p.length != 3 || p[0].isEmpty() || p[1].isEmpty() || p[2].isEmpty()) {
                throw new IllegalArgumentException(Texts.t("upgrade.request.invalid", spec));
            }
            return artifact(p[0], p[1], p[2]);
        }

        /** Statt an der bisherigen Stelle immer im {@code dependencyManagement} der obersten Projekt-POM festlegen. */
        public Request pinned() {
            return new Request(groupId, artifactId, property, version, true);
        }

        public String getGroupId() { return groupId; }
        public String getArtifactId() { return artifactId; }
        /** Name der Property oder {@code null}. */
        public String getProperty() { return property; }
        public String getVersion() { return version; }
        public boolean isPin() { return pin; }
        public boolean isProperty() { return property != null; }

        public String ga() {
            return groupId + ":" + artifactId;
        }

        /** {@code g:a} bzw. {@code ${property}}. */
        public String label() {
            return isProperty() ? "${" + property + "}" : ga();
        }
    }

    /** Was gehoben wird: ein Artifact, ein importiertes BOM, ein Parent oder eine Property. */
    public enum Target { ARTIFACT, BOM, PARENT, PROPERTY }

    /** Eine geplante Änderung an einer POM – als Quick-Fix, damit IDE und CLI sie genauso anwenden. */
    public static final class Step {
        private final FixAction fix;
        private final String file;
        private String reason;
        private String description;
        private int line = -1;

        Step(FixAction fix, String reason) {
            this.fix = fix;
            this.file = fix.param("file");
            this.reason = reason;
            this.description = fix.getLabel();
        }

        public FixAction getFix() { return fix; }
        public String getFile() { return file; }
        /** Was die Änderung tut (aus dem {@link PomEditor.Edit}), sonst das Label des Fixes. */
        public String getDescription() { return description; }
        /** Warum gerade diese Stelle. */
        public String getReason() { return reason; }
        /** Zeile in der heutigen Datei, an der geändert wird (bei neuen Einträgen die Einfügestelle); -1 = unbekannt. */
        public int getLine() { return line; }

        /** Ersetzt die Begründung, wenn erst die Simulation zeigt, warum es diese Stelle sein muss. */
        void because(String why) {
            reason = why;
        }

        /** Nach dem Anwenden im Speicher: Satz und Zeile aus dem {@link PomEditor.Edit}. */
        void applied(String done, int at) {
            description = done;
            line = at;
        }

        String key() {
            return file + "|" + fix.getType() + "|" + fix.param("property") + "|" + fix.param("section") + "|" + fix.param("artifact");
        }
    }

    /** Art einer Änderung im Baum. */
    public enum Kind { ADDED, REMOVED, UPGRADED, DOWNGRADED, SCOPE }

    /** Ein Artifact, das sich im Classpath eines Moduls ändert. */
    public static final class Delta {
        private final Kind kind;
        private final DepNode before;
        private final DepNode after;

        Delta(Kind kind, DepNode before, DepNode after) {
            this.kind = kind;
            this.before = before;
            this.after = after;
        }

        public Kind getKind() { return kind; }
        /** Knoten im alten Baum; {@code null} bei {@link Kind#ADDED}. */
        public DepNode getBefore() { return before; }
        /** Knoten im neuen Baum; {@code null} bei {@link Kind#REMOVED}. */
        public DepNode getAfter() { return after; }

        private DepNode any() {
            return after != null ? after : before;
        }

        public String getGroupId() { return any().getGroupId(); }
        public String getArtifactId() { return any().getArtifactId(); }
        public String ga() { return any().ga(); }
        public String getClassifier() { return any().getClassifier(); }

        public String label() {
            DepNode n = any();
            return n.ga() + (n.getClassifier() == null ? "" : ":" + n.getClassifier()) + ("jar".equals(n.getType()) ? "" : " (" + n.getType() + ")");
        }

        public String getBeforeVersion() { return before == null ? null : before.getVersion(); }
        public String getAfterVersion() { return after == null ? null : after.getVersion(); }

        /** Ein Satz: was sich ändert und über welchen Pfad. */
        public String message() {
            switch (kind) {
                case ADDED:
                    return Texts.t("upgrade.delta.added", label() + ":" + after.getVersion() + scopeNote(after), after.pathText());
                case REMOVED:
                    return Texts.t("upgrade.delta.removed", label() + ":" + before.getVersion() + scopeNote(before), before.pathText());
                case UPGRADED:
                    return label() + " " + before.getVersion() + " → " + after.getVersion() + via(after);
                case DOWNGRADED:
                    return Texts.t("upgrade.delta.downgraded", label(), before.getVersion(), after.getVersion()) + via(after);
                default:
                    return Texts.t("upgrade.delta.scope", label() + ":" + after.getVersion(), before.getScope(), after.getScope()) + via(after);
            }
        }

        private static String scopeNote(DepNode n) {
            return n.getScope() == null || "compile".equals(n.getScope()) ? "" : " (" + n.getScope() + ")";
        }

        private static String via(DepNode n) {
            return n.depth() <= 1 ? " (" + Texts.t("upgrade.direct") + ")" : " " + Texts.t("upgrade.via", n.pathText());
        }
    }

    /** Ein Konflikt: Ein Artifact verlangt eine höhere Version, als im Classpath landet. */
    public static final class Risk {
        private final DepNode loser;
        private final DisplacedVersions.Change change;
        /** Derselbe Konflikt vor der Änderung; {@code null} bei einem neuen. */
        private final DisplacedVersions.Displaced previous;

        private Risk(DepNode loser, DisplacedVersions.Change change, DisplacedVersions.Displaced previous) {
            this.loser = loser;
            this.change = change;
            this.previous = previous;
        }

        public String ga() { return loser.ga(); }
        /** Version, die verlangt wird (und verliert). */
        public String getWanted() { return DisplacedVersions.requested(loser); }
        /** Version, die gewinnt. */
        public String getChosen() { return loser.getRelatedVersion(); }
        /** War die Version, die dieser Verlangende will, vorher nicht verdrängt? Ohne Vergleich ({@link #risks}) immer. */
        public boolean isNew() { return change == DisplacedVersions.Change.NEW; }
        /** Bestand der Konflikt schon, und ist er durch die Änderung nicht schlimmer geworden? */
        public boolean isRemaining() { return change == DisplacedVersions.Change.REMAINS; }
        /** Wer die höhere Version verlangt ({@code g:a:v}). */
        public String getRequester() { return loser.getParent() == null ? "?" : loser.getParent().gav(); }
        public String getPath() { return loser.pathText(); }
        /** Direkte Dependency des Moduls, über die der Verlierer kommt ({@code g:a}). */
        public String getDirect() {
            List<DepNode> path = loser.path();
            return path.isEmpty() ? ga() : path.get(0).ga();
        }

        public String message() {
            return Texts.t("upgrade.risk", ga(), getRequester(), getWanted(), getChosen());
        }

        /** Wie {@link #message()}, davor, was die Änderung an dem Konflikt bewirkt: neu, verschärft oder bleibt. */
        public String describe() {
            if (isNew()) {
                return Texts.t("upgrade.risk.new", message());
            }
            return isRemaining() ? Texts.t("upgrade.risk.remains", message())
                    : Texts.t("upgrade.risk.worse", message(), previous.requested, previous.effective);
        }
    }

    /** Ergebnis für ein Modul. */
    public static final class ModuleResult {
        private final PomFile module;
        private final DepNode before;
        private final DepNode after;
        private final List<Delta> deltas = new ArrayList<Delta>();
        private final List<Risk> risks = new ArrayList<Risk>();
        private final List<Risk> remaining = new ArrayList<Risk>();
        private final List<String> missing = new ArrayList<String>();
        private final List<String> gaps;
        private final boolean truncated;
        private final boolean touched;
        private String targetBefore;
        private String targetAfter;
        private String note;
        private final String deviation;

        ModuleResult(PomFile module, DependencyResolver.Tree before, DependencyResolver.Tree after, DepNode real) {
            this.module = module;
            this.before = before.getRoot();
            this.after = after.getRoot();
            this.gaps = after.getMissing();
            this.truncated = before.isTruncated() || after.isTruncated();
            this.touched = before != after;
            this.deviation = real == null ? null : deviation(real, this.before);
            for (String miss : gaps) {
                if (!before.getMissing().contains(miss)) {
                    missing.add(miss);
                }
            }
            diff(this);
        }

        public PomFile getModule() { return module; }
        public String getName() { return module.getArtifactId(); }
        /** Simulierter Baum mit den POMs von heute. */
        public DepNode getBefore() { return before; }
        /** Simulierter Baum nach der Änderung. */
        public DepNode getAfter() { return after; }
        public List<Delta> getDeltas() { return Collections.unmodifiableList(deltas); }
        /** Konflikte, die durch die Änderung entstehen oder sich verschärfen: Die geltende Version sinkt, oder die verlangte steigt. */
        public List<Risk> getRisks() { return Collections.unmodifiableList(risks); }
        /** Konflikte von heute, bei denen sich die Versionen nähern, die geltende aber noch nicht reicht. */
        public List<Risk> getRemaining() { return Collections.unmodifiableList(remaining); }

        /** So viele von {@link #getRisks()} gab es vorher nicht. */
        public int countNewRisks() {
            int n = 0;
            for (Risk r : risks) {
                if (r.isNew()) {
                    n++;
                }
            }
            return n;
        }
        /** Was für den neuen Baum lokal fehlt (und vorher nicht fehlte). */
        public List<String> getMissing() { return Collections.unmodifiableList(missing); }
        /** Alles, was für den neuen Baum lokal fehlt, auch was heute schon fehlt. */
        public List<String> getGaps() { return gaps; }
        /** Einer der Bäume ist zu groß und deshalb nicht ganz verfolgt. */
        public boolean isTruncated() { return truncated; }
        /** Liest dieses Modul eine der geänderten POMs, auch wenn sich dadurch nichts ändert? */
        public boolean isTouched() { return touched; }
        /** Version des gehobenen Artifacts vorher/nachher im Classpath (nur bei Artifacts), sonst {@code null}. */
        public String getTargetBefore() { return targetBefore; }
        public String getTargetAfter() { return targetAfter; }
        /** Warum die gewünschte Version hier nicht ankommt, sonst {@code null}. */
        public String getNote() { return note; }
        /** Hinweis, wenn die Simulation vom echten Baum (IDE/{@code dependency:tree}) abweicht, sonst {@code null}. */
        public String getDeviation() { return deviation; }

        public boolean isUnchanged() {
            return deltas.isEmpty() && risks.isEmpty();
        }

        /**
         * Dem neuen Baum fehlen POMs: Gesenkte, entfernte Artifacts und neue Konflikte werden dann nicht
         * gemeldet (sie können von der Lücke kommen), nur was steigt oder dazukommt.
         */
        public boolean isIncomplete() {
            return !missing.isEmpty();
        }

        public int count(Kind kind) {
            int n = 0;
            for (Delta d : deltas) {
                if (d.kind == kind) {
                    n++;
                }
            }
            return n;
        }
    }

    /** Gesamtergebnis. */
    public static final class Result {
        private final Request request;
        Target target = Target.ARTIFACT;
        private final List<Step> steps = new ArrayList<Step>();
        private final List<ModuleResult> modules = new ArrayList<ModuleResult>();
        final List<PlanProblem> problems = new ArrayList<PlanProblem>();
        private final Set<String> missing = new LinkedHashSet<String>();
        private final Set<String> currentVersions = new LinkedHashSet<String>();

        Result(Request request) {
            this.request = request;
        }

        public Request getRequest() { return request; }
        public Target getTarget() { return target; }
        /** Die Änderungen an den POMs – noch nicht angewendet. */
        public List<Step> getSteps() { return Collections.unmodifiableList(steps); }
        public List<ModuleResult> getModules() { return Collections.unmodifiableList(modules); }
        /** Was sich nicht planen oder anwenden ließ. */
        public List<String> getProblems() { return PlanProblem.texts(problems); }
        /** Wie {@link #getProblems()}, mit der Stelle in der POM. */
        public List<PlanProblem> getPlanProblems() { return Collections.unmodifiableList(problems); }
        /** Was für den neuen Baum lokal fehlt (Koordinaten zuerst); leer = Simulation vollständig. */
        public List<String> getMissing() { return new ArrayList<String>(missing); }
        /**
         * Heutige Version(en), aufsteigend nach {@link MavenVersion#ORDER} – bei Artifacts aus den Bäumen, sonst aus der
         * geänderten Stelle. Die Reihenfolge der Module spielt keine Rolle.
         */
        public List<String> getCurrentVersions() {
            List<String> out = new ArrayList<String>(currentVersions);
            Collections.sort(out);   // gleichwertige wie 1 und 1.0: feste Reihenfolge
            Collections.sort(out, MavenVersion.ORDER);
            return out;
        }

        public boolean isComplete() {
            return missing.isEmpty();
        }

        /** Quick-Fixes für „Übernehmen“. */
        public List<FixAction> fixes() {
            List<FixAction> out = new ArrayList<FixAction>();
            for (Step s : steps) {
                out.add(s.fix);
            }
            return out;
        }

        public List<ModuleResult> changed() {
            List<ModuleResult> out = new ArrayList<ModuleResult>();
            for (ModuleResult m : modules) {
                if (!m.isUnchanged()) {
                    out.add(m);
                }
            }
            return out;
        }

        /** Gesenkte Versionen, neue oder verschärfte Konflikte – Grund für Exit-Code 3. */
        public boolean hasRisks() {
            for (ModuleResult m : modules) {
                if (!m.risks.isEmpty() || m.count(Kind.DOWNGRADED) > 0) {
                    return true;
                }
            }
            return false;
        }

        public String headline() {
            return UpgradeReport.headline(this);
        }

        /** Konsolenausgabe; ohne {@code all} Module ohne Änderung nur als Liste. */
        public List<String> lines(boolean all) {
            return UpgradeReport.lines(this, all);
        }

        /** Markdown für Ticket oder Review. */
        public String markdown(boolean all) {
            return UpgradeReport.markdown(this, all);
        }
    }

    private UpgradeSimulator() {
    }

    /**
     * Simuliert das Upgrade über alle Module.
     *
     * @param locator   Locator für die POMs von heute
     * @param poms      POMs des Projekts (Reactor)
     * @param realTrees echte Bäume je {@code groupId:artifactId} (IDE oder {@code dependency:tree}); nur für den
     *                  Hinweis, wo die Simulation schon heute abweicht – darf leer sein
     */
    public static Result simulate(PomLocator locator, List<PomFile> poms, Request request, Map<String, DepNode> realTrees,
                                  Cancellation cancellation) {
        Cancellation cancel = cancellation == null ? Cancellation.NONE : cancellation;
        Result result = new Result(request);
        Set<Path> projectFiles = new HashSet<Path>();
        for (PomFile p : poms) {
            projectFiles.add(p.getFile());
        }
        PomSimulation simulation = new PomSimulation(locator, poms, realTrees, cancel);
        Map<String, Step> steps = new LinkedHashMap<String, Step>();
        new UpgradePlanner(locator, poms, projectFiles, request, simulation.before(), result, steps).plan();

        PomSimulation.Result simulated = simulation.applySteps(steps.values());
        result.steps.addAll(simulated.getSteps());
        result.problems.addAll(simulated.getPlanProblems());
        if (result.steps.isEmpty() && !steps.isEmpty() && result.problems.isEmpty()) {
            result.problems.add(PlanProblem.of(Texts.t("upgrade.up.to.date", request.label(), request.version)));
        }
        for (ModuleResult m : simulated.getModules()) {
            result.missing.addAll(m.missing);
            if (!request.isProperty()) {
                describeTarget(result, m, simulated.after());
            }
            result.modules.add(m);
        }
        if (result.target != Target.ARTIFACT || result.currentVersions.isEmpty()) {
            for (Step s : result.steps) {
                String c = s.fix.param("current");
                if (c != null) {
                    result.currentVersions.add(c);
                }
            }
        }
        return result;
    }

    /** Version des gehobenen Artifacts vorher und nachher, und warum die gewünschte hier nicht ankommt. */
    private static void describeTarget(Result result, ModuleResult m, PomLocator after) {
        Request request = result.request;
        DepNode old = m.before.findIncluded(request.groupId, request.artifactId);
        DepNode now = m.after.findIncluded(request.groupId, request.artifactId);
        m.targetBefore = old == null ? null : old.getVersion();
        m.targetAfter = now == null ? null : now.getVersion();
        if (m.targetBefore != null) {
            result.currentVersions.add(m.targetBefore);
        }
        if (result.target == Target.ARTIFACT && now != null && !request.version.equals(now.getVersion())) {
            VersionExplanation x = new VersionExplainer(after, null)
                    .explain(after.load(m.module.getFile()), request.groupId, request.artifactId, m.after);
            m.note = Texts.t("upgrade.note.stays", request.ga(), now.getVersion(), x.getSummary());
        }
    }

    /**
     * Vergleicht die Classpath-Knoten (INCLUDED) beider Bäume.
     *
     * <p>Fehlen dem neuen Baum POMs ({@link ModuleResult#isIncomplete()}), fehlen ihm auch deren Management und
     * Kinder: Versionen werden unbekannt ({@code null}), Kinder verschwinden, ohne BOM gewinnt eine ältere
     * transitive Version. Solche Lücken sind keine Downgrades – deshalb meldet ein unvollständiges Modul nur, was
     * steigt oder dazukommt; gesenkte, entfernte und neue Konflikte erst, wenn die POMs da sind.
     */
    private static void diff(ModuleResult m) {
        boolean incomplete = m.isIncomplete();
        Map<String, DepNode> b = included(m.before);
        Map<String, DepNode> a = included(m.after);
        for (Map.Entry<String, DepNode> e : a.entrySet()) {
            DepNode old = b.get(e.getKey());
            DepNode now = e.getValue();
            if (old == null) {
                if (now.getVersion() != null) {
                    m.deltas.add(new Delta(Kind.ADDED, null, now));
                }
            } else if (!same(old.getVersion(), now.getVersion())) {
                if (old.getVersion() == null || now.getVersion() == null) {
                    continue;   // Version unbekannt (POM fehlt) – steht unter „fehlt“, ist kein Downgrade
                }
                boolean down = MavenVersion.compare(now.getVersion(), old.getVersion()) < 0;
                if (!down || !incomplete) {
                    m.deltas.add(new Delta(down ? Kind.DOWNGRADED : Kind.UPGRADED, old, now));
                }
            } else if (!same(old.getScope(), now.getScope())) {
                m.deltas.add(new Delta(Kind.SCOPE, old, now));
            }
        }
        if (incomplete) {
            return;
        }
        for (Map.Entry<String, DepNode> e : b.entrySet()) {
            if (!a.containsKey(e.getKey())) {
                m.deltas.add(new Delta(Kind.REMOVED, e.getValue(), null));
            }
        }
        DisplacedVersions displaced = DisplacedVersions.of(m.before);
        for (DepNode loser : DisplacedVersions.highest(losers(m.after))) {
            Risk r = new Risk(loser, displaced.change(loser), displaced.get(loser));
            if (r.isRemaining()) {
                m.remaining.add(r);
            } else if (r.change != DisplacedVersions.Change.NONE) {
                m.risks.add(r);
            }
        }
    }

    /** Knoten im Classpath in Breitensuche, je Schlüssel der erste. */
    static Map<String, DepNode> included(DepNode root) {
        Map<String, DepNode> out = new LinkedHashMap<String, DepNode>();
        List<DepNode> level = new ArrayList<DepNode>(root.getChildren());
        for (int guard = 0; !level.isEmpty() && guard < 100; guard++) {
            List<DepNode> next = new ArrayList<DepNode>();
            for (DepNode n : level) {
                if (n.getState() != DepNode.State.INCLUDED) {
                    continue;
                }
                String key = n.ga() + ":" + n.getType() + ":" + (n.getClassifier() == null ? "" : n.getClassifier());
                if (!out.containsKey(key)) {
                    out.put(key, n);
                }
                next.addAll(n.getChildren());
            }
            level = next;
        }
        return out;
    }

    /**
     * Verdrängte Knoten, die eine höhere Version wollten als die, die gewonnen hat – im heutigen Baum
     * eines Moduls die Kandidaten für {@code NoSuchMethodError} (Gutter-Icon in der IDE).
     */
    public static List<Risk> risks(DepNode root) {
        List<Risk> out = new ArrayList<Risk>();
        for (DepNode loser : losers(root)) {
            out.add(new Risk(loser, DisplacedVersions.Change.NEW, null));
        }
        return out;
    }

    private static List<DepNode> losers(DepNode root) {
        List<DepNode> out = new ArrayList<DepNode>();
        List<DepNode> level = new ArrayList<DepNode>(root.getChildren());
        for (int guard = 0; !level.isEmpty() && guard < 100; guard++) {
            List<DepNode> next = new ArrayList<DepNode>();
            for (DepNode n : level) {
                if (isLoser(n)) {
                    out.add(n);
                }
                next.addAll(n.getChildren());
            }
            level = next;
        }
        return out;
    }

    /** Zeigt der Baum hier einen Konflikt, den die niedrigere Version gewonnen hat? */
    static boolean isLoser(DepNode n) {
        return n.getState() == DepNode.State.CONFLICT && n.getRelatedVersion() != null && n.getVersion() != null
                && MavenVersion.compare(n.getVersion(), n.getRelatedVersion()) > 0;
    }

    /** Wie weit weicht der simulierte heutige Baum vom echten ab? {@code null} = gar nicht. */
    private static String deviation(DepNode real, DepNode simulated) {
        Map<String, DepNode> r = included(real);
        Map<String, DepNode> s = included(simulated);
        List<String> examples = new ArrayList<String>();
        int n = 0;
        Set<String> keys = new LinkedHashSet<String>(r.keySet());
        keys.addAll(s.keySet());
        for (String k : keys) {
            DepNode x = r.get(k);
            DepNode y = s.get(k);
            if (x != null && y != null && same(x.getVersion(), y.getVersion())) {
                continue;
            }
            n++;
            if (examples.size() < 3) {
                DepNode any = x != null ? x : y;
                examples.add(Texts.t("upgrade.deviation.example", any.ga(), x == null ? "–" : x.getVersion(), y == null ? "–" : y.getVersion()));
            }
        }
        if (n == 0) {
            return null;
        }
        return Texts.t("upgrade.deviation", n, join(examples, "; "));
    }

    private static boolean same(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }


    /**
     * Versionen von {@code groupId:artifactId}, deren POM im lokalen Repository liegt – absteigend.
     * Für die Auswahl in der IDE; was nicht lokal liegt, kann {@link PomFetcher} holen.
     */
    public static List<String> localVersions(Path repository, String groupId, String artifactId) {
        List<String> out = new ArrayList<String>();
        if (repository == null || groupId == null || artifactId == null) {
            return out;
        }
        Path dir = repository;
        for (String s : groupId.split("\\.")) {
            dir = dir.resolve(s);
        }
        dir = dir.resolve(artifactId);
        if (!Files.isDirectory(dir)) {
            return out;
        }
        java.nio.file.DirectoryStream<Path> ds = null;
        try {
            ds = Files.newDirectoryStream(dir);
            for (Path v : ds) {
                String name = String.valueOf(v.getFileName());
                if (Files.isRegularFile(v.resolve(artifactId + "-" + name + ".pom"))) {
                    out.add(name);
                }
            }
        } catch (IOException e) {
            return out;
        } finally {
            if (ds != null) {
                try {
                    ds.close();
                } catch (IOException ignored) {
                    // egal
                }
            }
        }
        Collections.sort(out, Collections.reverseOrder(MavenVersion.ORDER));
        return out;
    }

    static String join(List<String> parts, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) {
                sb.append(sep);
            }
            sb.append(p);
        }
        return sb.toString();
    }

}
