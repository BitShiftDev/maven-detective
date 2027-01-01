package io.github.bitshiftdev.mavendetective.idea;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.APP;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.CORE;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.G1;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.G2;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.GROUP;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.OUTSIDE;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.ROOT;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.context;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.sample;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Welche Ziele zur Wahl stehen, wie sie heißen und welches gilt. */
class GoalTargetsTest {

    @BeforeEach
    void english() {
        MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.ENGLISH);
    }

    @AfterEach
    void reset() {
        MavenDetectiveBundle.useForTests(null);
    }

    private static List<GoalTarget> options(LaunchContext ide, ReactorModule... modules) {
        List<Path> poms = new ArrayList<>();
        for (ReactorModule m : modules) {
            poms.add(m.pom());
        }
        return GoalTarget.of(poms, ide);
    }

    private static List<String> labels(List<GoalTarget> options) {
        List<String> out = new ArrayList<>();
        for (GoalTarget t : options) {
            out.add(t.label());
        }
        return out;
    }

    private static GoalTargets loaded(LaunchTarget start, List<GoalTarget> options) {
        GoalTargets targets = new GoalTargets(start);
        targets.load(options);
        return targets;
    }

    private static String current(GoalTargets targets) {
        assertNotNull(targets.current());
        return targets.current().label();
    }

    // --- Was zur Wahl steht ---

    @Test
    void moduleHasFourTargets() {
        assertEquals(List.of("core", "core with required modules", "core with dependent modules", "root, all modules"),
                labels(options(sample(), CORE)));
    }

    @Test
    void severalModulesAreNamedTogether() {
        assertEquals("core, app", options(sample(), CORE, APP).get(0).label());
        assertEquals("core, group, g1 and 2 more", options(sample(), CORE, GROUP, G1, G2, APP).get(0).label());
    }

    @Test
    void rootIsTheWholeBuildForEveryTarget() {
        assertEquals(List.of("root, all modules"), labels(options(sample(), ROOT)));
        assertEquals(List.of("root, all modules"), labels(options(sample(), CORE, ROOT)));
        assertEquals(List.of("outside"), labels(options(sample(), OUTSIDE)));
    }

    /** Jedes Ziel heißt wie der Lauf, der daraus wird. */
    @Test
    void labelIsTheNameOfTheRun() {
        for (ReactorModule m : List.of(CORE, GROUP, G1, ROOT, OUTSIDE)) {
            for (GoalTarget t : options(sample(), m)) {
                LaunchPlan plan = LaunchPlanner.plan(new LaunchRequest(List.of("verify"), t.target(), t.poms()), sample());
                assertEquals(t.label() + ": verify", ((LaunchPlan.Ready) plan).name());
            }
        }
    }

    @Test
    void withoutModuleEveryBuildIsATarget() {
        assertEquals(List.of("root, all modules"), labels(options(context(ROOT))));
        assertEquals(List.of("root, all modules", "outside"), labels(options(sample())));
    }

    @Test
    void modulesOfDifferentBuildsAreOneTargetWithReason() {
        List<GoalTarget> options = options(sample(), CORE, OUTSIDE);
        assertEquals(List.of("core, outside"), labels(options));
        assertTrue(LaunchPlanner.plan(new LaunchRequest(List.of("verify"), options.get(0).target(), options.get(0).poms()), sample())
                instanceof LaunchPlan.Blocked);
    }

    @Test
    void nothingBeforeTheImport() {
        assertEquals(List.of(), options(context(), CORE));
        assertEquals(List.of(), options(context()));
    }

    // --- Umschalten ---

    @Test
    void startsWithTheWantedTargetAndGoesRound() {
        GoalTargets targets = loaded(LaunchTarget.MODULE, options(sample(), CORE));
        assertEquals("core", current(targets));
        targets.next();
        assertEquals("core with required modules", current(targets));
        targets.previous();
        targets.previous();
        assertEquals("root, all modules", current(targets));
        targets.next();
        assertEquals("core", current(targets));
        assertEquals("root, all modules", current(loaded(LaunchTarget.ROOT, options(sample(), CORE))));
    }

    @Test
    void severalBuildsNeedAChoice() {
        for (LaunchTarget start : List.of(LaunchTarget.MODULE, LaunchTarget.ROOT)) {
            GoalTargets targets = loaded(start, options(sample()));
            assertNull(targets.current());
            assertTrue(targets.needsChoice());
            targets.next();
            assertEquals("root, all modules", current(targets));
            assertFalse(targets.needsChoice());

            GoalTargets backwards = loaded(start, options(sample()));
            backwards.previous();
            assertEquals("outside", current(backwards));
        }
    }

    @Test
    void oneBuildNeedsNoChoice() {
        assertEquals("root, all modules", current(loaded(LaunchTarget.MODULE, options(context(ROOT)))));
    }

    @Test
    void stepsBeforeLoadingCount() {
        GoalTargets targets = new GoalTargets(LaunchTarget.MODULE);
        targets.next();
        targets.next();
        assertNull(targets.current());
        assertFalse(targets.needsChoice());
        targets.load(options(sample(), CORE));
        assertEquals("core with dependent modules", current(targets));
    }

    @Test
    void choiceSurvivesTheNextImport() {
        GoalTargets targets = loaded(LaunchTarget.MODULE, options(sample(), CORE));
        targets.next();
        targets.load(options(sample(), CORE));
        assertEquals("core with required modules", current(targets));
        targets.load(options(sample(), APP));
        assertEquals("app", current(targets));
    }

    @Test
    void importAfterAnEmptyProjectStartsWithTheWantedTarget() {
        GoalTargets targets = loaded(LaunchTarget.ROOT, List.of());
        targets.next();
        assertNull(targets.current());
        targets.load(options(sample(), CORE));
        assertEquals("root, all modules", current(targets));
    }

    @Test
    void restartForgetsTheChoice() {
        GoalTargets targets = loaded(LaunchTarget.MODULE, options(sample(), CORE));
        targets.next();
        targets.restart(LaunchTarget.ROOT);
        assertEquals("root, all modules", current(targets));
    }
}
