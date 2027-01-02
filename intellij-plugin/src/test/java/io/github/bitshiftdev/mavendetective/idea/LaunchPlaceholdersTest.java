package io.github.bitshiftdev.mavendetective.idea;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.APP;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.CORE;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.GROUP;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.ROOT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Platzhalter im Befehl: bestimmt, offen mit Vorschlag oder mit einem Grund nicht möglich. */
class LaunchPlaceholdersTest {

    private static final EditorClass NESTED = new EditorClass("com.acme", "OrderTest", "OrderTest$Totals", "sumsUp");

    @BeforeEach
    void english() {
        MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.ENGLISH);
    }

    @AfterEach
    void reset() {
        MavenDetectiveBundle.useForTests(null);
    }

    private static LaunchPlan plan(List<String> command, LaunchTarget target, EditorClass editor, Map<String, String> values,
                                   ReactorModule... modules) {
        LaunchRequest request = new LaunchRequest(command, target, SampleBuilds.poms(modules), LaunchSwitches.CONFIGURED, Map.of(), values, null);
        return LaunchPlanner.plan(request, new LaunchContext(List.of(ROOT), Map.of(), MavenOptions.NONE, "mvn", editor, false));
    }

    private static List<String> goals(String argument, EditorClass editor, Map<String, String> values) {
        return assertInstanceOf(LaunchPlan.Ready.class, plan(List.of("test", argument), LaunchTarget.ROOT, editor, values, CORE)).goals();
    }

    private static LaunchPlan.Blocked blocked(LaunchPlan plan) {
        return assertInstanceOf(LaunchPlan.Blocked.class, plan);
    }

    @ParameterizedTest
    @CsvSource({
            "$class$,               OrderTest",
            "$fullClass$,           com.acme.OrderTest",
            "$classWithMethod$,     OrderTest$Totals#sumsUp",
            "$fullClassWithMethod$, com.acme.OrderTest$Totals#sumsUp",
    })
    void classPlaceholders(String placeholder, String value) {
        assertEquals(List.of("test", "-Dtest=" + value), goals("-Dtest=" + placeholder, NESTED, Map.of()));
    }

    @Test
    void withoutMethodOrPackageOnlyTheClass() {
        EditorClass plain = new EditorClass("", "OrderTest", "OrderTest", null);
        assertEquals(List.of("test", "OrderTest,OrderTest"), goals("$fullClass$,$fullClassWithMethod$", plain, Map.of()));
    }

    @Test
    void moduleNameFollowsTheTarget() {
        LaunchPlan core = plan(List.of("test", "-Dname=$moduleName$"), LaunchTarget.MODULE, null, Map.of(), CORE);
        LaunchPlan root = plan(List.of("test", "-Dname=$moduleName$"), LaunchTarget.ROOT, null, Map.of(), CORE);
        assertEquals("mvn test -Dname=core -pl :core", assertInstanceOf(LaunchPlan.Ready.class, core).command());
        assertEquals("mvn test -Dname=root", assertInstanceOf(LaunchPlan.Ready.class, root).command());
        assertEquals("“$moduleName$” needs a single selected module.",
                blocked(plan(List.of("$moduleName$"), LaunchTarget.MODULE, null, Map.of(), CORE, APP)).reason());
    }

    @Test
    void openPlaceholdersComeOnceWithSuggestion() {
        List<String> command = List.of("deploy", "-pl", "$modules$", "-Dv=$version$", "-Dw=$version$", "-Denv=$env$");
        LaunchPlan.Blocked open = blocked(plan(command, LaunchTarget.MODULE, null, Map.of(), GROUP));
        assertEquals("Values are missing for: $modules$, $version$, $env$", open.reason());
        assertEquals(List.of(new LaunchPlaceholders.Open("modules", ":g1,:g2"), new LaunchPlaceholders.Open("version", "1.0"),
                new LaunchPlaceholders.Open("env", null)), open.open());

        LaunchPlan some = plan(command, LaunchTarget.MODULE, null, Map.of("modules", ":g1", "version", "2.0"), GROUP);
        assertEquals(List.of(new LaunchPlaceholders.Open("env", null)), blocked(some).open());

        LaunchPlan all = plan(command, LaunchTarget.MODULE, null, Map.of("modules", ":g1", "version", "2.0", "env", "my dev"), GROUP);
        LaunchPlan.Ready ready = assertInstanceOf(LaunchPlan.Ready.class, all);
        assertEquals(List.of("deploy", "-pl", ":g1", "-Dv=2.0", "-Dw=2.0", "-Denv=my dev"), ready.goals());
        assertEquals("mvn deploy -pl :g1 -Dv=2.0 -Dw=2.0 \"-Denv=my dev\"", ready.command());
        assertEquals(ROOT.directory(), ready.directory());
    }

    @Test
    void noSuggestionWithoutSubmodulesOrCommonVersion() {
        LaunchPlan.Blocked open = blocked(plan(List.of("$modules$", "$version$"), LaunchTarget.MODULE, null, Map.of(), CORE));
        assertEquals(List.of(new LaunchPlaceholders.Open("modules", null), new LaunchPlaceholders.Open("version", "1.0")), open.open());
    }

    /** Sonst nähme {@code -pl} das nächste Argument als Modul. */
    @Test
    void emptyArgumentStaysOpen() {
        LaunchPlan plan = plan(List.of("-pl", "$modules$", "install"), LaunchTarget.MODULE, null, Map.of("modules", ""), GROUP);
        assertEquals(1, blocked(plan).open().size());
        assertEquals(List.of("test", "-Denv="), goals("-Denv=$env$", null, Map.of("env", "")));
    }

    @Test
    void replacedOnlyOnce() {
        assertEquals(List.of("test", "$b$-$version$"), goals("$a$-$b$", null, Map.of("a", "$b$", "b", "$version$")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-Da=$x -Db=$y", "$", "$$", "5$", "-Dtest=Outer$Inner", "$HOME/x"})
    void singleDollarsStay(String argument) {
        assertEquals(List.of("test", argument), goals(argument, null, Map.of()));
    }

    @Test
    void reasonWithoutClass() {
        for (String name : List.of("class", "fullClass", "classWithMethod", "fullClassWithMethod")) {
            LaunchPlan.Blocked plan = blocked(plan(List.of("test", "$" + name + "$"), LaunchTarget.ROOT, null, Map.of(), CORE));
            assertEquals("“$" + name + "$” needs an open Java or Kotlin file.", plan.reason());
            assertTrue(plan.open().isEmpty());
        }
        EditorClass noClass = new EditorClass("com.acme", "package-info", null, null);
        assertEquals("“$classWithMethod$” needs a class, and package-info does not contain one.",
                blocked(plan(List.of("test", "$classWithMethod$"), LaunchTarget.ROOT, noClass, Map.of(), CORE)).reason());
    }

    @Test
    void editorIsOnlyReadForClassPlaceholders() {
        assertTrue(LaunchPlaceholders.needEditor(List.of("test", "-Dtest=$fullClass$")));
        assertFalse(LaunchPlaceholders.needEditor(List.of("test", "-Dname=$moduleName$", "class")));
    }
}
