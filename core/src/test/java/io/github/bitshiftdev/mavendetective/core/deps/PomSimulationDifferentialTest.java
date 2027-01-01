package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import io.github.bitshiftdev.mavendetective.core.testkit.MavenReference;
import io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles;
import io.github.bitshiftdev.mavendetective.core.testkit.TestPom;
import io.github.bitshiftdev.mavendetective.core.testkit.TestRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;

import static io.github.bitshiftdev.mavendetective.core.deps.DependencyResolverDifferentialTest.included;
import static io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles.read;
import static io.github.bitshiftdev.mavendetective.core.testkit.TestPom.exclusions;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Der simulierte Baum nach einer Änderung muss dem entsprechen, den Maven aus der wirklich geänderten POM sammelt.
 * Dazu schreibt jeder Test die simulierten Texte auf die Platte und fragt Maven.
 */
class PomSimulationDifferentialTest {

    private static final String LIB = "org.lib:lib";

    @TempDir
    Path tmp;
    private TestRepository repo;
    private Path project;

    @BeforeEach
    void setUp() {
        repo = TestRepository.at(tmp.resolve("repo"));
        project = tmp.resolve("project");
        // app → a → x → lib, app → b → x
        repo.pom(TestPom.of("org.a", "a", "1").dependency("org.x", "x", "1"));
        repo.pom(TestPom.of("org.b", "b", "1").dependency("org.x", "x", "1"));
        repo.pom(TestPom.of("org.x", "x", "1").dependency("org.lib", "lib", "1"));
        repo.pom("org.lib", "lib", "1");
    }

    private static TestPom app() {
        return TestPom.of("org.app", "app", "1").dependency("org.a", "a", "1").dependency("org.b", "b", "1");
    }

    private PomFile write(TestPom pom) {
        return read(ProjectFiles.module(project, pom));
    }

    private PomLocator locator() {
        return new PomLocator(project, repo.root());
    }

    private ExclusionPlanner.Plan plan(PomFile module, String ga) {
        PomLocator locator = locator();
        return new ExclusionPlanner(locator, locator.reactorPoms(), null).plan(module, ga);
    }

    private static List<FixAction> fixes(ExclusionPlanner.Plan plan, String... directs) {
        List<FixAction> out = new ArrayList<>();
        for (ExclusionPlanner.Way w : plan.getWays()) {
            if (directs.length == 0 || Arrays.asList(directs).contains(w.getLabel())) {
                assertNotNull(w.getFix(), w.getBlocked());
                out.add(w.getFix());
            }
        }
        return out;
    }

    /** Simuliert, schreibt die Texte und vergleicht jedes Modul mit Maven. */
    private PomSimulation.Result likeMaven(List<FixAction> fixes) {
        return likeMaven(simulation().apply(fixes));
    }

    private PomSimulation simulation() {
        PomLocator locator = locator();
        return new PomSimulation(locator, locator.reactorPoms(), null, null);
    }

    private PomSimulation.Result likeMaven(PomSimulation.Result result) {
        assertEquals(Collections.emptyList(), result.getProblems());
        for (Map.Entry<Path, String> e : result.getTexts().entrySet()) {
            ProjectFiles.write(e.getKey(), e.getValue());
        }
        for (UpgradeSimulator.ModuleResult m : result.getModules()) {
            if (!"pom".equals(m.getModule().getPackaging())) {
                assertEquals(String.join("\n", MavenReference.tree(m.getModule().getFile(), repo.root())),
                        String.join("\n", included(m.getAfter())), m.getName());
            }
        }
        return result;
    }

    private static DepNode lib(PomSimulation.Result result, PomFile module) {
        return result.module(module).getAfter().findIncluded("org.lib", "lib");
    }

    @Test
    void allWaysIncludeTheOneBehindADuplicate() {
        PomFile app = write(app());

        ExclusionPlanner.Plan plan = plan(app, LIB);

        assertEquals(2, plan.getWays().size());
        assertEquals("[org.a:a:1, org.x:x:1, org.lib:lib:1]", plan.getWays().get(0).getPath().toString());
        assertEquals("[org.b:b:1, org.x:x:1, org.lib:lib:1]", plan.getWays().get(1).getPath().toString());
        assertNull(lib(likeMaven(fixes(plan)), app));
    }

    @Test
    void exclusionOnlyAtTheWinnerRemovesItForNow() {
        PomFile app = write(app());

        assertNull(lib(likeMaven(fixes(plan(app, LIB), "org.a:a")), app));

        // ohne a kommt es über b zurück
        PomSimulation.Result later = likeMaven(Collections.singletonList(remove(app, "org.a:a", null, null)));
        assertEquals("1", lib(later, app).getVersion());
    }

    @Test
    void exclusionOnlyAtTheDuplicateChangesNothing() {
        PomFile app = write(app());

        PomSimulation.Result result = likeMaven(fixes(plan(app, LIB), "org.b:b"));

        assertTrue(result.module(app).isUnchanged());
        assertTrue(result.module(app).isTouched());
        ChangeEffect effect = ChangeEffect.of(result, app, LIB);
        assertEquals("Im Classpath ändert sich nichts.", effect.getModules().get(0).getLines().get(0).getText());
        assertEquals("org.lib:lib bleibt in Version 1, über org.a:a:1 → org.x:x:1 → org.lib:lib:1.",
                effect.getModules().get(0).getLines().get(1).getText());
    }

    @Test
    void dependencyFromTheParentIsExcludedThere() {
        ProjectFiles.write(project.resolve("pom.xml"), TestPom.of("org.app", "parent", "1").packaging("pom")
                .module("one").module("two").module("three").dependency("org.a", "a", "1").xml());
        PomFile one = read(ProjectFiles.module(project, TestPom.of(null, "one", null).parent("org.app", "parent", "1")));
        PomFile two = read(ProjectFiles.module(project, TestPom.of(null, "two", null).parent("org.app", "parent", "1")
                .dependency("org.lib", "lib", "1")));
        ProjectFiles.module(project, TestPom.of(null, "three", null).parent("org.app", "parent", "1")
                .dependency("org.b", "b", "1"));

        ExclusionPlanner.Plan plan = plan(one, LIB);
        PomSimulation.Result result = likeMaven(fixes(plan));

        assertEquals("parent", plan.getWays().get(0).getPom().getArtifactId());
        assertNull(lib(result, one));
        assertEquals("1", lib(result, two).getVersion());
        ChangeEffect effect = ChangeEffect.of(result, one, LIB);
        assertEquals("one", effect.getModules().get(0).getName());
        assertEquals("org.lib:lib:1 fällt weg.", effect.getModules().get(0).getLines().get(0).getText());
    }

    @Test
    void exclusionsFromTheManagementStayInForce() {
        repo.pom(TestPom.of("org.c", "c", "1").dependency("org.lib", "lib", "1").dependency("org.y", "y", "1")
                .dependency("org.z", "z", "1"));
        repo.pom("org.y", "y", "1");
        repo.pom("org.z", "z", "1");
        PomFile app = write(TestPom.of("org.app", "app", "1").managed("org.c", "c", "1", exclusions("org.y:y"))
                .dependency("org.c", "c", null));

        PomSimulation.Result result = likeMaven(fixes(plan(app, LIB)));

        assertNull(lib(result, app));
        assertNull(result.module(app).getAfter().findIncluded("org.y", "y"));
        assertNotNull(result.module(app).getAfter().findIncluded("org.z", "z"));
    }

    @Test
    void artifactAlreadyExcludedByTheManagementHasNoWay() {
        PomFile app = write(TestPom.of("org.app", "app", "1").managed("org.a", "a", "1", exclusions(LIB))
                .dependency("org.a", "a", null).dependency("org.b", "b", "1"));

        ExclusionPlanner.Plan plan = plan(app, LIB);

        assertEquals(1, plan.getWays().size());
        assertEquals("org.b:b", plan.getWays().get(0).getLabel());
        likeMaven(fixes(plan));
    }

    @Test
    void exclusionHitsEveryVariantAndExactlyTheRightEntry() {
        repo.pom(TestPom.of("org.c", "c", "1").dependency("org.lib", "lib", "1", "<classifier>linux</classifier>")
                .dependency("org.lib", "lib", "1"));
        PomFile app = write(TestPom.of("org.app", "app", "1")
                .dependency("org.c", "c", "1", "<classifier>extra</classifier>", exclusions(LIB))
                .dependency("org.c", "c", "1", "<type>test-jar</type>")
                .dependency("org.c", "c", "1"));

        ExclusionPlanner.Plan plan = plan(app, LIB);

        assertEquals("[jar, jar:linux]", plan.getVariants().toString());
        assertEquals(2, plan.getWays().size());
        assertEquals("org.c:c (test-jar)", plan.getWays().get(0).getLabel());
        assertEquals("org.c:c", plan.getWays().get(1).getLabel());
        assertNull(lib(likeMaven(fixes(plan)), app));
    }

    /** {@code c} brächte {@code x:1} mit, heute gilt aber das direkte {@code x:2} ohne {@code lib}. */
    @Test
    void wayBehindAnOverruledVersionIsNamed() {
        repo.pom("org.x", "x", "2");
        repo.pom(TestPom.of("org.c", "c", "1").dependency("org.lib", "lib", "1"));
        PomFile app = write(app().dependency("org.x", "x", "2").dependency("org.c", "c", "1"));

        ExclusionPlanner.Plan plan = plan(app, LIB);

        assertEquals(3, plan.getWays().size());
        assertEquals("Heute ohne Wirkung, weil von org.x:x eine andere Version als 1 gilt. Ändert sich das, käme es hierüber zurück.",
                plan.getWays().get(0).getLatent());
        assertNull(plan.getWays().get(2).getLatent());
    }

    @ParameterizedTest(name = "Startwert {0}")
    @MethodSource("seeds")
    void randomChangesLikeMaven(int seed) {
        DependencyResolverDifferentialTest.RandomProject random = DependencyResolverDifferentialTest.RandomProject.generate(seed, tmp);
        repo = random.repo;
        project = random.pom.getParent();
        PomFile app = read(random.pom);
        Random choice = new Random(seed);
        List<DepNode> transitive = new ArrayList<>();
        Set<String> direct = new LinkedHashSet<>();
        for (DepNode n : UpgradeSimulator.included(DependencyResolver.resolve(locator(), app).getRoot()).values()) {
            if (n.depth() == 1) {
                direct.add(n.ga());
            } else {
                transitive.add(n);
            }
        }
        if (transitive.isEmpty()) {
            return;
        }
        DepNode target = transitive.get(choice.nextInt(transitive.size()));

        List<FixAction> all = fixes(plan(app, target.ga()));
        PomSimulation.Result excluded = likeMaven(all);
        assertNull(excluded.module(app).getAfter().findIncluded(target.getGroupId(), target.getArtifactId()));

        // „alle Wege“ gilt auch noch, wenn eine direkte Dependency entfällt
        PomFile changed = read(random.pom);
        PomLocator locator = locator();
        PomSimulation simulation = new PomSimulation(locator, locator.reactorPoms(), null, null);
        for (String ga : direct) {
            PomSimulation.Result without = simulation.apply(removeAll(changed, ga));
            assertNull(without.module(changed).getAfter().findIncluded(target.getGroupId(), target.getArtifactId()), ga);
        }

        String pinned = target.getGroupId() + ":" + target.getArtifactId();
        List<FixAction> more = new ArrayList<>();
        more.add(remove(changed, direct.iterator().next(), null, null));
        more.add(FixAction.of(FixAction.PIN_VERSION, "", "file", changed.getFile().toString(), "artifact", pinned, "version", "2"));
        likeMaven(more);
    }

    static Stream<Integer> seeds() {
        boolean windows = System.getProperty("os.name", "").startsWith("Windows");
        return java.util.stream.IntStream.range(0, windows ? 20 : 150).boxed();
    }

    /** Die Zufallsprojekte deklarieren eine Dependency manchmal doppelt; entfallen soll sie ganz. */
    private static List<FixAction> removeAll(PomFile pom, String ga) {
        List<FixAction> out = new ArrayList<>();
        for (PomFile.Dep d : pom.getDependencies()) {
            if (ga.equals(d.ga())) {
                out.add(remove(pom, ga, null, null));
            }
        }
        return out;
    }

    /** Legt {@code org.lib:lib} in {@code app} auf {@code version} fest und vergleicht mit Maven. */
    private PomSimulation.Result setLib(PomFile app, String version) {
        PomSimulation.Result result = likeMaven(simulation().setVersion(app, UpgradeSimulator.Request.artifact("org.lib", "lib", version)));
        assertEquals(version, lib(result, app).getVersion());
        return result;
    }

    private static List<String> general(PomSimulation.Result result, PomFile module) {
        List<String> out = new ArrayList<>();
        for (ChangeEffect.Line l : ChangeEffect.of(result, module, LIB).getGeneral()) {
            out.add(l.getKind() + " " + l.getText());
        }
        return out;
    }

    private static List<String> effect(PomSimulation.Result result, PomFile module) {
        List<String> out = new ArrayList<>();
        for (ChangeEffect.Line l : ChangeEffect.of(result, module, LIB).getModules().get(0).getLines()) {
            out.add(l.getKind() + " " + l.getText());
        }
        return out;
    }

    private List<FixAction> removal(PomFile module, DepNode dependency) {
        PomLocator locator = locator();
        Set<Path> files = new LinkedHashSet<>();
        for (PomFile p : locator.reactorPoms()) {
            files.add(p.getFile());
        }
        DeclaredPlace place = DeclaredPlace.removal(locator.model(module), dependency, files);
        assertNull(place.getBlocked());
        return place.getFixes();
    }

    @Test
    void removedDependencyThatIsStillBroughtInNamesVersionAndPath() {
        repo.pom("org.lib", "lib", "2");
        PomFile app = write(app().managed("org.other", "other", "1").dependency("org.lib", "lib", "2"));

        PomSimulation.Result result = likeMaven(removal(app, new DepNode("org.lib", "lib", "jar", null, "2", null)));

        assertEquals("RESULT org.lib:lib wechselt von 2 auf 1, über org.a:a:1 → org.x:x:1 → org.lib:lib:1.", effect(result, app).get(0));
        assertTrue(result.getTexts().values().iterator().next().contains("<artifactId>other</artifactId>"));
    }

    /** Ohne die direkte Angabe gilt das Management, und das liegt unter dem, was {@code x} verlangt. */
    @Test
    void removedDependencyFallsBackToTheManagement() {
        repo.pom("org.lib", "lib", "0.9");
        PomFile app = write(app().managed("org.lib", "lib", "0.9").dependency("org.lib", "lib", "1"));

        List<String> effect = effect(likeMaven(removal(app, new DepNode("org.lib", "lib", "jar", null, "1", null))), app);

        assertEquals("RESULT org.lib:lib wechselt von 1 auf 0.9, über org.a:a:1 → org.x:x:1 → org.lib:lib:0.9.", effect.get(0));
        assertEquals("RISK Für org.lib:lib gilt dann Version 0.9, org.x:x:1 verlangt aber 1. "
                + "Gefahr von NoSuchMethodError oder NoClassDefFoundError.", effect.get(1));
    }

    @Test
    void removalHitsExactlyTheVariant() {
        PomFile app = write(app().dependency("org.lib", "lib", "1").dependency("org.lib", "lib", "1", "<classifier>linux</classifier>")
                .dependency("org.lib", "lib", "1", "<type>test-jar</type>"));

        PomSimulation.Result result = likeMaven(removal(app, new DepNode("org.lib", "lib", "jar", "linux", "1", null)));

        String text = result.getTexts().values().iterator().next();
        assertTrue(!text.contains("linux") && text.contains("test-jar"), text);
        assertEquals("RESULT org.lib:lib:linux:1 fällt weg.", effect(result, app).get(1));
    }

    @Test
    void dependencyDeclaredTwiceIsRemovedCompletely() {
        repo.pom("org.only", "only", "1");
        repo.pom("org.only", "only", "2");
        PomFile app = write(app().dependency("org.only", "only", "1").dependency("org.only", "only", "2"));

        PomSimulation.Result result = likeMaven(removal(app, new DepNode("org.only", "only", "jar", null, "2", null)));

        assertEquals(2, result.getSteps().size());
        assertNull(result.module(app).getAfter().findIncluded("org.only", "only"));
    }

    @Test
    void transitiveVersionIsSetInTheManagement() {
        repo.pom("org.lib", "lib", "2");
        PomFile app = write(app());

        PomSimulation.Result result = setLib(app, "2");

        assertEquals("PLACE <dependencyManagement> mit org.lib:lib:2 angelegt (app/pom.xml:7). "
                + "Kommt nur transitiv – ein Eintrag im dependencyManagement gilt für alle Vorkommen.",
                general(result, app).get(0));
        assertEquals("RESULT org.lib:lib wechselt von 1 auf 2, über org.a:a:1 → org.x:x:1 → org.lib:lib:2.", effect(result, app).get(0));
    }

    @Test
    void versionBelowARequestedOneWarns() {
        repo.pom("org.lib", "lib", "0.9");
        PomFile app = write(app());

        List<String> effect = effect(setLib(app, "0.9"), app);

        assertTrue(effect.get(1).startsWith("RISK Für org.lib:lib gilt dann Version 0.9, org.x:x:1 verlangt aber 1."), effect.toString());
    }

    @Test
    void versionIsSetWhereItComesFrom() {
        repo.pom("org.lib", "lib", "2");
        repo.pom("org.lib", "lib", "3");
        PomFile direct = write(app().dependency("org.lib", "lib", "2"));
        assertTrue(general(setLib(direct, "3"), direct).get(0).contains("Direkt angegeben in app"));

        PomFile property = write(app().property("lib.version", "2").dependency("org.lib", "lib", "${lib.version}"));
        assertTrue(general(setLib(property, "3"), property).get(0).contains("über die Property ${lib.version}, definiert in app"));

        PomFile managed = write(app().managed("org.lib", "lib", "2"));
        assertTrue(general(setLib(managed, "3"), managed).get(0).contains("Verwaltet in app"));
    }

    /** {@code lib-bom:2} verwaltet {@code lib:2}; {@code x} verlangt {@code lib:1}. */
    private PomFile withBom(String version) {
        repo.pom(TestPom.of("org.lib", "lib-bom", "2").packaging("pom").managed("org.lib", "lib", "2"));
        repo.pom("org.lib", "lib", "2");
        repo.pom("org.lib", "lib", "3");
        return write(app().property("bom.version", "2").bom("org.lib", "lib-bom", version));
    }

    @Test
    void bomWithTheSameNumberIsRaised() {
        PomFile app = withBom("2");
        repo.pom(TestPom.of("org.lib", "lib-bom", "3").packaging("pom").managed("org.lib", "lib", "3"));

        assertTrue(general(setLib(app, "3"), app).get(0).contains("das BOM wird gehoben"));
    }

    /** Das BOM 3 verwaltet noch lib 2: Gehoben brächte es die gewählte Version nicht. */
    @ParameterizedTest
    @ValueSource(strings = {"2", "${bom.version}"})
    void versionTheRaisedBomDoesNotBringIsSetOnItsOwn(String bomVersion) {
        PomFile app = withBom(bomVersion);
        repo.pom(TestPom.of("org.lib", "lib-bom", "3").packaging("pom").managed("org.lib", "lib", "2"));

        PomSimulation.Result result = setLib(app, "3");

        String place = general(result, app).get(0);
        assertTrue(place.contains("allein brächte org.lib:lib nicht auf Version 3 – der eigene Eintrag"), place);
        assertTrue(result.getTexts().values().iterator().next().contains("<version>" + bomVersion + "</version>"));
    }

    /** Das gehobene BOM verwaltet lib 2.5. Dass 3 so nicht ankommt, steht auch fest, wenn POMs unterhalb des BOMs fehlen. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void missingPomOfAManagedArtifactDoesNotLeaveTheVersionOpen(boolean siblingIsMissingToo) {
        PomFile app = withBom("2");
        TestPom raised = TestPom.of("org.lib", "lib-bom", "3").packaging("pom").managed("org.lib", "lib", "2.5");
        repo.pom(siblingIsMissingToo ? raised.managed("org.x", "x", "3") : raised);

        PomSimulation.Result result = setLib(app, "3");

        String place = general(result, app).get(0);
        assertTrue(place.contains("allein brächte org.lib:lib nicht auf Version 3 – der eigene Eintrag"), place);
        assertTrue(result.getTexts().values().iterator().next().contains("<version>2</version>"));
    }

    /** Ohne Management entscheidet der Baum; eine fehlende POM weiter oben könnte lib noch in 3 mitbringen. */
    @Test
    void missingPomAboveAnUnmanagedArtifactLeavesTheVersionOpen() {
        withBom("2");
        repo.pom(TestPom.of("org.lib", "lib-bom", "3").packaging("pom").managed("org.a", "a", "3"));
        repo.pom(TestPom.of("org.c", "c", "1").dependency("org.a", "a", "1"));
        PomFile app = write(TestPom.of("org.app", "app", "1").bom("org.lib", "lib-bom", "2").dependency("org.x", "x", "1")
                .dependency("org.c", "c", "1"));

        PomSimulation.Result result = simulation().setVersion(app, UpgradeSimulator.Request.artifact("org.lib", "lib", "3"));

        assertTrue(effect(result, app).get(0).startsWith("RESULT Ob für org.lib:lib danach Version 3 gilt, ist offen"),
                effect(result, app).toString());
    }

    /** Ohne die POM des neuen BOMs gälte im Baum lib 1. Das sagt nichts darüber, was Maven nimmt. */
    @Test
    void missingBomLeavesTheVersionOpen() {
        PomFile app = withBom("2");

        PomSimulation.Result result = simulation().setVersion(app, UpgradeSimulator.Request.artifact("org.lib", "lib", "3"));

        assertEquals(Arrays.asList("RESULT Ob für org.lib:lib danach Version 3 gilt, ist offen: Dafür fehlt lokal eine POM.",
                "GAP Das Ergebnis ist unvollständig. Lokal fehlt 1 POM: org.lib:lib-bom:3. Was davon abhängt, ist nicht berücksichtigt."),
                effect(result, app));
        assertTrue(ChangeEffect.of(result, app, LIB).isIncomplete());
    }

    /** Ein Eintrag im Management ändert nichts an einer direkten Angabe mit eigener Version. */
    @Test
    void versionThatDoesNotArriveWarns() {
        repo.pom("org.lib", "lib", "2");
        PomFile app = write(app().dependency("org.lib", "lib", "1"));

        PomSimulation.Result result = likeMaven(simulation().setVersion(app,
                UpgradeSimulator.Request.artifact("org.lib", "lib", "2").pinned()));

        assertTrue(effect(result, app).contains("RISK Die gewählte Version 2 kommt bei org.lib:lib nicht an."), effect(result, app).toString());
        assertTrue(ChangeEffect.of(result, app, LIB).isRisky());
    }

    @Test
    void gapsOfTheModuleItselfMakeEveryResultIncomplete() {
        repo.pom(TestPom.of("org.lib", "lib-bom", "2").packaging("pom").parent("org.lib", "lib-parent", "2"));
        PomFile app = write(app().bom("org.lib", "lib-bom", "2").bom("org.gone", "gone-bom", "1"));

        PomSimulation.Result result = simulation().apply(fixes(plan(app, LIB)));

        List<String> effect = effect(result, app);
        assertEquals("GAP Das Ergebnis ist unvollständig. Lokal fehlen 2 POMs: org.lib:lib-parent:2, org.gone:gone-bom:1. "
                + "Was davon abhängt, ist nicht berücksichtigt.", effect.get(effect.size() - 1));
        assertEquals(Arrays.asList("org.lib:lib-parent:2", "org.gone:gone-bom:1"), plan(app, LIB).getMissing());
    }

    /** Ein anderes Modul mit eigener Angabe bleibt unberührt; geplant wird nur für das gewählte. */
    @Test
    void otherModulesKeepTheirOwnVersion() {
        repo.pom("org.lib", "lib", "2");
        PomFile app = write(app().dependency("org.lib", "lib", "1"));
        PomFile other = write(TestPom.of("org.app", "other", "1").dependency("org.lib", "lib", "1"));

        PomSimulation.Result result = setLib(app, "2");

        assertEquals("1", lib(result, other).getVersion());
        assertEquals(1, result.getTexts().size());
    }

    @Test
    void requestedVersionsNameTheirRequesters() {
        repo.pom(TestPom.of("org.c", "c", "1").dependency("org.lib", "lib", "10"));
        repo.pom("org.lib", "lib", "10");
        PomFile app = write(app().managed("org.lib", "lib", "2").dependency("org.c", "c", "1").dependency("org.lib", "lib", "3"));
        repo.pom("org.lib", "lib", "3");

        assertEquals("{10=[org.c:c:1], 3=[], 1=[org.x:x:1]}", simulation().requestedVersions(app, "org.lib", "lib").toString());
    }

    private static FixAction remove(PomFile pom, String ga, String classifier, String type) {
        return FixAction.of(FixAction.REMOVE_DEPENDENCY, "", "file", pom.getFile().toString(), "artifact", ga,
                "classifier", classifier, "type", type);
    }
}
