package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import io.github.bitshiftdev.mavendetective.core.testkit.TestPom;
import io.github.bitshiftdev.mavendetective.core.testkit.TestRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles.module;
import static io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles.read;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Lücken in den Daten und was der Bericht weglässt; ganze Ausgaben prüft {@code CommandsGoldenTest}. */
class ConflictReportTest {

    private static final String NONE = "Keine Versionskonflikte.";
    private static final String NONE_INCOMPLETE = "Keine Versionskonflikte in dem, was sich lesen ließ. Die Daten sind unvollständig, siehe oben.";

    @TempDir
    Path tmp;

    private TestRepository repo;

    @BeforeEach
    void setUp() {
        repo = TestRepository.at(tmp.resolve("repo"));
        repo.pom("org.x", "x", "1.0");
    }

    private ConflictReport report(TestPom app, String... tree) throws IOException {
        PomFile pom = read(module(tmp.resolve("project"), app));
        Map<String, DepNode> trees = Collections.emptyMap();
        if (tree.length > 0) {
            DepNode root = DependencyTreeParser.parse(new StringReader(String.join("\n", tree))).get(0);
            trees = Map.of(root.ga(), root);
        }
        return ConflictReport.build(new PomLocator(tmp.resolve("project"), repo.root()), tmp.resolve("project"), List.of(pom), trees);
    }

    private static TestPom app() {
        return TestPom.of("org.app", "app", "1");
    }

    private static String text(ConflictReport report, boolean all) {
        return String.join("\n", report.lines(all));
    }

    @Test
    void saysNoConflictsOnlyWithCompleteData() throws IOException {
        ConflictReport report = report(app().dependency("org.x", "x", "1.0"));

        assertTrue(report.isComplete());
        assertTrue(text(report, false).endsWith("\n" + NONE), text(report, false));
        assertTrue(report.markdown(false).endsWith("\n" + NONE + "\n"), report.markdown(false));
    }

    @Test
    void missingPomIsNamedInBothFormats() throws IOException {
        ConflictReport report = report(app().dependency("org.gone", "gone", "1"));

        for (String output : new String[] {text(report, false), report.markdown(false)}) {
            assertTrue(output.contains("lokal fehlt für app: org.gone:gone:1 ("), output);
            assertTrue(output.contains(NONE_INCOMPLETE), output);
            assertFalse(output.contains(NONE), output);
        }
    }

    @Test
    void longListOfMissingPomsIsCutWithoutAll() throws IOException {
        TestPom app = app();
        for (int i = 0; i < 10; i++) {
            app.dependency("org.gone", "gone" + i, "1");
        }
        ConflictReport report = report(app);

        assertTrue(text(report, false).contains("org.gone:gone7:1, … ("), text(report, false));
        assertTrue(text(report, true).contains("org.gone:gone9:1 ("), text(report, true));
    }

    @Test
    void truncatedTreeIsNamed() throws IOException {
        TestPom huge = TestPom.of("org.huge", "huge", "1");
        for (int i = 0; i < DependencyResolver.MAX_NODES; i++) {
            huge.dependency("org.many", "m" + i, "1");
        }
        repo.pom(huge);
        ConflictReport report = report(app().dependency("org.huge", "huge", "1"));

        assertTrue(text(report, false).contains("Baum von app nach 20000 Knoten abgeschnitten"), text(report, false));
        assertTrue(text(report, false).endsWith(NONE_INCOMPLETE), text(report, false));
    }

    @Test
    void treeWithoutVerboseIsIncomplete() throws IOException {
        ConflictReport report = report(app(), "org.app:app:jar:1", "\\- org.a:a:jar:1:compile", "   \\- org.x:x:jar:1.0:compile");

        assertFalse(report.isComplete());
        assertTrue(text(report, false).contains("mvn dependency:tree -Dverbose"), text(report, false));
        assertTrue(text(report, false).endsWith(NONE_INCOMPLETE), text(report, false));
    }

    @Test
    void verboseTreeIsComplete() throws IOException {
        ConflictReport report = report(app(), "org.app:app:jar:1", "+- org.a:a:jar:1:compile",
                "|  \\- (org.x:x:jar:1.0:compile - omitted for duplicate)", "\\- org.x:x:jar:1.0:compile");

        assertTrue(report.isComplete());
    }

    @Test
    void moduleOutsideTheGivenTreeIsRebuiltAndNamed() throws IOException {
        ConflictReport report = report(app().dependency("org.x", "x", "1.0"), "org.other:other:jar:1", "\\- org.x:x:jar:1.0:compile");

        assertTrue(text(report, false).contains("Nicht im übergebenen Baum, aus den POMs nachgebaut: app"), text(report, false));
    }

    @Test
    void placesRequestingTheApplyingVersionAreOnlyCountedWithoutAll() throws IOException {
        repo.pom("org.x", "x", "2.0");
        repo.pom(TestPom.of("org.needs", "a", "1").dependency("org.x", "x", "1.0"));
        repo.pom(TestPom.of("org.needs", "b", "1").dependency("org.x", "x", "2.0"));
        repo.pom(TestPom.of("org.needs", "c", "1").dependency("org.x", "x", "2.0"));
        ConflictReport report = report(app().dependency("org.x", "x", "1.0").dependency("org.needs", "a", "1")
                .dependency("org.needs", "b", "1").dependency("org.needs", "c", "1"));

        String text = text(report, false);
        assertTrue(text.contains("1.0 verlangt von\n        dem Modul selbst (compile)\n        1 weitere Stelle (--all)"), text);
        assertTrue(text.contains("2.0 (höher) verlangt von\n        org.needs:b:1 (compile)\n        org.needs:c:1 (compile)"), text);
        assertTrue(text(report, true).contains("        dem Modul selbst (compile)\n        org.needs:a:1 (compile)"), text(report, true));
        assertTrue(report.hasRisks());
        assertEquals(1, report.getModules().size());
    }
}
