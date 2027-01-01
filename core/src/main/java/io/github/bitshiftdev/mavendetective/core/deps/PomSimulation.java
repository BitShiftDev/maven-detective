package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.Texts;
import io.github.bitshiftdev.mavendetective.core.base.MavenVersion;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator.ModuleResult;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator.Step;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.io.TextFile;
import io.github.bitshiftdev.mavendetective.core.pom.EffectiveModel;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Wendet POM-Änderungen ({@link FixAction}) nur im Speicher an und vergleicht je Modul den Baum vorher und nachher.
 *
 * <p>Beide Bäume baut der {@link DependencyResolver}: So kommt jeder Unterschied von der Änderung und keiner davon, dass
 * zwei Verfahren verschieden rechnen. Die Änderungen macht der {@link PomEditor}, also derselbe Code wie beim Schreiben.
 * Geht nie ins Netz; fehlende POMs stehen im Ergebnis. Die Bäume von heute entstehen einmal und gelten für beliebig viele
 * Aufrufe von {@link #apply(List)}. Nicht thread-sicher.
 */
public final class PomSimulation {

    /** Ergebnis einer Simulation. */
    public static final class Result {
        private final List<Step> steps = new ArrayList<Step>();
        private final List<ModuleResult> modules = new ArrayList<ModuleResult>();
        private final List<PlanProblem> problems = new ArrayList<PlanProblem>();
        private final Map<Path, String> texts = new LinkedHashMap<Path, String>();
        private PomLocator after;
        private UpgradeSimulator.Request request;

        private Result() {
        }

        /** Die Änderungen, die etwas bewirken, in der Reihenfolge der Dateien. */
        public List<Step> getSteps() { return Collections.unmodifiableList(steps); }
        /** Alle Module; ohne {@link #getProblems() Problem} beim Lesen der neuen Texte nie leer. */
        public List<ModuleResult> getModules() { return Collections.unmodifiableList(modules); }
        /** Was sich nicht anwenden ließ. */
        public List<String> getProblems() { return PlanProblem.texts(problems); }
        /** Wie {@link #getProblems()}, mit der Stelle in der POM. */
        public List<PlanProblem> getPlanProblems() { return Collections.unmodifiableList(problems); }
        /** Neuer Text je geänderter POM. */
        public Map<Path, String> getTexts() { return Collections.unmodifiableMap(texts); }

        /** Sieht die POMs nach der Änderung; {@code null}, wenn sich die neuen Texte nicht lesen ließen. */
        PomLocator after() { return after; }

        /** Die Version, die gelten soll; {@code null}, wenn die Simulation keine festlegt. */
        UpgradeSimulator.Request request() { return request; }

        /** Ergebnis für das Modul; {@code null}, wenn es nicht zu den simulierten gehört. */
        public ModuleResult module(PomFile module) {
            for (ModuleResult m : modules) {
                if (m.getModule().getFile().equals(module.getFile())) {
                    return m;
                }
            }
            return null;
        }
    }

    private final PomLocator locator;
    private final List<PomFile> poms;
    private final Map<String, DepNode> realTrees;
    private final Cancellation cancel;
    private final Map<Path, DependencyResolver.Tree> before = new LinkedHashMap<Path, DependencyResolver.Tree>();
    /** Je Modul die POMs, die seine Auflösung gelesen hat: Nur wer eine geänderte sieht, wird neu aufgelöst. */
    private final Map<Path, Set<Path>> touched = new HashMap<Path, Set<Path>>();

    /**
     * Löst alle Module auf, wie sie heute sind.
     *
     * @param locator   Locator für die POMs von heute
     * @param poms      POMs des Projekts (Reactor)
     * @param realTrees echte Bäume je {@code groupId:artifactId} (IDE oder {@code dependency:tree}), nur für den
     *                  Hinweis, wo die Simulation schon heute abweicht; darf leer oder {@code null} sein
     */
    public PomSimulation(PomLocator locator, List<PomFile> poms, Map<String, DepNode> realTrees, Cancellation cancellation) {
        this.locator = locator;
        this.poms = poms;
        this.realTrees = realTrees == null ? Collections.<String, DepNode>emptyMap() : realTrees;
        this.cancel = cancellation == null ? Cancellation.NONE : cancellation;
        for (PomFile p : poms) {
            cancel.check();
            Set<Path> t = new HashSet<Path>();
            locator.recordTouched(t);
            try {
                before.put(p.getFile(), DependencyResolver.resolve(locator, p, cancel));
            } finally {
                locator.recordTouched(null);
            }
            touched.put(p.getFile(), t);
        }
    }

    /** Baum je Modul, wie er heute ist. */
    Map<Path, DependencyResolver.Tree> before() {
        return before;
    }

    /** Simuliert {@code fixes}; anwendbar sind die Arten, die {@link PomEditor#isPomFix} nennt. */
    public Result apply(List<FixAction> fixes) {
        List<Step> steps = new ArrayList<Step>();
        for (FixAction fix : fixes) {
            steps.add(new Step(fix, null));
        }
        return applySteps(steps);
    }

    /**
     * Simuliert, dass für {@code module} die Version aus {@code request} gilt. Die Stelle sucht derselbe Planer wie beim
     * Upgrade, aber nur für dieses Modul: Andere Module ändern sich nur, wenn sie die Stelle mitbenutzen. Warum es
     * gerade diese Stelle ist, steht in {@link Step#getReason()}; geht es nicht, in {@link Result#getProblems()}.
     *
     * <p>Kommt die Version von dort nicht an, etwa weil ein BOM zu seiner eigenen Nummer eine andere verwaltet, wird sie
     * einzeln im {@code dependencyManagement} festgelegt. Fehlt nach der Änderung eine POM, an der die Version noch
     * hängen kann, bleibt es bei der Stelle: Ob die Version ankommt, ist dann offen.
     */
    public Result setVersion(PomFile module, UpgradeSimulator.Request request) {
        Result result = planned(module, request);
        ModuleResult own = result.module(module);
        if (own == null || arrives(own, request) || request.isPin() || !result.problems.isEmpty() || isOpen(result, own, request)) {
            return result;
        }
        Result pinned = planned(module, request.pinned());
        ModuleResult after = pinned.module(module);
        if (after == null || !arrives(after, request) || !pinned.problems.isEmpty()) {
            return result;
        }
        List<String> tried = new ArrayList<String>();
        for (Step step : result.steps) {
            tried.add(step.getFix().getLabel());
        }
        for (Step step : pinned.steps) {
            step.because(Texts.t("upgrade.reason.not.arriving", UpgradeSimulator.join(tried, ", "), request.ga(), request.getVersion()));
        }
        return pinned;
    }

    /**
     * Könnte eine POM, die erst nach der Änderung fehlt, die Version des Artefakts noch ändern? Nicht, wenn das Modul sie
     * selbst bestimmt (direkt oder im Management), und nicht, wenn nur die POM des Artefakts fehlt: Sie sagt etwas über
     * dessen Dependencies, nicht über seine Version. Fehlt ein BOM oder Parent des Moduls, ist alles offen.
     */
    private static boolean isOpen(Result result, ModuleResult own, UpgradeSimulator.Request request) {
        if (!own.isIncomplete()) {
            return false;
        }
        EffectiveModel model = result.after.model(result.after.load(own.getModule().getFile()));
        if (!Collections.disjoint(own.getMissing(), DependencyResolver.gaps(model))) {
            return true;
        }
        PomFile.Dep declared = declaredJar(model, request);
        EffectiveModel.Managed managed = model.managed(request.getGroupId(), request.getArtifactId(), "jar", null);
        if (declared != null && model.versionOf(declared) != null || managed != null && managed.version().fixedVersion() != null) {
            return false;
        }
        for (String gap : own.getMissing()) {
            if (!gap.startsWith(request.ga() + ":")) {
                return true;
            }
        }
        return false;
    }

    /** Direkte Angabe des Artefakts als JAR ohne Classifier; {@code null}, wenn es nur transitiv kommt. */
    private static PomFile.Dep declaredJar(EffectiveModel model, UpgradeSimulator.Request request) {
        for (EffectiveModel.Declared d : model.getDependencies().values()) {
            if (request.ga().equals(d.dep.ga()) && "jar".equals(d.dep.getType()) && d.dep.getClassifier() == null) {
                return d.dep;
            }
        }
        return null;
    }

    /** Gilt die Version aus {@code request} nach der Änderung? Auch {@code true}, wenn das Artifact vorher fehlte. */
    static boolean arrives(ModuleResult module, UpgradeSimulator.Request request) {
        String g = request.getGroupId();
        String a = request.getArtifactId();
        return version(module.getBefore(), g, a) == null || request.getVersion().equals(version(module.getAfter(), g, a));
    }

    private Result planned(PomFile module, UpgradeSimulator.Request request) {
        UpgradeSimulator.Result planned = new UpgradeSimulator.Result(request);
        Map<String, Step> steps = new LinkedHashMap<String, Step>();
        new UpgradePlanner(locator, Collections.singletonList(module), before.keySet(), request, before, planned, steps).plan();
        Result result = applySteps(steps.values());
        result.problems.addAll(0, planned.problems);
        result.request = request;
        return result;
    }

    /**
     * Versionen, in denen das Modul {@code groupId:artifactId} (ein JAR ohne Classifier) heute verlangt, die höchste
     * zuerst, je mit denen, die sie verlangen ({@code g:a:v}; leer: das Modul selbst).
     */
    public Map<String, List<String>> requestedVersions(PomFile module, String groupId, String artifactId) {
        Map<String, List<String>> out = new TreeMap<String, List<String>>(Collections.reverseOrder(MavenVersion.ORDER));
        DependencyResolver.Tree tree = before.get(module.getFile());
        if (tree == null) {
            return out;
        }
        for (DepNode n : tree.getRoot().findAll(groupId, artifactId)) {
            String version = requested(n);
            if (version == null || !"jar".equals(n.getType()) || n.getClassifier() != null) {
                continue;
            }
            List<String> by = out.get(version);
            if (by == null) {
                by = new ArrayList<String>();
                out.put(version, by);
            }
            if (n.depth() > 1 && !by.contains(n.getParent().gav())) {
                by.add(n.getParent().gav());
            }
        }
        return out;
    }

    /** Version von {@code groupId:artifactId} (ein JAR ohne Classifier), die heute gilt; {@code null}, wenn es fehlt. */
    public String currentVersion(PomFile module, String groupId, String artifactId) {
        DependencyResolver.Tree tree = before.get(module.getFile());
        return tree == null ? null : version(tree.getRoot(), groupId, artifactId);
    }

    /** Wie {@link #currentVersion}, für einen beliebigen Baum. */
    static String version(DepNode root, String groupId, String artifactId) {
        for (DepNode n : root.findAll(groupId, artifactId)) {
            if (n.getState() == DepNode.State.INCLUDED && "jar".equals(n.getType()) && n.getClassifier() == null) {
                return n.getVersion();
            }
        }
        return null;
    }

    /** Version, die an dieser Stelle verlangt wird, auch wenn das {@code dependencyManagement} sie ersetzt. */
    static String requested(DepNode n) {
        return n.getPremanagedVersion() != null ? n.getPremanagedVersion() : n.getVersion();
    }

    Result applySteps(Collection<Step> steps) {
        Result result = new Result();
        // je Datei der Reihe nach, wie später beim Übernehmen
        for (Step s : steps) {
            Path file = Paths.get(s.getFile()).toAbsolutePath().normalize();
            try {
                String xml = result.texts.get(file);
                if (xml == null) {
                    xml = TextFile.read(file).getText();
                }
                PomEditor.Edit edit = PomEditor.forFix(xml, s.getFix());
                String next = edit.apply(xml);
                if (next.equals(xml)) {
                    continue;   // steht schon so in der POM
                }
                s.applied(edit.description, PomText.lineOf(xml, edit.offset));
                result.texts.put(file, next);
                result.steps.add(s);
            } catch (IOException e) {
                result.problems.add(PlanProblem.of(Texts.t("upgrade.unreadable", s.getFile(), e.getMessage())));
            } catch (IllegalArgumentException e) {
                result.problems.add(PlanProblem.of(Texts.t("upgrade.step.failed", s.getFix().getLabel(), e.getMessage())));
            }
        }
        try {
            result.after = locator.withOverrides(result.texts);
        } catch (IllegalArgumentException e) {
            result.problems.add(PlanProblem.of(e.getMessage()));
            return result;
        }
        for (PomFile p : poms) {
            cancel.check();
            PomFile changedPom = result.after.load(p.getFile());
            if (changedPom != null) {
                result.modules.add(compare(p, changedPom, result));
            }
        }
        return result;
    }

    private ModuleResult compare(PomFile pom, PomFile changedPom, Result result) {
        DependencyResolver.Tree old = before.get(pom.getFile());
        // unberührte Module: derselbe Baum, keine zweite Auflösung und kein zweiter Baum im Speicher
        boolean affected = !Collections.disjoint(touched.get(pom.getFile()), result.texts.keySet());
        DependencyResolver.Tree now = affected ? DependencyResolver.resolve(result.after, changedPom, cancel) : old;
        return new ModuleResult(pom, old, now, realTrees.get(pom.getGroupId() + ":" + pom.getArtifactId()));
    }
}
