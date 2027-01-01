package io.github.bitshiftdev.mavendetective.core.cli;

import io.github.bitshiftdev.mavendetective.core.deps.ChangeEffect;
import io.github.bitshiftdev.mavendetective.core.deps.PomSimulation;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator.ModuleResult;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator.Request;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles;
import io.github.bitshiftdev.mavendetective.core.testkit.TestPom;
import io.github.bitshiftdev.mavendetective.core.testkit.TestRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Was eine andere Version aus einem Konflikt macht, den es schon gibt: {@code commons} verlangt databind 2.18.2, das
 * Modul legt eine niedrigere Version fest. Dialog ({@link ChangeEffect}), Upgrade-Simulator und Kommandozeile melden
 * dasselbe.
 */
class ConflictChangeTest {

    private static final String DATABIND = "com.fasterxml:databind";
    private static final String REMAINS = "[REMAINING Der Konflikt bleibt bestehen: Für com.fasterxml:databind gilt dann Version 2.17.2, "
            + "org.acme:commons:1 verlangt aber 2.18.2.]";

    @TempDir
    Path tmp;
    private TestRepository repo;
    private Path project;

    @BeforeEach
    void setUp() {
        repo = TestRepository.at(tmp.resolve("repo"));
        project = tmp.resolve("gateway");
        for (String v : new String[] {"2.14.0", "2.15.4", "2.17.2", "2.18.2", "2.19.0"}) {
            repo.pom("com.fasterxml", "databind", v);
        }
        repo.pom(TestPom.of("org.acme", "commons", "1").dependency("com.fasterxml", "databind", "2.18.2"));
        repo.pom(TestPom.of("org.acme", "commons", "2").dependency("com.fasterxml", "databind", "2.18.2"));
        repo.pom(TestPom.of("org.acme", "commons", "3").dependency("com.fasterxml", "databind", "2.17.2"));
        repo.pom(TestPom.of("org.acme", "commons", "4").dependency("com.fasterxml", "databind", "2.19.0"));
    }

    private PomFile gateway(String databind) {
        return ProjectFiles.read(ProjectFiles.module(project, TestPom.of("org.acme", "gateway", "1")
                .dependency("com.fasterxml", "databind", databind).dependency("org.acme", "commons", "1")));
    }

    @Test
    void higherVersionThatSufficesSolvesTheConflict() {
        PomFile gateway = gateway("2.15.4");

        Request request = request("2.19.0");
        assertEquals(List.of(), conflicts(effect(gateway, request)));
        assertFalse(effect(gateway, request).isRisky());
        assertReported(gateway, "2.19.0", 0, 0, 0);
        assertFalse(commandLine(0, "2.19.0").contains("onflikt"));
    }

    @Test
    void higherVersionThatDoesNotSufficeLeavesTheConflict() {
        PomFile gateway = gateway("2.15.4");

        Request request = request("2.17.2");
        ChangeEffect effect = effect(gateway, request);
        assertEquals(1, conflicts(effect).size(), conflicts(effect).toString());
        assertTrue(conflicts(effect).get(0).startsWith("REMAINING Der Konflikt bleibt bestehen: "), conflicts(effect).get(0));
        assertFalse(effect.isRisky(), "kein Grund für eine Vorschau");
        assertReported(gateway, "2.17.2", 0, 0, 1);
        String out = commandLine(0, "2.17.2");
        assertTrue(out.contains("  · Der Konflikt bleibt bestehen: " + DATABIND + ": org.acme:commons:1 verlangt 2.18.2, im Classpath landet 2.17.2"), out);
        assertTrue(out.contains("1 gehoben, 1 Konflikt bleibt"), out);
        assertFalse(out.contains("euer"), out);
    }

    @Test
    void lowerVersionMakesTheConflictWorseButNotNew() {
        PomFile gateway = gateway("2.15.4");

        Request request = request("2.14.0");
        ChangeEffect effect = effect(gateway, request);
        assertEquals(1, conflicts(effect).size(), conflicts(effect).toString());
        assertTrue(conflicts(effect).get(0).startsWith("RISK "), conflicts(effect).get(0));
        assertFalse(conflicts(effect).get(0).contains("Neu"), conflicts(effect).get(0));
        assertTrue(effect.isRisky());
        assertReported(gateway, "2.14.0", 0, 1, 0);
        String out = commandLine(3, "2.14.0");
        assertTrue(out.contains("  ! Bestehender Konflikt verschärft sich (bisher 2.18.2 verlangt, 2.15.4 im Classpath): " + DATABIND + ": org.acme:commons:1 verlangt 2.18.2"), out);
        assertTrue(out.contains("1 gesenkt, 1 verschärfter Konflikt"), out);
    }

    @Test
    void conflictThatDidNotExistBeforeIsNew() {
        PomFile gateway = gateway("2.18.2");

        ChangeEffect effect = effect(gateway, request("2.17.2"));
        assertEquals(1, conflicts(effect).size());
        assertTrue(conflicts(effect).get(0).startsWith("RISK Neuer riskanter Konflikt: "), conflicts(effect).get(0));
        assertTrue(effect.isRisky());
        assertReported(gateway, "2.17.2", 1, 0, 0);
        assertTrue(commandLine(3, "2.17.2").contains("  ! Neuer riskanter Konflikt: " + DATABIND));
    }

    /** Derselbe Konflikt bleibt derselbe, wenn sich der Verlangende hebt und weiter dieselbe Version verlangt. */
    @Test
    void upgradedRequesterWithTheSameRequestIsNotANewConflict() {
        PomFile gateway = gateway("2.15.4");

        ModuleResult module = simulate(gateway, Request.artifact("org.acme", "commons", "2")).getModules().get(0);

        assertEquals(1, module.getDeltas().size());
        assertTrue(module.getRisks().isEmpty());
        assertTrue(module.getRemaining().isEmpty());
    }

    @Test
    void requesterThatWantsLessLeavesTheConflict() {
        PomFile gateway = gateway("2.15.4");

        Request request = Request.artifact("org.acme", "commons", "3");
        ChangeEffect effect = effect(gateway, request);
        assertEquals("[REMAINING Der Konflikt bleibt bestehen: " + DATABIND + ": org.acme:commons:3 verlangt 2.17.2, im Classpath "
                + "landet 2.15.4 (nearest wins) – Gefahr von NoSuchMethodError/NoClassDefFoundError]", conflicts(effect).toString());
        assertFalse(effect.isRisky());
        assertReported(gateway, request, 0, 0, 1);
        String out = commandLine(0, request);
        assertTrue(out.contains("1 gehoben, 1 Konflikt bleibt"), out);
    }

    @Test
    void requesterThatWantsMoreMakesTheConflictWorse() {
        PomFile gateway = gateway("2.15.4");

        Request request = Request.artifact("org.acme", "commons", "4");
        ChangeEffect effect = effect(gateway, request);
        assertEquals(1, conflicts(effect).size(), conflicts(effect).toString());
        assertTrue(conflicts(effect).get(0).startsWith("RISK Bestehender Konflikt verschärft sich (bisher 2.18.2 verlangt, "
                + "2.15.4 im Classpath): " + DATABIND + ": org.acme:commons:4 verlangt 2.19.0"), conflicts(effect).get(0));
        assertTrue(effect.isRisky());
        assertReported(gateway, request, 0, 1, 0);
        assertTrue(commandLine(3, request).contains("1 gehoben, 1 verschärfter Konflikt"));
    }

    /** Verwaltet die POM die Version, zeigt der Baum keinen Konflikt; verlangt wird trotzdem mehr. */
    @Test
    void managedVersionBelowTheRequestedOneCountsTheSameWay() {
        PomFile gateway = ProjectFiles.read(ProjectFiles.module(project, TestPom.of("org.acme", "gateway", "1")
                .managed("com.fasterxml", "databind", "2.15.4").dependency("org.acme", "commons", "1")));

        assertEquals(REMAINS, conflicts(effect(gateway, request("2.17.2"))).toString());
        assertEquals("[RISK Für com.fasterxml:databind gilt dann Version 2.14.0, org.acme:commons:1 verlangt aber 2.18.2. "
                + "Gefahr von NoSuchMethodError oder NoClassDefFoundError.]", conflicts(effect(gateway, request("2.14.0"))).toString());
    }

    @Test
    void otherRequestBelowTheManagedVersionCountsTheSameWay() {
        PomFile gateway = ProjectFiles.read(ProjectFiles.module(project, TestPom.of("org.acme", "gateway", "1")
                .managed("com.fasterxml", "databind", "2.15.4").dependency("org.acme", "commons", "1")));

        assertEquals("[REMAINING Der Konflikt bleibt bestehen: Für com.fasterxml:databind gilt dann Version 2.15.4, org.acme:commons:3 "
                + "verlangt aber 2.17.2.]", conflicts(effect(gateway, Request.artifact("org.acme", "commons", "3"))).toString());
        assertEquals("[RISK Für com.fasterxml:databind gilt dann Version 2.15.4, org.acme:commons:4 verlangt aber 2.19.0. "
                        + "Gefahr von NoSuchMethodError oder NoClassDefFoundError.]",
                conflicts(effect(gateway, Request.artifact("org.acme", "commons", "4"))).toString());
    }

    /** Vorher ein Konflikt im Baum, nachher eine verwaltete Version: derselbe Konflikt. */
    @Test
    void managingAConflictingVersionDoesNotMakeTheConflictNew() {
        repo.pom(TestPom.of("org.acme", "old", "1").dependency("com.fasterxml", "databind", "2.15.4"));

        PomFile gateway = ProjectFiles.read(ProjectFiles.module(project, TestPom.of("org.acme", "gateway", "1")
                .dependency("org.acme", "old", "1").dependency("org.acme", "commons", "1")));

        assertEquals(REMAINS, conflicts(effect(gateway, request("2.17.2"))).toString());
    }

    private static Request request(String version) {
        return Request.artifact("com.fasterxml", "databind", version);
    }

    private ChangeEffect effect(PomFile module, Request request) {
        PomLocator locator = new PomLocator(project, repo.root());
        return ChangeEffect.of(new PomSimulation(locator, List.of(module), null, null).setVersion(module, request), module, DATABIND);
    }

    private UpgradeSimulator.Result simulate(PomFile module, Request request) {
        return UpgradeSimulator.simulate(new PomLocator(project, repo.root()), List.of(module), request, Map.of(), null);
    }

    private void assertReported(PomFile module, String version, int added, int worse, int remaining) {
        assertReported(module, request(version), added, worse, remaining);
    }

    private void assertReported(PomFile module, Request request, int added, int worse, int remaining) {
        UpgradeSimulator.Result result = simulate(module, request);
        ModuleResult m = result.getModules().get(0);
        assertEquals(added, m.countNewRisks());
        assertEquals(worse, m.getRisks().size() - m.countNewRisks());
        assertEquals(remaining, m.getRemaining().size());
        assertEquals(added + worse > 0, result.hasRisks());
    }

    private String commandLine(int expectedCode, String version) {
        return commandLine(expectedCode, request(version));
    }

    private String commandLine(int expectedCode, Request request) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PrintStream print = new PrintStream(out, true, StandardCharsets.UTF_8);
        String[] args = {"upgrade", request.ga() + ":" + request.getVersion(), "--project", project.toString(), "--local-repo", repo.root().toString()};
        int code = Main.run(args, print, print, new ByteArrayInputStream(new byte[0]));
        String text = out.toString(StandardCharsets.UTF_8);
        assertEquals(expectedCode, code, text);
        return text;
    }

    private static List<String> conflicts(ChangeEffect effect) {
        List<String> out = new ArrayList<>();
        for (ChangeEffect.Module m : effect.getModules()) {
            for (ChangeEffect.Line l : m.getLines()) {
                if (l.getKind() == ChangeEffect.Kind.RISK || l.getKind() == ChangeEffect.Kind.REMAINING) {
                    out.add(l.getKind() + " " + l.getText());
                }
            }
        }
        return out;
    }
}
