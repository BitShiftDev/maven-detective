package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.openapi.project.Project;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.xmlb.XmlSerializer;
import org.jdom.Element;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Was sich das Projekt merkt: nach einem Neustart, nach dem Umbenennen und nach dem Löschen. */
public class ProjectGoalsTest extends FakeMavenTestCase {

    private static final SavedGoal VERIFY = SavedGoal.phase("verify");
    private static final SavedGoal STAMP = SavedGoal.pluginGoal(new PluginId("org.demo", "stamp-maven-plugin", "1.0"), "set", "stamp:set");
    private static final SavedGoal COMMAND = SavedGoal.command("clean install -Dtext=\"a & <b>\" -P '!ci'");

    private GoalMemory memory() {
        return ProjectGoals.of(getProject());
    }

    public void testUeberstehtEinenNeustartUndProjekteStoerenSichNicht() throws Exception {
        Path directory = Files.createDirectories(root.resolve("other"));
        Project other = PlatformTestUtil.loadAndOpenProject(directory, getTestRootDisposable());
        ProjectGoals.of(other).toggleFavourite(STAMP);
        ProjectGoals.of(other).toggleFavourite(VERIFY);
        ProjectGoals.of(other).toggleFavourite(COMMAND);
        ProjectGoals.of(other).used(VERIFY);
        ProjectGoals.of(other).used(COMMAND);
        ProjectGoals.of(other).used(STAMP);
        memory().used(SavedGoal.phase("clean"));
        List<GoalResults.Result> results = List.of(
                new GoalResults.Result(new GoalRun(STAMP, new GoalRun.Scope(LaunchTarget.WITH_REQUIRED, List.of("app/pom.xml", "core/pom.xml"))), false, 187_000),
                new GoalResults.Result(GoalRun.configuration(SavedGoal.configuration("Maven.Nightly", "Nightly")), true, 42_000),
                new GoalResults.Result(new GoalRun(COMMAND, new GoalRun.Scope(LaunchTarget.ROOT, List.of("pom.xml"))), true, 0));
        ProjectGoals.results(other).replace(results);
        PlatformTestUtil.saveProject(other, true);
        PlatformTestUtil.forceCloseProjectWithoutSaving(other);

        String workspace = Files.readString(directory.resolve(".idea/workspace.xml"));
        assertTrue(workspace, workspace.contains("org.demo:stamp-maven-plugin:set"));
        assertFalse("ohne Version", workspace.contains("1.0:set"));

        Project again = PlatformTestUtil.loadAndOpenProject(directory, getTestRootDisposable());
        assertEquals(new GoalMemory.Lists(List.of(STAMP, VERIFY, COMMAND), List.of(STAMP, COMMAND, VERIFY)), ProjectGoals.of(again).lists());
        assertEquals(new GoalMemory.Lists(List.of(), List.of(SavedGoal.phase("clean"))), memory().lists());
        assertEquals(results, ProjectGoals.results(again).all());
        assertEquals(List.of(), ProjectGoals.results(getProject()).all());
        PlatformTestUtil.forceCloseProjectWithoutSaving(again);
    }

    /** Eine neuere Version kennt vielleicht weitere Arten; der Rest bleibt lesbar. */
    public void testUnbekannteArtFehltNurSelbst() throws Exception {
        Element xml = com.intellij.openapi.util.JDOMUtil.load("""
                <state><favourites><goal kind="SOMETHING_NEW" value="clean verify -DskipTests" name="schnell"/>
                <goal kind="PHASE" value="verify" name="verify"/><goal kind="PHASE"/></favourites>
                <results><result green="true" millis="5" target="MOON"><goal kind="PHASE" value="verify"/></result>
                <result green="true" target="ROOT"><goal kind="PHASE" value="verify"/><module pom="pom.xml"/></result><result/>
                <result green="true" millis="5" target="ROOT"><goal kind="PHASE" value="verify"/><module pom="pom.xml"/></result></results>
                </state>""");
        ProjectGoals goals = getProject().getService(ProjectGoals.class);
        goals.loadState(XmlSerializer.deserialize(xml, ProjectGoals.Stored.class));
        assertEquals(new GoalMemory.Lists(List.of(VERIFY), List.of()), memory().lists());
        assertEquals(List.of(new GoalResults.Result(new GoalRun(VERIFY, new GoalRun.Scope(LaunchTarget.ROOT, List.of("pom.xml"))), true, 5)),
                ProjectGoals.results(getProject()).all());
    }

    private RunnerAndConfigurationSettings saved(String name) {
        RunnerAndConfigurationSettings settings = configuration("verify");
        settings.setName(name);
        RunManager.getInstance(getProject()).addConfiguration(settings);
        memory().toggleFavourite(SavedGoal.configuration(settings.getUniqueID(), name));
        memory().used(SavedGoal.configuration(settings.getUniqueID(), name));
        ProjectGoals.results(getProject()).finished(new GoalResults.Result(GoalRun.configuration(
                SavedGoal.configuration(settings.getUniqueID(), name)), true, 1000));
        return settings;
    }

    public void testUmbenannteRunKonfigurationBleibt() {
        RunnerAndConfigurationSettings settings = saved("Nachtlauf");
        settings.setName("Nightly");
        RunManager.getInstance(getProject()).addConfiguration(settings);   // so übernimmt der Dialog der IDE einen neuen Namen
        SavedGoal expected = SavedGoal.configuration(settings.getUniqueID(), "Nightly");
        assertEquals(new GoalMemory.Lists(List.of(expected), List.of(expected)), memory().lists());
        assertEquals(expected, ProjectGoals.results(getProject()).all().get(0).run().goal());
    }

    public void testGeloeschteRunKonfigurationIstVergessen() {
        RunnerAndConfigurationSettings settings = saved("Nachtlauf");
        RunManager.getInstance(getProject()).removeConfiguration(settings);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        assertEquals(GoalMemory.Lists.EMPTY, memory().lists());
        assertEquals(List.of(), ProjectGoals.results(getProject()).all());
    }

    /** Der Wechsel des Branches nimmt sie weg und bringt sie wieder. */
    public void testRunKonfigurationInEinerDateiDesProjektsBleibtGemerkt() {
        RunnerAndConfigurationSettings settings = saved("Nachtlauf");
        settings.storeInDotIdeaFolder();
        RunManager.getInstance(getProject()).removeConfiguration(settings);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        assertEquals(1, memory().lists().favourites().size());
        assertEquals(1, ProjectGoals.results(getProject()).all().size());
        GoalEntries entries = new GoalEntries(IdeMaven.goals(IdeMaven.goalConfigurations(getProject()), List.of(), List.of()), memory().lists());
        for (GoalEntries.Hit hit : entries.find("")) {
            assertInstanceOf(hit.entry(), GoalEntry.Phase.class);
        }
    }
}
