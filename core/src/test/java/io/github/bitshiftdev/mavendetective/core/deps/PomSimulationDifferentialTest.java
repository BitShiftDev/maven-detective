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
        PomLocator locator = locator();
        PomSimulation.Result result = new PomSimulation(locator, locator.reactorPoms(), null, null).apply(fixes);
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

    private static FixAction remove(PomFile pom, String ga, String classifier, String type) {
        return FixAction.of(FixAction.REMOVE_DEPENDENCY, "", "file", pom.getFile().toString(), "artifact", ga,
                "classifier", classifier, "type", type);
    }
}
