package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Conflict;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Kind;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Occurrence;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Origin;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import io.github.bitshiftdev.mavendetective.core.testkit.TestPom;
import io.github.bitshiftdev.mavendetective.core.testkit.TestRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles.module;
import static io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles.read;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Einteilung, Vorkommen und Herkunft; {@code org.x:x} ist überall das umstrittene Artefakt. */
class ModuleConflictsTest {

    @TempDir
    Path tmp;

    private TestRepository repo;

    @BeforeEach
    void setUp() {
        repo = TestRepository.at(tmp.resolve("repo"));
        for (String v : new String[] {"1.0", "2.0", "3.0"}) {
            repo.pom("org.x", "x", v);
            repo.pom(TestPom.of("org.needs", "x" + v.charAt(0), "1").dependency("org.x", "x", v));
        }
    }

    private static TestPom app() {
        return TestPom.of("org.app", "app", "1");
    }

    private ModuleConflicts resolve(TestPom app) {
        Path pom = module(tmp.resolve("project"), app);
        return ModuleConflicts.resolve(new PomLocator(tmp.resolve("project"), repo.root()), read(pom));
    }

    private ModuleConflicts parse(TestPom app, String... tree) throws IOException {
        Path pom = module(tmp.resolve("project"), app);
        DepNode root = DependencyTreeParser.parse(new StringReader(String.join("\n", tree))).get(0);
        return ModuleConflicts.of(new PomLocator(tmp.resolve("project"), repo.root()), read(pom), root);
    }

    private static Conflict only(ModuleConflicts conflicts) {
        assertEquals(1, conflicts.getConflicts().size());
        return conflicts.getConflicts().get(0);
    }

    private static List<String> requests(Conflict c) {
        List<String> out = new ArrayList<>();
        for (Occurrence o : c.getOccurrences()) {
            out.add(o.getRequested() + " " + o.getScope() + " " + o.getNode().pathText());
        }
        return out;
    }

    private void assertOrigin(Origin.Type type, Path file, String lineText, Origin origin) throws IOException {
        assertEquals(type, origin.getType());
        assertEquals(file.toAbsolutePath(), origin.getFile());
        assertTrue(Files.readAllLines(file).get(origin.getLine() - 1).contains(lineText), "Zeile " + origin.getLine());
    }

    private Path appPom() {
        return tmp.resolve("project/app/pom.xml");
    }

    // ---- Einteilung ---------------------------------------------------------------------------------------------

    @Test
    void higherVersionDisplacedByATransitiveOneIsRisky() throws IOException {
        Conflict c = only(resolve(app().dependency("org.needs", "x1", "1").dependency("org.needs", "x2", "1")));

        assertEquals(Kind.RISKY, c.getKind());
        assertEquals("1.0", c.getVersion());
        assertEquals(List.of("1.0 compile org.needs:x1:1 → org.x:x:1.0", "2.0 compile org.needs:x2:1 → org.x:x:2.0"), requests(c));
        assertFalse(c.getOccurrences().get(0).isDisplaced());
        assertTrue(c.getOccurrences().get(1).isDisplaced());
        assertOrigin(Origin.Type.TRANSITIVE, repo.dir("org.needs", "x1", "1").resolve("x1-1.pom"), "<version>1.0<", c.getOrigin());
        assertEquals("org.needs:x1:1", c.getOrigin().getName());
    }

    @Test
    void higherVersionDisplacedByADirectDeclarationIsRisky() throws IOException {
        Conflict c = only(resolve(app().dependency("org.needs", "x2", "1").dependency("org.x", "x", "1.0")));

        assertEquals(Kind.RISKY, c.getKind());
        assertEquals("1.0", c.getVersion());
        assertTrue(c.getOccurrences().get(0).isDirect());
        assertOrigin(Origin.Type.DIRECT, appPom(), "<version>1.0<", c.getOrigin());
    }

    @Test
    void everyOccurrenceKnowsWhereItIsRequested() throws IOException {
        ModuleConflicts conflicts = resolve(app().dependency("org.needs", "x2", "1").dependency("org.x", "x", "1.0"));
        PomLocator locator = new PomLocator(tmp.resolve("project"), repo.root());
        List<Occurrence> occurrences = only(conflicts).getOccurrences();

        assertOrigin(Origin.Type.DIRECT, appPom(), "<version>1.0<",
                ModuleConflicts.requestedAt(locator, read(appPom()), occurrences.get(0).getNode()));
        assertOrigin(Origin.Type.TRANSITIVE, repo.dir("org.needs", "x2", "1").resolve("x2-1.pom"), "<version>2.0<",
                ModuleConflicts.requestedAt(locator, read(appPom()), occurrences.get(1).getNode()));
    }

    @Test
    void lowerVersionDisplacedIsHarmless() {
        Conflict c = only(resolve(app().dependency("org.needs", "x1", "1").dependency("org.x", "x", "2.0")));

        assertEquals(Kind.HARMLESS, c.getKind());
        assertFalse(c.isBelowRequested());
    }

    @Test
    void higherManagedVersionIsSetByTheProject() throws IOException {
        Conflict c = only(resolve(app().managed("org.x", "x", "3.0").dependency("org.needs", "x1", "1")));

        assertEquals(Kind.MANAGED, c.getKind());
        assertEquals("3.0", c.getVersion());
        assertEquals("1.0", c.getOccurrences().get(0).getRequested());
        assertTrue(c.getOccurrences().get(0).isReplaced());
        assertFalse(c.isBelowRequested());
        assertOrigin(Origin.Type.MANAGED, appPom(), "<version>3.0<", c.getOrigin());
    }

    @Test
    void lowerManagedVersionIsMarkedAsBelowTheRequestedOne() {
        Conflict c = only(resolve(app().managed("org.x", "x", "1.0").dependency("org.needs", "x2", "1")));

        assertEquals(Kind.MANAGED, c.getKind());
        assertEquals("1.0", c.getVersion());
        assertEquals("2.0", c.getOccurrences().get(0).getRequested());
        assertTrue(c.isBelowRequested());
    }

    @Test
    void versionFromABomIsSetByTheProject() throws IOException {
        Path bom = repo.pom(TestPom.of("org.bom", "bom", "7").packaging("pom").managed("org.x", "x", "3.0"));
        Conflict c = only(resolve(app().bom("org.bom", "bom", "7").dependency("org.needs", "x1", "1")));

        assertEquals(Kind.MANAGED, c.getKind());
        assertOrigin(Origin.Type.BOM, bom, "<version>3.0<", c.getOrigin());
        assertEquals("org.bom:bom:7", c.getOrigin().getName());
    }

    @Test
    void managedVersionFromTheParentIsSetByTheProject() throws IOException {
        Path parent = repo.pom(TestPom.of("org.app", "parent", "1").packaging("pom").managed("org.x", "x", "3.0"));
        Conflict c = only(resolve(app().parent("org.app", "parent", "1").dependency("org.needs", "x1", "1")));

        assertEquals(Kind.MANAGED, c.getKind());
        assertOrigin(Origin.Type.MANAGED, parent, "<version>3.0<", c.getOrigin());
    }

    /** Das Management gilt nicht für direkte Angaben: Es ersetzt 3.0 durch 2.0, und das verliert gegen die direkte 1.0. */
    @Test
    void requestedVersionBeforeTheManagementDecidesAboutTheRisk() {
        Conflict c = only(resolve(app().managed("org.x", "x", "2.0").dependency("org.x", "x", "1.0").dependency("org.needs", "x3", "1")));

        assertEquals(Kind.RISKY, c.getKind());
        assertEquals("1.0", c.getVersion());
        assertEquals("3.0", c.getOccurrences().get(1).getRequested());
    }

    @Test
    void artifactsWithDifferentClassifiersDoNotConflict() {
        repo.pom(TestPom.of("org.needs", "linux", "1").dependency("org.x", "x", "2.0", "<classifier>linux</classifier>"));
        assertTrue(resolve(app().dependency("org.x", "x", "1.0").dependency("org.needs", "linux", "1")).getConflicts().isEmpty());
    }

    @Test
    void artifactsWithTheSameClassifierConflict() {
        repo.pom(TestPom.of("org.needs", "linux", "1").dependency("org.x", "x", "2.0", "<classifier>linux</classifier>"));
        Conflict c = only(resolve(app().dependency("org.x", "x", "3.0").dependency("org.x", "x", "1.0", "<classifier>linux</classifier>")
                .dependency("org.needs", "linux", "1")));

        assertEquals("org.x:x:jar:linux", c.getLabel());
        assertEquals("1.0", c.getVersion());
        assertEquals(Kind.RISKY, c.getKind());
    }

    @Test
    void sameVersionInSeveralPlacesIsNoConflict() {
        assertTrue(resolve(app().dependency("org.x", "x", "1.0").dependency("org.needs", "x1", "1")).getConflicts().isEmpty());
    }

    @Test
    void cyclesAreNoConflicts() throws IOException {
        repo.pom(TestPom.of("org.a", "a", "1").dependency("org.b", "b", "1"));
        repo.pom(TestPom.of("org.b", "b", "1").dependency("org.a", "a", "2").dependency("org.app", "app", "9"));
        TestPom app = app().dependency("org.a", "a", "1");

        assertTrue(resolve(app).getConflicts().isEmpty());
        assertTrue(parse(app, "org.app:app:jar:1", "\\- org.a:a:jar:1:compile", "   \\- org.b:b:jar:1:compile",
                "      +- (org.a:a:jar:2:compile - omitted for conflict with 1)", "      \\- org.app:app:jar:9:compile")
                .getConflicts().isEmpty());
    }

    @Test
    void urgentConflictsComeFirst() {
        for (String a : new String[] {"a", "b", "c"}) {
            repo.pom("org.y", a, "1.0");
            repo.pom("org.y", a, "2.0");
        }
        repo.pom(TestPom.of("org.needs", "y", "1").dependency("org.y", "a", "1.0").dependency("org.y", "b", "1.0")
                .dependency("org.y", "c", "2.0").dependency("org.x", "x", "3.0"));
        ModuleConflicts conflicts = resolve(app().managed("org.y", "b", "2.0").managed("org.y", "c", "1.0")
                .dependency("org.needs", "y", "1").dependency("org.y", "a", "2.0").dependency("org.x", "x", "1.0"));

        List<String> order = new ArrayList<>();
        for (Conflict c : conflicts.getConflicts()) {
            order.add(c.getKind() + " " + c.getLabel());
        }
        assertEquals(List.of("RISKY org.x:x", "MANAGED org.y:c", "MANAGED org.y:b", "HARMLESS org.y:a"), order);
        assertEquals(2, conflicts.count(Kind.MANAGED));
    }

    // ---- Baum von Maven -------------------------------------------------------------------------------------------

    /** Maven nennt {@code test-jar:tests}, die POM nur {@code test-jar}. */
    @Test
    void testJarFromMavensTreeIsFoundInThePom() throws IOException {
        TestPom app = app().dependency("org.x", "x", "1.0", "<type>test-jar</type>", "<scope>test</scope>");
        Conflict c = only(parse(app, "org.app:app:jar:1", "+- org.x:x:test-jar:tests:1.0:test", "\\- org.needs:t:jar:1:test",
                "   \\- (org.x:x:jar:tests:2.0:test - omitted for conflict with 1.0)"));

        assertEquals("org.x:x:jar:tests", c.getLabel());
        assertEquals(Kind.RISKY, c.getKind());
        assertOrigin(Origin.Type.DIRECT, appPom(), "<version>1.0<", c.getOrigin());
    }

    @Test
    void originThatDoesNotFitTheTreeIsNotClaimed() throws IOException {
        Conflict c = only(parse(app().dependency("org.x", "x", "1.0"), "org.app:app:jar:1", "+- org.x:x:jar:1.5:compile",
                "\\- org.needs:x2:jar:1:compile", "   \\- (org.x:x:jar:2.0:compile - omitted for conflict with 1.5)"));

        assertEquals("1.5", c.getVersion());
        assertEquals(Origin.Type.DIRECT, c.getOrigin().getType());
        assertNull(c.getOrigin().getFile());
        assertEquals(-1, c.getOrigin().getLine());
    }

    @Test
    void displacedVersionIsReportedEvenIfTheTreeHidesTheWinner() throws IOException {
        Conflict c = only(parse(app(), "org.app:app:jar:1", "\\- org.needs:x2:jar:1:compile",
                "   \\- (org.x:x:jar:2.0:compile - omitted for conflict with 1.0)"));

        assertEquals("1.0", c.getVersion());
        assertEquals(Kind.RISKY, c.getKind());
        assertNull(c.getOrigin());
    }

    // ---- Unvollständige Daten -------------------------------------------------------------------------------------

    @Test
    void missingPomMakesTheResultIncomplete() {
        ModuleConflicts conflicts = resolve(app().dependency("org.gone", "gone", "1"));

        assertEquals(List.of("org.gone:gone:1"), conflicts.getMissing());
        assertFalse(conflicts.isComplete());
    }

    @Test
    void missingBomAndParentOfTheModuleMakeTheResultIncomplete() {
        ModuleConflicts conflicts = resolve(app().parent("org.gone", "parent", "1").bom("org.gone", "bom", "2")
                .dependency("org.needs", "x1", "1"));

        assertEquals(List.of("org.gone:parent:1", "org.gone:bom:2"), conflicts.getMissing());
    }

    @Test
    void undeterminedVersionIsAGapAndNoConflict() {
        ModuleConflicts conflicts = resolve(app().dependency("org.x", "x", "${nowhere}").dependency("org.needs", "x2", "1"));

        assertTrue(conflicts.getConflicts().isEmpty());
        assertFalse(conflicts.isComplete());
    }

    @Test
    void completeResultHasNoGaps() {
        assertTrue(resolve(app().dependency("org.needs", "x1", "1")).isComplete());
    }
}
