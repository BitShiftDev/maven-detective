package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.Texts;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator.ModuleResult;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator.Step;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.io.TextFile;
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
        private final List<String> problems = new ArrayList<String>();
        private final Map<Path, String> texts = new LinkedHashMap<Path, String>();
        private PomLocator after;

        private Result() {
        }

        /** Die Änderungen, die etwas bewirken, in der Reihenfolge der Dateien. */
        public List<Step> getSteps() { return Collections.unmodifiableList(steps); }
        /** Alle Module; ohne {@link #getProblems() Problem} beim Lesen der neuen Texte nie leer. */
        public List<ModuleResult> getModules() { return Collections.unmodifiableList(modules); }
        /** Was sich nicht anwenden ließ. */
        public List<String> getProblems() { return Collections.unmodifiableList(problems); }
        /** Neuer Text je geänderter POM. */
        public Map<Path, String> getTexts() { return Collections.unmodifiableMap(texts); }

        /** Sieht die POMs nach der Änderung; {@code null}, wenn sich die neuen Texte nicht lesen ließen. */
        PomLocator after() { return after; }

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
                result.problems.add(Texts.t("upgrade.unreadable", s.getFile(), e.getMessage()));
            } catch (IllegalArgumentException e) {
                result.problems.add(Texts.t("upgrade.step.failed", s.getFix().getLabel(), e.getMessage()));
            }
        }
        try {
            result.after = locator.withOverrides(result.texts);
        } catch (IllegalArgumentException e) {
            result.problems.add(e.getMessage());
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
