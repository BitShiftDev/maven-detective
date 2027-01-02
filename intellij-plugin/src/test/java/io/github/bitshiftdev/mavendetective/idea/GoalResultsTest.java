package io.github.bitshiftdev.mavendetective.idea;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Wofür ein Ergebnis gilt und wie viele davon bleiben. */
class GoalResultsTest {

    private static final SavedGoal VERIFY = SavedGoal.phase("verify");
    private static final SavedGoal NIGHTLY = SavedGoal.configuration("Maven.Nightly", "Nightly");

    private final GoalResults results = new GoalResults();

    private static GoalRun run(SavedGoal goal, LaunchTarget target, String... modules) {
        return new GoalRun(goal, new GoalRun.Scope(target, List.of(modules)));
    }

    private void green(GoalRun run, long millis) {
        results.finished(new GoalResults.Result(run, true, millis));
    }

    @Test
    void targetAndModulesSeparateTwoRunsOfTheSameGoal() {
        green(run(VERIFY, LaunchTarget.MODULE, "core/pom.xml"), 1000);
        results.finished(new GoalResults.Result(run(VERIFY, LaunchTarget.ROOT, "pom.xml"), false, 2000));
        assertEquals(1000, results.of(run(VERIFY, LaunchTarget.MODULE, "core/pom.xml")).millis());
        assertFalse(results.of(run(VERIFY, LaunchTarget.ROOT, "pom.xml")).green());
        assertNull(results.of(run(VERIFY, LaunchTarget.WITH_REQUIRED, "core/pom.xml")));
        assertNull(results.of(run(VERIFY, LaunchTarget.MODULE, "app/pom.xml")));
        assertNull(results.of(run(SavedGoal.phase("test"), LaunchTarget.MODULE, "core/pom.xml")));
    }

    @Test
    void onlyTheLastRunCounts() {
        GoalRun run = run(VERIFY, LaunchTarget.MODULE, "core/pom.xml");
        green(run, 1000);
        results.finished(new GoalResults.Result(run, false, 3000));
        assertEquals(List.of(new GoalResults.Result(run, false, 3000)), results.all());
    }

    /** Nach einem Update des Plugins und getippt ist es dasselbe Goal. */
    @Test
    void pluginGoalIsFoundWithAnotherVersionAndTyped() {
        SavedGoal old = SavedGoal.pluginGoal(new PluginId("org.demo", "stamp-maven-plugin", "1.0"), "set", "stamp:set");
        SavedGoal fresh = SavedGoal.pluginGoal(new PluginId("org.demo", "stamp-maven-plugin", "2.0"), "set", "stamp:set");
        green(run(old, LaunchTarget.MODULE, "core/pom.xml"), 1000);
        assertEquals(1000, results.of(run(fresh, LaunchTarget.MODULE, "core/pom.xml")).millis());
        assertEquals(1000, results.of(run(SavedGoal.command("stamp:set"), LaunchTarget.MODULE, "core/pom.xml")).millis());
    }

    @Test
    void oldestResultsGoWhenThereAreTooMany() {
        for (int i = 0; i <= GoalResults.MAX; i++) {
            green(run(SavedGoal.command("verify -Dn=" + i), LaunchTarget.MODULE, "core/pom.xml"), i);
        }
        assertEquals(GoalResults.MAX, results.all().size());
        assertEquals(GoalResults.MAX, results.all().get(0).millis());
        assertNull(results.of(run(SavedGoal.command("verify -Dn=0"), LaunchTarget.MODULE, "core/pom.xml")));

        List<GoalResults.Result> tooMany = new ArrayList<>(results.all());
        tooMany.addAll(List.of(new GoalResults.Result(run(VERIFY, LaunchTarget.ROOT, "pom.xml"), true, 1), tooMany.get(0)));
        List<GoalResults.Result> expected = results.all();
        results.replace(tooMany);
        assertEquals(expected, results.all());
    }

    @Test
    void renamedConfigurationKeepsItsResultAndDeletedOneLosesIt() {
        SavedGoal renamed = SavedGoal.configuration("Maven.Night", "Night");
        green(GoalRun.configuration(NIGHTLY), 1000);
        green(run(VERIFY, LaunchTarget.ROOT, "pom.xml"), 2000);
        results.renamed(NIGHTLY, renamed);
        assertNull(results.of(GoalRun.configuration(NIGHTLY)));
        assertEquals(1000, results.of(GoalRun.configuration(renamed)).millis());
        results.forget(renamed);
        assertEquals(1, results.all().size());
    }

    // --- Pfade ---

    private static final Path BASE = Path.of("/work/shop");

    private static ReactorModule module(String directory, ReactorModule... modules) {
        Path pom = BASE.resolve(directory).resolve("pom.xml");
        return new ReactorModule(pom, "demo", String.valueOf(pom.getParent().getFileName()), "1.0", List.of(modules));
    }

    private static final LaunchContext IDE = new LaunchContext(List.of(module("", module("core"), module("app")), module("../tools")),
            Map.of(), MavenOptions.NONE, "mvn", null, false);

    private static GoalRun.Scope scope(LaunchTarget target, String... directories) {
        List<Path> poms = new ArrayList<>();
        for (String d : directories) {
            poms.add(BASE.resolve(d).resolve("pom.xml"));
        }
        return new ProjectPaths(BASE).scope(new GoalTarget(target, poms, "label"), IDE);
    }

    @Test
    void wholeBuildIsTheSameFromEveryModule() {
        GoalRun.Scope expected = new GoalRun.Scope(LaunchTarget.ROOT, List.of("pom.xml"));
        assertEquals(expected, scope(LaunchTarget.ROOT, "core"));
        assertEquals(expected, scope(LaunchTarget.ROOT, "core", "app"));
        assertEquals(expected, scope(LaunchTarget.ROOT, ""));
    }

    @Test
    void orderOfTheSelectionDoesNotMatter() {
        GoalRun.Scope expected = new GoalRun.Scope(LaunchTarget.MODULE, List.of("app/pom.xml", "core/pom.xml"));
        assertEquals(expected, scope(LaunchTarget.MODULE, "core", "app"));
        assertEquals(expected, scope(LaunchTarget.MODULE, "app", "core"));
    }

    @Test
    void pathsAreRelativeToTheProjectAndReadable() {
        ProjectPaths paths = new ProjectPaths(BASE);
        for (String relative : List.of("core/pom.xml", "pom.xml", "", "../tools/pom.xml")) {
            Path path = BASE.resolve(relative).normalize();
            assertEquals(relative, paths.relative(path));
            assertEquals(path, paths.absolute(relative));
        }
        assertEquals("/a/pom.xml", new ProjectPaths(null).relative(Path.of("/a/pom.xml")));
        assertEquals(Path.of("/a/pom.xml"), new ProjectPaths(null).absolute("/a/pom.xml"));
        assertNull(paths.absolute("a\0b"));
        assertTrue(new ProjectPaths(Path.of("relative")).relative(Path.of("/a/pom.xml")).startsWith("/a"));
    }
}
