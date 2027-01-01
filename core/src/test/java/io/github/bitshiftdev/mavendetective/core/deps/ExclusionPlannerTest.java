package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles;
import io.github.bitshiftdev.mavendetective.core.testkit.TestPom;
import io.github.bitshiftdev.mavendetective.core.testkit.TestRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles.read;
import static io.github.bitshiftdev.mavendetective.core.testkit.TestPom.exclusions;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Welche Wege der Planer nennt, welche er ändert, und was {@link ChangeEffect} über das Ergebnis sagt. */
class ExclusionPlannerTest {

    private static final String LIB = "org.lib:lib";

    @TempDir
    Path tmp;
    private TestRepository repo;
    private Path project;

    @BeforeEach
    void setUp() {
        repo = TestRepository.at(tmp.resolve("repo"));
        project = tmp.resolve("project");
        for (String v : new String[] {"1", "2", "3"}) {
            repo.pom("org.lib", "lib", v);
        }
        repo.pom(TestPom.of("org.a", "a", "1").dependency("org.lib", "lib", "3"));
        repo.pom(TestPom.of("org.b", "b", "1").dependency("org.x", "x", "1"));
        repo.pom(TestPom.of("org.x", "x", "1").dependency("org.lib", "lib", "1"));
        repo.pom(TestPom.of("org.c", "c", "1").dependency("org.y", "y", "1"));
        repo.pom(TestPom.of("org.y", "y", "1").dependency("org.lib", "lib", "2"));
    }

    private PomFile app(TestPom pom) {
        return read(ProjectFiles.module(project, pom));
    }

    private static TestPom app() {
        return TestPom.of("org.app", "app", "1");
    }

    private ExclusionPlanner.Plan plan(PomFile module) {
        PomLocator locator = new PomLocator(project, repo.root());
        return new ExclusionPlanner(locator, locator.reactorPoms(), null).plan(module, LIB);
    }

    private ChangeEffect effect(PomFile module, FixAction... fixes) {
        PomLocator locator = new PomLocator(project, repo.root());
        PomSimulation simulation = new PomSimulation(locator, locator.reactorPoms(), null, null);
        return ChangeEffect.of(simulation.apply(java.util.Arrays.asList(fixes)), module, LIB);
    }

    private static List<String> texts(ChangeEffect effect) {
        List<String> out = new ArrayList<>();
        for (ChangeEffect.Line l : effect.getModules().get(0).getLines()) {
            out.add(l.getKind() + " " + l.getText());
        }
        return out;
    }

    @Test
    void wayFromAProfileIsNamedButNotChanged() {
        PomFile app = app(app().dependency("org.a", "a", "1").profile("extra", "<activeByDefault>true</activeByDefault>",
                "<dependencies><dependency><groupId>org.b</groupId><artifactId>b</artifactId><version>1</version></dependency></dependencies>"));

        ExclusionPlanner.Plan plan = plan(app);

        assertEquals(2, plan.getWays().size());
        assertNotNull(plan.getWays().get(0).getFix());
        ExclusionPlanner.Way blocked = plan.getWays().get(1);
        assertNull(blocked.getFix());
        assertEquals("Steht im Profil extra von app. Profile werden nicht automatisch geändert.", blocked.getBlocked());
        assertEquals(app.getFile().toString(), blocked.getOpen().param("file"));
    }

    @Test
    void wayFromAForeignParentIsNamedButNotChanged() {
        repo.pom(TestPom.of("org.company", "parent", "5").packaging("pom").dependency("org.a", "a", "1"));
        PomFile app = app(app().parent("org.company", "parent", "5"));

        ExclusionPlanner.Way way = plan(app).getWays().get(0);

        assertNull(way.getFix());
        assertEquals("Steht in org.company:parent:5 außerhalb des Projekts und lässt sich hier nicht ändern.", way.getBlocked());
        assertEquals(FixAction.OPEN_FILE, way.getOpen().getType());
    }

    @Test
    void ownDeclarationIsReportedAndKeepsTheArtifact() {
        PomFile app = app(app().dependency("org.a", "a", "1").dependency("org.lib", "lib", "3"));

        ExclusionPlanner.Plan plan = plan(app);

        assertTrue(plan.isDeclared());
        assertEquals(1, plan.getWays().size());
        assertEquals("[RESULT Im Classpath ändert sich nichts., RESULT org.lib:lib bleibt in Version 3, direkt.]",
                texts(effect(app, plan.getWays().get(0).getFix())).toString());
    }

    @Test
    void existingExclusionWithPlaceholderClosesAWay() {
        PomFile app = app(app().dependency("org.a", "a", "1", exclusions("org.lib:*")).dependency("org.b", "b", "1"));

        assertEquals(1, plan(app).getWays().size());
        assertEquals("org.b:b", plan(app).getWays().get(0).getLabel());
    }

    @Test
    void missingPomMakesTheSearchIncomplete() {
        PomFile app = app(app().dependency("org.a", "a", "1").dependency("org.gone", "gone", "1"));

        ExclusionPlanner.Plan plan = plan(app);
        ChangeEffect effect = effect(app, plan.getWays().get(0).getFix());

        assertEquals("[org.gone:gone:1]", plan.getMissing().toString());
        assertTrue(effect.isIncomplete());
        assertEquals("GAP Das Ergebnis ist unvollständig. Lokal fehlt 1 POM: org.gone:gone:1. Was darunter hängt, ist nicht berücksichtigt.",
                texts(effect).get(1));
    }

    /** Ohne {@code a} gewinnt die ältere Version, {@code y} verlangt aber eine neuere. */
    @Test
    void newRiskyConflictIsNamed() {
        PomFile app = app(app().dependency("org.a", "a", "1").dependency("org.b", "b", "1").dependency("org.c", "c", "1"));

        ChangeEffect effect = effect(app, plan(app).getWays().get(0).getFix());

        List<String> texts = texts(effect);
        assertEquals("RESULT org.lib:lib wechselt von 3 auf 1, über org.b:b:1 → org.x:x:1 → org.lib:lib:1.", texts.get(0));
        assertTrue(texts.get(1).startsWith("RISK Neuer riskanter Konflikt: org.lib:lib: org.y:y:1 verlangt 2, im Classpath landet 1"), texts.get(1));
        assertEquals(2, texts.size());
        assertTrue(effect.isRisky());
        assertFalse(effect.isIncomplete());
    }

    @Test
    void stepThatCannotBeAppliedIsNamed() {
        PomFile app = app(app().dependency("org.a", "a", "1", exclusions(LIB)));

        ChangeEffect effect = effect(app, FixAction.of(FixAction.ADD_EXCLUSION, "Exclusion einfügen",
                "file", app.getFile().toString(), "artifact", "org.a:a", "exclusion", LIB));

        assertEquals("Exclusion einfügen geht nicht: org.lib:lib ist bei org.a:a schon ausgeschlossen", effect.getGeneral().get(0).getText());
        assertTrue(effect.isRisky());
    }

    /** 5 Artifacts je Ebene, jedes verlangt alle der nächsten: 5^25 Pfade, aber nur 125 Artifacts. */
    @Test
    @Timeout(20)
    void manyPathsDoNotBlowUpTheSearch() {
        int layers = 25;
        for (int layer = 0; layer < layers; layer++) {
            for (int i = 0; i < 5; i++) {
                TestPom pom = TestPom.of("org.l" + layer, "n" + i, "1");
                for (int k = 0; k < 5 && layer + 1 < layers; k++) {
                    pom.dependency("org.l" + (layer + 1), "n" + k, "1", exclusions("org.none:e" + i));
                }
                if (layer + 1 == layers) {
                    pom.dependency("org.lib", "lib", "1");
                }
                repo.pom(pom);
            }
        }
        ExclusionPlanner.Plan plan = plan(app(app().dependency("org.l0", "n0", "1").dependency("org.l0", "n1", "1")));

        assertEquals(2, plan.getWays().size());
        assertEquals(layers + 1, plan.getWays().get(0).getPath().size());
    }
}
