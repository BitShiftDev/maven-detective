package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.idea.LaunchSwitches.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.github.bitshiftdev.mavendetective.idea.LaunchTarget.MODULE;
import static io.github.bitshiftdev.mavendetective.idea.LaunchTarget.ROOT;
import static io.github.bitshiftdev.mavendetective.idea.LaunchTarget.WITH_DEPENDENTS;
import static io.github.bitshiftdev.mavendetective.idea.LaunchTarget.WITH_REQUIRED;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.APP;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.CORE;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.G1;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.GROUP;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.OUTSIDE;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.context;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.module;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.request;
import static io.github.bitshiftdev.mavendetective.idea.SampleBuilds.sample;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Aus Befehl, Ziel, Modulen und Schaltern wird genau ein Lauf, oder es steht da, warum nicht. */
class LaunchPlannerTest {

    private static final ReactorModule ROOT_MODULE = SampleBuilds.ROOT;

    @BeforeEach
    void english() {
        MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.ENGLISH);
    }

    @AfterEach
    void reset() {
        MavenDetectiveBundle.useForTests(null);
    }

    private static LaunchPlan.Ready ready(LaunchRequest request, LaunchContext ide) {
        return assertInstanceOf(LaunchPlan.Ready.class, LaunchPlanner.plan(request, ide));
    }

    private static String blocked(LaunchRequest request, LaunchContext ide) {
        return assertInstanceOf(LaunchPlan.Blocked.class, LaunchPlanner.plan(request, ide)).reason();
    }

    private static String goals(LaunchRequest request, LaunchContext ide) {
        return String.join(" ", ready(request, ide).goals());
    }

    // --- Ziele ---

    static List<Arguments> targets() {
        List<Arguments> out = new ArrayList<>();
        out.add(Arguments.of(MODULE, List.of(CORE), "root", "install -pl :core", "core: install"));
        out.add(Arguments.of(MODULE, List.of(GROUP), "root", "install -pl :group,:g1,:g2", "group: install"));
        out.add(Arguments.of(WITH_REQUIRED, List.of(G1), "root", "install -pl :g1 -am", "g1 with required modules: install"));
        out.add(Arguments.of(WITH_REQUIRED, List.of(GROUP), "root", "install -pl :group,:g1,:g2 -am", "group with required modules: install"));
        out.add(Arguments.of(WITH_DEPENDENTS, List.of(CORE), "root", "install -pl :core -amd", "core with dependent modules: install"));
        out.add(Arguments.of(WITH_DEPENDENTS, List.of(GROUP), "root", "install -pl :group,:g1,:g2 -amd", "group with dependent modules: install"));
        out.add(Arguments.of(MODULE, List.of(CORE, APP), "root", "install -pl :core,:app", "core, app: install"));
        out.add(Arguments.of(ROOT, List.of(APP), "root", "install", "root, all modules: install"));
        for (LaunchTarget target : LaunchTarget.values()) {
            out.add(Arguments.of(target, List.of(ROOT_MODULE), "root", "install", "root, all modules: install"));
        }
        out.add(Arguments.of(MODULE, List.of(OUTSIDE), "outside", "install", "outside: install"));
        return out;
    }

    @ParameterizedTest
    @MethodSource("targets")
    void targetDecidesDirectoryAndArguments(LaunchTarget target, List<ReactorModule> modules, String directory, String goals,
                                            String name) {
        LaunchPlan.Ready plan = ready(request("install", target, modules.toArray(new ReactorModule[0])), sample());
        assertEquals(SampleBuilds.BASE.resolve(directory), plan.directory());
        assertEquals(List.of(goals.split(" ")), plan.goals());
        assertEquals("mvn " + goals, plan.command());
        assertEquals(name, plan.name());
        assertNull(plan.pomFileName());
    }

    @Test
    void submodulesOfAllLevelsAreListed() {
        ReactorModule deep = module("r/a/b/c", "c");
        ReactorModule a = module("r/a", "a", module("r/a/b", "b", deep), module("r/a/d", "d"));
        LaunchContext ide = context(module("r", "r", a, module("r/x", "x")));
        assertEquals("install -pl :a,:b,:c,:d", goals(request("install", MODULE, a), ide));
        assertEquals("install -pl :c", goals(request("install", MODULE, deep), ide));
        assertEquals("install -pl :b,:c,:a,:d",
                goals(request("install", MODULE, a.modules().get(0), a), ide));
    }

    @Test
    void ambiguousArtifactIdGetsItsGroupId() {
        ReactorModule first = new ReactorModule(Path.of("/w/r/one/pom.xml"), "org.one", "app", "1", List.of());
        ReactorModule second = new ReactorModule(Path.of("/w/r/two/pom.xml"), "org.two", "app", "1", List.of());
        ReactorModule other = new ReactorModule(Path.of("/w/r/core/pom.xml"), "org.one", "core", "1", List.of());
        ReactorModule root = new ReactorModule(Path.of("/w/r/pom.xml"), "org", "r", "1", List.of(first, second, other));
        ReactorModule elsewhere = new ReactorModule(Path.of("/w/s/pom.xml"), "org.three", "core", "1", List.of());
        LaunchPlan.Ready plan = ready(request("install", MODULE, second, other), context(root, elsewhere));
        assertEquals(List.of("install", "-pl", "org.two:app,:core"), plan.goals());
        assertEquals("org.two:app, core: install", plan.name());
    }

    @Test
    void secondRootBuildStartsInItsOwnDirectory() {
        ReactorModule lib = module("second/lib", "lib");
        LaunchContext ide = context(ROOT_MODULE, module("second", "second", lib));
        LaunchPlan.Ready plan = ready(request("install", MODULE, lib), ide);
        assertEquals(SampleBuilds.BASE.resolve("second"), plan.directory());
        assertEquals(List.of("install", "-pl", ":lib"), plan.goals());
    }

    @Test
    void manyModulesAreCountedInTheName() {
        assertEquals("core, g1, app and 1 more: install",
                ready(request("install", MODULE, CORE, G1, APP, SampleBuilds.G2), sample()).name());
    }

    // --- -N ---

    @ParameterizedTest
    @ValueSource(strings = {"install -N", "install --non-recursive", "install"})
    void nonRecursiveModuleStartsInItsDirectory(String command) {
        LaunchContext ide = command.equals("install") ? context(nonRecursive(), ROOT_MODULE) : sample();
        LaunchPlan.Ready plan = ready(request(command, MODULE, GROUP), ide);
        assertEquals(GROUP.directory(), plan.directory());
        assertEquals(List.of(command.split(" ")), plan.goals());
        assertEquals("group: " + command, plan.name());
        assertEquals(command.equals("install") ? "mvn install -N" : "mvn " + command, plan.command());
    }

    private static MavenOptions nonRecursive() {
        return new MavenOptions(false, Map.of(), false, false, true, false, false, null, "", "");
    }

    @Test
    void nonRecursiveDoesNotFitOtherTargets() {
        String reason = MavenDetectiveBundle.message("launch.reason.non.recursive");
        assertEquals(reason, blocked(request("install -N", WITH_REQUIRED, CORE), sample()));
        assertEquals(reason, blocked(request("install -N", WITH_DEPENDENTS, CORE), sample()));
        assertEquals(reason, blocked(request("install -N", MODULE, CORE, APP), sample()));
        assertEquals(MavenDetectiveBundle.message("launch.reason.non.recursive.setting"),
                blocked(request("install", WITH_REQUIRED, CORE), context(nonRecursive(), ROOT_MODULE)));
    }

    /** Ohne {@code -pl} scheitert nichts: Maven baut nur die POM im Root. */
    @Test
    void nonRecursiveRootStartsInTheRoot() {
        LaunchPlan.Ready plan = ready(request("-N install", ROOT, CORE), sample());
        assertEquals(ROOT_MODULE.directory(), plan.directory());
        assertEquals(List.of("-N", "install"), plan.goals());
        assertEquals("root: -N install", plan.name());
    }

    // --- eigene Auswahl im Befehl ---

    @ParameterizedTest
    @ValueSource(strings = {"install -pl :app", "install -pl=:app", "install -pl:app", "install --projects :app", "install --projects=:app",
            "install -f app/pom.xml", "install -fapp/pom.xml", "install --file app/pom.xml", "install --file=app/pom.xml"})
    void ownSelectionStaysAlone(String command) {
        LaunchPlan.Ready plan = ready(request(command, MODULE, CORE), sample());
        assertEquals(ROOT_MODULE.directory(), plan.directory());
        assertEquals(List.of(command.split(" ")), plan.goals());
        assertEquals("root: " + command, plan.name());
    }

    @ParameterizedTest
    @CsvSource({
            "install -pl :app,              WITH_REQUIRED,   install -pl :app",
            "install -pl :app -am,          WITH_REQUIRED,   install -pl :app -am",
            "install -pl :app --also-make,  WITH_REQUIRED,   install -pl :app --also-make",
            "install -pl :app -amd,         WITH_DEPENDENTS, install -pl :app -amd",
            "install -pl :app --also-make-dependents, WITH_DEPENDENTS, install -pl :app --also-make-dependents",
            "install -am,                   WITH_REQUIRED,   install -am -pl :core",
            "install --also-make-dependents, WITH_DEPENDENTS, install --also-make-dependents -pl :core",
            "install -N -pl :app,           WITH_REQUIRED,   install -N -pl :app",
            "install -f app/pom.xml,        WITH_REQUIRED,   install -f app/pom.xml",
    })
    void targetAddsNothingToAnOwnSelectionAndRepeatsNothing(String command, LaunchTarget target, String goals) {
        assertEquals(goals, goals(request(command, target, CORE), sample()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-ff", "-fae", "-fn", "-fos WARN"})
    void failureFlagIsNotAPom(String flag) {
        assertEquals("install " + flag + " -pl :core", goals(request("install " + flag, MODULE, CORE), sample()));
    }

    // --- anders benannte POM ---

    @Test
    void otherPomNameIsPassedForTheStartDirectory() {
        ReactorModule lib = new ReactorModule(Path.of("/w/r/lib/lib-pom.xml"), "t", "lib", "1", List.of());
        ReactorModule root = new ReactorModule(Path.of("/w/r/build.xml"), "t", "r", "1", List.of(lib));
        LaunchContext ide = context(root);

        LaunchPlan.Ready plan = ready(request("install", MODULE, lib), ide);
        assertEquals("build.xml", plan.pomFileName());
        assertEquals("mvn install -pl :lib -f build.xml", plan.command());

        LaunchPlan.Ready inModule = ready(request("install -N", MODULE, lib), ide);
        assertEquals("lib-pom.xml", inModule.pomFileName());
        assertEquals(lib.directory(), inModule.directory());

        assertEquals("build.xml", ready(request("install -pl :lib", MODULE, lib), ide).pomFileName());
        assertNull(ready(request("install -f x.xml", MODULE, lib), ide).pomFileName());
    }

    // --- Profile ---

    private static LaunchPlan.Ready profiles(Map<String, Boolean> imported, String command, Map<String, ProfileState> chosen) {
        LaunchContext ide = new LaunchContext(List.of(ROOT_MODULE), imported, MavenOptions.NONE, "mvn", null, false);
        return ready(new LaunchRequest(List.of(command.split(" ")), MODULE, SampleBuilds.poms(CORE), LaunchSwitches.CONFIGURED, chosen, Map.of(), null), ide);
    }

    @Test
    void laterProfileWinsAndStandsOnce() {
        LaunchPlan.Ready plan = profiles(Map.of("ci", true), "install -P!ci", Map.of("ci", ProfileState.ON));
        assertEquals(Map.of("ci", true), plan.profiles());
        assertEquals(List.of("install", "-pl", ":core"), plan.goals());
        assertEquals("mvn install -pl :core -Pci", plan.command());
        assertEquals("core: install -P!ci", plan.name());
    }

    @Test
    void commandGoesBeforeImport() {
        Map<String, Boolean> imported = new LinkedHashMap<>();
        imported.put("extra", true);
        imported.put("slow", false);
        Map<String, Boolean> expected = new LinkedHashMap<>(imported);
        expected.put("slow", true);
        expected.put("ci", true);
        expected.put("old", false);
        assertEquals(expected, profiles(imported, "-P slow install --activate-profiles=ci,-old", Map.of()).profiles());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-Pci", "-P ci", "-P=ci", "--activate-profiles ci", "--activate-profiles=ci", "-activate-profiles ci", "-activate-profiles=ci"})
    void everyWayToWriteAProfileIsKnown(String own) {
        assertEquals("mvn install -pl :core -Pci", profiles(Map.of("ci", false), "install " + own, Map.of()).command());
    }

    @Test
    void optionalProfileIsTheSameProfile() {
        assertEquals(Map.of("?ci", true), profiles(Map.of("ci", false), "install -P?ci", Map.of()).profiles());
        assertEquals(Map.of("ci", false), profiles(Map.of(), "install -P?ci", Map.of("ci", ProfileState.OFF)).profiles());
    }

    @Test
    void profileLeftToMavenIsNotInTheCommand() {
        Map<String, ProfileState> chosen = Map.of("ci", ProfileState.MAVEN);
        for (String command : List.of("install", "install -Pci", "install -P !ci", "install -P?ci")) {
            LaunchPlan.Ready plan = profiles(Map.of("ci", true), command, chosen);
            assertEquals(Map.of(), plan.profiles());
            assertEquals("mvn install -pl :core", plan.command());
        }
        assertEquals("mvn install -pl :core -Pdev,!slow", profiles(Map.of("ci", false), "install -Pdev", Map.of("ci", ProfileState.MAVEN,
                "slow", ProfileState.OFF)).command());
    }

    // --- Schalter ---

    private static LaunchPlan.Ready switched(String command, LaunchSwitches switches, MavenOptions options) {
        return ready(new LaunchRequest(List.of(command.split(" ")), ROOT, SampleBuilds.poms(CORE), switches, Map.of(), Map.of(), null),
                context(options, ROOT_MODULE));
    }

    static List<Arguments> switches() {
        List<Arguments> out = new ArrayList<>();
        String[][] forms = {{"-DskipTests", "-DskipTests=true"}, {"-o", "--offline"}, {"-U", "--update-snapshots"}};
        for (int i = 0; i < forms.length; i++) {
            for (State state : State.values()) {
                for (boolean ide : new boolean[] {true, false}) {
                    out.add(Arguments.of(i, state, ide, forms[i][0], forms[i][1]));
                }
            }
        }
        return out;
    }

    @ParameterizedTest
    @MethodSource("switches")
    void switchOverridesCommandAndIde(int index, State state, boolean ide, String flag, String longForm) {
        LaunchSwitches switches = new LaunchSwitches(index == 0 ? state : State.CONFIGURED, index == 1 ? state : State.CONFIGURED,
                index == 2 ? state : State.CONFIGURED);
        MavenOptions options = new MavenOptions(ide && index == 0, Map.of(), ide && index == 1, ide && index == 2, false, false, false,
                null, "", "");
        boolean on = state == State.ON || state == State.CONFIGURED && ide;

        LaunchPlan.Ready plan = switched("verify", switches, options);
        assertEquals(on ? List.of("verify", flag) : List.of("verify"), plan.goals());
        assertEquals(on ? "mvn verify " + flag : "mvn verify", plan.command());
        assertEquals(MavenOptions.NONE, plan.options());

        for (String own : List.of(flag, longForm)) {
            assertEquals(state == State.OFF ? List.of("verify") : List.of("verify", own),
                    switched("verify " + own, switches, options).goals());
        }
    }

    @Test
    void testsRunWhenSwitchedOffWhereverTheyAreSkipped() {
        LaunchSwitches off = new LaunchSwitches(State.OFF, State.CONFIGURED, State.CONFIGURED);
        MavenOptions options = new MavenOptions(true, Map.of("skipTests", "true", "env", "dev"), false, false, false, false, false,
                null, "", "");
        LaunchPlan.Ready plan = switched("verify -D skipTests -Dmaven.test.skip=true -Dx=1", off, options);
        assertEquals(List.of("verify", "-Dx=1"), plan.goals());
        assertEquals("mvn verify -Dx=1 -Denv=dev", plan.command());
    }

    @Test
    void ownSkipTestsValueGoesBeforeTheIde() {
        MavenOptions skip = new MavenOptions(true, Map.of(), false, false, false, false, false, null, "", "");
        assertEquals(List.of("verify", "-DskipTests=false"), switched("verify -DskipTests=false", LaunchSwitches.CONFIGURED, skip).goals());
        LaunchSwitches on = new LaunchSwitches(State.ON, State.CONFIGURED, State.ON);
        assertEquals(List.of("verify", "-DskipTests", "-U"), switched("verify -DskipTests=false -nsu", on, MavenOptions.NONE).goals());
    }

    @Test
    void settingsTheScriptDoesNotGetStandInTheCommand() {
        MavenOptions all = new MavenOptions(false, Map.of(), false, false, true, true, true, "2", "--fail-at-end", "--strict-checksums");
        LaunchPlan.Ready plan = switched("verify", LaunchSwitches.CONFIGURED, all);
        assertEquals(List.of("verify", "--fail-at-end", "--strict-checksums"), plan.goals());
        assertEquals("mvn verify --fail-at-end --strict-checksums -N -e -X -T 2", plan.command());
        assertEquals(List.of("verify", "-fn", "-c"), switched("verify -fn -c", LaunchSwitches.CONFIGURED, all).goals());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-T 7", "-T7", "-T=7", "--threads 7", "--threads=7", "-threads 7"})
    void ownThreadCountReplacesTheOneOfTheIde(String own) {
        MavenOptions two = new MavenOptions(false, Map.of(), false, false, false, false, false, "2", "", "");
        LaunchPlan.Ready plan = switched("verify " + own, LaunchSwitches.CONFIGURED, two);
        assertEquals("mvn verify " + own, plan.command());
        assertNull(plan.options().threads());
        assertEquals("2", switched("verify T -toolchains x", LaunchSwitches.CONFIGURED, two).options().threads());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-Dx=mine", "-D x=mine", "--define x=mine", "--define=x=mine", "-Dx"})
    void ownPropertyReplacesTheOneOfTheIde(String own) {
        MavenOptions runner = new MavenOptions(false, Map.of("x", "ide", "y", "ide"), false, false, false, false, false, null, "", "");
        LaunchPlan.Ready plan = switched("verify " + own, LaunchSwitches.CONFIGURED, runner);
        assertEquals("mvn verify " + own + " -Dy=ide", plan.command());
        assertEquals(Map.of("y", "ide"), plan.options().properties());
    }

    // --- nicht möglich ---

    @Test
    void reasonInsteadOfAStart() {
        LaunchRequest empty = new LaunchRequest(List.of(" "), MODULE, SampleBuilds.poms(CORE));
        assertEquals("Enter at least one goal.", blocked(empty, sample()));
        assertEquals("The Maven project is not loaded yet. Try again when the import has finished.",
                blocked(request("install", MODULE, CORE), context()));
        assertEquals("The selection does not belong to a Maven module.", blocked(request("install", ROOT), sample()));
        ReactorModule unknown = module("elsewhere", "x");
        assertEquals(unknown.pom() + " is not a Maven module of this project.", blocked(request("install", MODULE, unknown), sample()));
        for (LaunchTarget target : LaunchTarget.values()) {
            assertEquals("These modules belong to different builds (root, outside). Select modules of one build.",
                    blocked(request("install", target, CORE, OUTSIDE), sample()));
        }
    }

    @Test
    void tooLongLineIsOnlyAProblemOnWindows() {
        ReactorModule[] many = new ReactorModule[400];
        for (int i = 0; i < many.length; i++) {
            many[i] = module("r/g/m" + i, "a-rather-long-module-" + i);
        }
        ReactorModule group = module("r/g", "g", many);
        ReactorModule root = module("r", "r", group);
        LaunchRequest request = request("install", MODULE, group);
        assertEquals(3, ready(request, context(root)).goals().size());

        LaunchContext windows = new LaunchContext(List.of(root), Map.of(), MavenOptions.NONE, "mvn", null, true);
        assertTrue(blocked(request, windows).startsWith("The command is too long for Windows ("));
        assertEquals(1, ready(request("install", ROOT, group), windows).goals().size());
    }

    @Test
    void secretsAreMaskedInCommandAndName() {
        LaunchPlan.Ready plan = ready(request("deploy -Dnexus.token=abc", MODULE, CORE), sample());
        assertEquals("mvn deploy -Dnexus.token=*** -pl :core", plan.command());
        assertEquals("core: deploy -Dnexus.token=***", plan.name());
        assertTrue(plan.goals().contains("-Dnexus.token=abc"));
    }

    // --- Befehle nur aus Optionen ---

    @Test
    void optionsAloneNeedADefaultGoal() {
        String reason = "The command contains only options. Add a phase or a goal; the POM does not name a default goal.";
        for (LaunchTarget target : LaunchTarget.values()) {
            assertEquals(reason, blocked(request("-DskipTests -pl :core", target, CORE), sample()));
            assertEquals(reason, blocked(request("-DskipTests -T 4", target, CORE), sample()));
        }
        assertEquals("-DskipTests -f other.xml", goals(request("-DskipTests -f other.xml", MODULE, CORE), sample()));
    }

    /** Gemessen mit Maven 3.9.11: Es nimmt das Goal des Roots, und wenn das nicht dabei ist, das des ersten Moduls. */
    @Test
    void defaultGoalOfTheModuleThatMavenAsks() {
        ReactorModule core = new ReactorModule(CORE.pom(), "test", "core", "1.0", true, List.of());
        LaunchContext onlyCore = context(module("root", "root", core, APP));
        assertEquals("-DskipTests -pl :core", goals(request("-DskipTests", MODULE, core), onlyCore));
        blocked(request("-DskipTests", MODULE, APP), onlyCore);
        blocked(request("-DskipTests", ROOT, core), onlyCore);
        LaunchContext onlyRoot = context(new ReactorModule(ROOT_MODULE.pom(), "test", "root", "1.0", true, List.of(CORE, APP)));
        assertEquals("-DskipTests", goals(request("-DskipTests", ROOT, CORE), onlyRoot));
        assertEquals("-DskipTests -pl :core -am", goals(request("-DskipTests", WITH_REQUIRED, CORE), onlyRoot));
        blocked(request("-DskipTests", MODULE, CORE), onlyRoot);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-v", "--version", "-h", "-v -o", "-ep geheim", "-emp geheim", "--encrypt-password=geheim",
            "--encrypt-master-password geheim"})
    void versionAndHelpNeedNoGoal(String command) {
        assertTrue(goals(request(command, ROOT, CORE), sample()).startsWith(command));
    }

    @ParameterizedTest
    @CsvSource({"verify -pl,-pl", "verify -pl -am,-pl", "verify --threads,--threads", "-P,-P", "verify -rf -o,-rf"})
    void optionWithoutItsValueIsBlocked(String command, String option) {
        assertEquals("“" + option + "” needs a value.", blocked(request(command, MODULE, CORE), sample()));
    }

    @Test
    void valueMayStartWithADash() {
        assertEquals("verify -pl :core", goals(request("verify -P -dev", MODULE, CORE), sample()));
    }

    // --- Wiederholen ---

    private static String whyNotAgain(LaunchPlan.Ready plan, ReactorModule... roots) {
        return LaunchPlanner.whyNotAgain(plan, context(roots));
    }

    @Test
    void samePlanRunsAgainWhileItsModulesExist() {
        LaunchPlan.Ready group = ready(request("verify", MODULE, GROUP), sample());
        assertNull(whyNotAgain(group, ROOT_MODULE, OUTSIDE));
        assertEquals("The Maven project is not loaded yet. Try again when the import has finished.", whyNotAgain(group));
        assertEquals("The module root no longer exists.", whyNotAgain(group, OUTSIDE));
        assertNull(whyNotAgain(group, module("root", "root", GROUP)), "die anderen braucht der Lauf nicht");
        ReactorModule withoutG2 = module("root/group", "group", G1);
        assertEquals("The module g2 no longer exists.", whyNotAgain(group, module("root", "root", CORE, withoutG2, APP)));
    }

    /** {@code -pl :core} fände nichts, auch wenn die POM noch an ihrem Platz liegt. */
    @Test
    void renamedModuleIsGoneButTheRootMayHaveAnotherName() {
        LaunchPlan.Ready core = ready(request("verify", MODULE, CORE), sample());
        assertEquals("The module core no longer exists.", whyNotAgain(core, module("root", "root", module("root/core", "kernel"))));
        assertNull(whyNotAgain(core, module("root", "parent", CORE)));
        assertNull(whyNotAgain(ready(request("verify", ROOT, CORE), sample()), module("root", "parent")));
    }

    @Test
    void ownSelectionNeedsOnlyTheBuild() {
        LaunchPlan.Ready own = ready(request("verify -pl :gone", MODULE, CORE), sample());
        assertEquals(List.of(ROOT_MODULE.pom()), List.copyOf(own.modules().keySet()));
        assertNull(whyNotAgain(own, module("root", "root")));
    }

    @Test
    void nonRecursiveRunNeedsItsOwnModule() {
        LaunchPlan.Ready alone = ready(request("verify -N", MODULE, CORE), sample());
        assertEquals(List.of(CORE.pom()), List.copyOf(alone.modules().keySet()));
        assertEquals("The module core no longer exists.", whyNotAgain(alone, module("root", "root", APP)));
    }

    @Test
    void secretInCommandOrSettings() {
        assertFalse(ready(request("verify -Dtest=Box", MODULE, CORE), sample()).hasSecret());
        assertTrue(ready(request("deploy -Dpassword=hunter2", MODULE, CORE), sample()).hasSecret());
        assertTrue(ready(request("deploy -D password=hunter2", MODULE, CORE), sample()).hasSecret());
        MavenOptions options = MavenOptions.NONE.withoutPlanned(Map.of("repo.password", "hunter2"));
        assertTrue(ready(request("deploy", MODULE, CORE), context(options, ROOT_MODULE)).hasSecret());
    }
}
