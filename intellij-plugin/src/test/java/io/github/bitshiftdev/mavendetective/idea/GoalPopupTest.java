package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.PlatformDataKeys;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.util.JDOMUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindowId;
import com.intellij.testFramework.PlatformTestUtil;
import org.jdom.Element;
import org.jetbrains.idea.maven.execution.MavenRunConfiguration;

import javax.swing.KeyStroke;
import java.awt.event.KeyEvent;
import java.util.List;

/** Das Popup von der Taste bis zum Prozess. */
public class GoalPopupTest extends GoalPopupTestCase {

    // --- Ohne Maus ---

    public void testOeffnenSuchenZielWechselnStartenUndSchliessen() throws Exception {
        projectJdk();
        openFor(editor(file("core/src/main/java/A.java")));
        assertEquals("Target: core", target());
        type("veri");
        assertEquals(List.of("verify"), names());
        tab();
        assertEquals("Target: core with required modules", target());
        assertEquals("veri", panel.search.getText());
        enter();
        started("Run", "verify", "-pl", ":core", "-am");
        assertTrue(popup.isDisposed());

        openFor(editor(file("core/src/main/java/A.java")));
        assertEquals("nichts davon ist gemerkt", "Target: core", target());
        assertEquals("", panel.search.getText());
        type("ins");
        press(GoalPanel.DEBUG, '\n');
        started("Debug", "install", "-pl", ":core");
        assertTrue(popup.isDisposed());

        openFor(editor(file("core/src/main/java/A.java")));
        type("ver");
        press(GoalPanel.CLOSE, (char) KeyEvent.VK_ESCAPE);
        assertTrue(popup.isDisposed());
        settled();
        assertEquals(2, lines.size());
    }

    public void testKeineTasteSchreibtEinZeichen() throws Exception {
        openFor(editor(file("core/src/main/java/A.java")));
        type("\"xyz");
        for (KeyStroke key : List.of(GoalPanel.NEXT_TARGET, GoalPanel.PREVIOUS_TARGET)) {
            press(key, '\t');
        }
        for (KeyStroke key : List.of(GoalPanel.RUN, GoalPanel.DEBUG)) {
            press(key, '\n');
        }
        down();
        assertEquals("\"xyz", panel.search.getText());
        settled();
        assertFalse(popup.isDisposed());
        assertEquals(List.of(), lines);
    }

    /** Nur {@code mvn} ist noch kein Befehl. */
    public void testKeinTreffer() throws Exception {
        openFor(editor(file("core/src/main/java/A.java")));
        type("mvn");
        assertEquals(0, panel.hits.getSize());
        assertEquals("No phase, plugin goal or run configuration matches “mvn”.", panel.list.getEmptyText().getText());
        enter();
        settled();
        assertFalse(popup.isDisposed());
        assertEquals(List.of(), lines);
    }

    public void testPfeiltastenWaehlenUndDasSuchfeldBehaeltDenFokus() throws Exception {
        openFor(editor(file("core/src/main/java/A.java")));
        assertEquals("clean", names().get(0));
        down();
        down();
        enter();
        started("Run", "compile", "-pl", ":core");
        assertFalse(panel.list.isFocusable());
        assertFalse(panel.targetLink.isFocusable());
        assertFalse(panel.search.getFocusTraversalKeysEnabled());
    }

    /** Wer schneller tippt, als die Module da sind, bekommt dasselbe. */
    public void testTastenVorDemErgebnisDesHintergrundsGelten() throws Exception {
        open(new RunGoalAction(), editor(file("core/src/main/java/A.java")));
        assertEquals("Looking for the module…", target());
        type("pack");
        tab();
        tab();
        enter();
        started("Run", "package", "-pl", ":core", "-amd");
        assertTrue(popup.isDisposed());
    }

    /** Die Run-Konfiguration kommt erst nach dem Tastendruck in die Liste und steht dort vor der Phase. */
    public void testFruehesEnterStartetWasBeimDrueckenGewaehltWar() throws Exception {
        projectJdk();
        var settings = configuration("validate");
        settings.setName("Verify alles");
        RunManager.getInstance(getProject()).addConfiguration(settings);
        for (KeyStroke key : List.of(GoalPanel.RUN, GoalPanel.DEBUG)) {
            open(new RunGoalAction(), editor(file("core/src/main/java/A.java")));
            type("ver");
            assertEquals(List.of("verify"), names());
            press(key, '\n');
            // Danach zählt nichts mehr, wie bei einem Popup, das schon zu ist
            type("i");
            tab();
            started(key == GoalPanel.RUN ? "Run" : "Debug", "verify", "-pl", ":core");
            assertTrue(popup.isDisposed());
        }
    }

    /** Ohne Treffer ist nichts gewählt, also startet auch nichts, was erst danach erscheint. */
    public void testFruehesEnterOhneTrefferStartetNichts() throws Exception {
        var settings = configuration("validate");
        settings.setName("Nachtlauf");
        RunManager.getInstance(getProject()).addConfiguration(settings);
        open(new RunGoalAction(), editor(file("core/src/main/java/A.java")));
        type("nacht");
        assertEquals(List.of(), names());
        enter();
        ready();
        PlatformTestUtil.waitWithEventsDispatching("Run-Konfiguration", () -> names().equals(List.of("Nachtlauf")), 30);
        settled();
        assertFalse(popup.isDisposed());
        assertEquals(List.of(), lines);
    }

    // --- Ziel ---

    public void testJedesZielStartetWasDasteht() throws Exception {
        String[][] expected = {{"Target: core", "verify", "-pl", ":core"},
                {"Target: core with required modules", "verify", "-pl", ":core", "-am"},
                {"Target: core with dependent modules", "verify", "-pl", ":core", "-amd"},
                {"Target: root, all modules", "verify"}};
        for (int i = 0; i < expected.length; i++) {
            openFor(editor(file("core/src/main/java/A.java")));
            for (int n = 0; n < i; n++) {
                tab();
            }
            assertEquals(expected[i][0], target());
            type("verify");
            enter();
            started("Run", List.of(expected[i]).subList(1, expected[i].length).toArray(new String[0]));
        }
    }

    public void testZielImRoot() throws Exception {
        open(new RunGoalAction.InRoot(), editor(file("core/src/main/java/A.java")));
        ready();
        assertEquals("Target: root, all modules", target());
        press(GoalPanel.NEXT_TARGET, '\t');
        assertEquals("Target: core", target());
        press(GoalPanel.PREVIOUS_TARGET, '\t');
        assertEquals("Target: root, all modules", target());
    }

    /** Dieselbe Taste tut auch im offenen Popup dasselbe. */
    public void testTasteImOffenenPopupStelltDasZielZurueck() throws Exception {
        openFor(editor(file("core/src/main/java/A.java")));
        type("ver");
        DataContext inside = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, getProject()).add(GoalPanel.KEY, panel).build();
        assertEquals(List.of("MavenDetective.RunGoalInRoot"), IdeKeys.press("control alt shift R", inside, popup.isModalContext(), true));
        assertEquals("Target: root, all modules", target());
        assertEquals(List.of("MavenDetective.RunGoal"), IdeKeys.press("control alt R", inside, popup.isModalContext(), true));
        assertEquals("Target: core", target());
        assertEquals("ver", panel.search.getText());
    }

    public void testModulDerOffenenDatei() throws Exception {
        assertTarget("Target: core", editor(file("core/src/main/java/A.java")));
        assertTarget("Target: g1", editor(file("group/g1/src/main/java/A.java")));
        assertTarget("Target: group", editor(file("group/notes.txt")));
        assertTarget("Target: app", editor(pomFile("app")));
        assertTarget("Target: outside", editor(pomFile("outside")));
        assertTarget("Target: root, all modules", editor(pomFile("")));
    }

    public void testAuswahlInProjektansichtUndMavenFenster() throws Exception {
        // Die offene Datei zählt dort nicht
        myFixture.openFileInEditor(file("group/g2/src/main/java/A.java"));
        for (String window : List.of(ToolWindowId.PROJECT_VIEW, "Maven")) {
            assertTarget("Target: core", selected(window, pomFile("core")));
            assertTarget("Target: core, app", selected(window, pomFile("core"), pomFile("app")));
        }
        assertTarget("Target: core", selected(ToolWindowId.PROJECT_VIEW, file("core/src/A.java"), file("core/src/B.java")));
        assertTarget("Target: app", selected(ToolWindowId.PROJECT_VIEW, pomFile("app").getParent()));
        // Eine Phase im Maven-Fenster ist selbst keine Datei, gehört aber zu einem Modul
        assertTarget("Target: app", SimpleDataContext.builder().add(CommonDataKeys.PROJECT, getProject())
                .add(PlatformDataKeys.TOOL_WINDOW, toolWindow("Maven")).add(CommonDataKeys.VIRTUAL_FILE, pomFile("app")).build());
        // Anderswo zählt die offene Datei, auch wenn dort etwas gewählt ist
        assertTarget("Target: g2", selected("Commit", pomFile("core")));
    }

    private void assertTarget(String expected, DataContext context) {
        openFor(context);
        assertEquals(expected, target());
        press(GoalPanel.CLOSE, (char) KeyEvent.VK_ESCAPE);
    }

    public void testMehrereModuleStartenZusammen() throws Exception {
        openFor(selected(ToolWindowId.PROJECT_VIEW, pomFile("core"), pomFile("app")));
        type("verify");
        enter();
        started("Run", "verify", "-pl", ":core,:app");
    }

    public void testDateiOhneModulBeiMehrerenBuilds() throws Exception {
        openFor(editor(outsideOfEveryModule()));
        assertEquals("Target: select a build", target());
        assertEquals("The selection does not belong to a module, and the project has several builds. Select one with Tab or the mouse.",
                reason());
        type("verify");
        enter();
        settled();
        assertFalse(popup.isDisposed());
        assertEquals(List.of(), lines);

        tab();
        assertEquals("Target: root, all modules", target());
        assertNull(reason());
        panel.choose(panel.options().get(1));
        assertEquals("Target: outside", target());
        enter();
        nextRun();
        assertEquals(root.resolve("outside").toString(), directory());
    }

    // --- Run-Konfigurationen ---

    private RunnerAndConfigurationSettings saved(String name, String directory, String... goals) {
        RunnerAndConfigurationSettings settings = configuration(goals);
        settings.setName(name);
        parameters(settings).setWorkingDirPath(root.resolve(directory).toString());
        RunManager.getInstance(getProject()).addConfiguration(settings);
        return settings;
    }

    private static String written(RunnerAndConfigurationSettings settings) {
        Element out = new Element("configuration");
        ((MavenRunConfiguration) settings.getConfiguration()).writeExternal(out);
        return JDOMUtil.write(out);
    }

    public void testRunKonfigurationStartetUnveraendert() throws Exception {
        RunnerAndConfigurationSettings nightly = saved("Verify alles", "group", "clean", "verify", "-Pnightly");
        RunnerAndConfigurationSettings temporary = saved("Verify einmal", "", "verify");
        temporary.setTemporary(true);
        String before = written(nightly);
        openFor(editor(file("core/src/main/java/A.java")));
        assertEquals(List.of("Verify alles", "clean", "validate", "compile", "test", "package", "verify", "install",
                "deploy", "site"), names());
        type("verify");
        assertEquals(List.of("verify", "Verify alles"), names());
        assertEquals("Target: core", target());
        down();
        assertEquals("Starts as saved, not for core", target());
        tab();
        enter();
        BuildDoctorService.Run finished = nextRun();
        assertEquals("Verify alles", finished.name());
        assertEquals(root.resolve("group").toString(), directory());
        List<String> arguments = arguments();
        assertTrue(arguments.toString(), arguments.containsAll(List.of("clean", "verify", "-Pnightly")));
        assertFalse(arguments.contains("-pl"));
        assertEquals(before, written(nightly));
        assertTrue(popup.isDisposed());
    }

    /** Ohne Suchtext steht oft eine Run-Konfiguration oben. Wer erst das Ziel wechselt und dann tippt, soll es behalten. */
    public void testZielLaesstSichAuchBeiEinerRunKonfigurationWechseln() throws Exception {
        saved("Verify alles", "", "verify");
        openFor(editor(file("core/src/main/java/A.java")));
        assertEquals("Starts as saved, not for core", target());
        tab();
        assertEquals("Starts as saved, not for core with required modules", target());
        type("verify");
        assertEquals("Target: core with required modules", target());
    }

    public void testGeloeschteRunKonfigurationStartetNicht() throws Exception {
        RunnerAndConfigurationSettings gone = saved("Nachtlauf", "", "verify");
        openFor(editor(file("core/src/main/java/A.java")));
        type("nacht");
        RunManager.getInstance(getProject()).removeConfiguration(gone);
        enter();
        settled();
        assertEquals("This run configuration no longer exists.", reason());
        assertFalse(popup.isDisposed());
        assertEquals(List.of(), lines);
    }

    // --- Nicht möglich ---

    public void testModuleAusVerschiedenenBuilds() throws Exception {
        openFor(selected(ToolWindowId.PROJECT_VIEW, pomFile("core"), pomFile("outside")));
        String expected = "These modules belong to different builds (root, outside). Select modules of one build.";
        assertEquals(expected, reason());
        type("verify");
        enter();
        settled();
        assertEquals(expected, reason());
        assertFalse(popup.isDisposed());
        assertEquals(List.of(), lines);
    }

    public void testScreenreaderErfahrenAuswahlUndZiel() throws Exception {
        openFor(editor(file("core/src/main/java/A.java")));
        type("verify");
        assertEquals("verify, Phase. Target: core. Tests: on. Online. Snapshots: normal. Profiles: Maven decides. Command: mvn verify -pl :core. Folder: " + shownFolder(), spoken());
        tab();
        assertEquals("verify, Phase. Target: core with required modules. Tests: on. Online. Snapshots: normal. Profiles: Maven decides. Command: mvn verify -pl :core -am. Folder: " + shownFolder(), spoken());
        assertEquals("Search for a goal", panel.search.getAccessibleContext().getAccessibleName());
        assertEquals("Target: core with required modules", panel.targetLink.getAccessibleContext().getAccessibleName());
    }

    public void testOhneOffeneDatei() {
        for (VirtualFile f : FileEditorManager.getInstance(getProject()).getOpenFiles()) {
            FileEditorManager.getInstance(getProject()).closeFile(f);
        }
        openFor(SimpleDataContext.getProjectContext(getProject()));
        assertEquals("Target: select a build", target());
    }
}
