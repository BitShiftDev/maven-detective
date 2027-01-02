package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.notification.Notification;
import com.intellij.notification.Notifications;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionUiKind;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.Presentation;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.util.JDOMUtil;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.xmlb.XmlSerializer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.idea.maven.execution.MavenRunner;

import javax.swing.KeyStroke;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** „Letztes Goal wiederholen“, vom Menü bis zum Prozess. */
public class RepeatGoalTest extends GoalPopupTestCase {

    private final List<String> messages = new ArrayList<>();
    private AnAction repeat;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        repeat = ActionManager.getInstance().getAction("MavenDetective.RepeatGoal");
        getProject().getMessageBus().connect(getTestRootDisposable()).subscribe(Notifications.TOPIC, new Notifications() {
            @Override
            public void notify(@NotNull Notification notification) {
                messages.add(notification.getContent());
            }
        });
    }

    private AnActionEvent event() {
        return AnActionEvent.createEvent(repeat, SimpleDataContext.getProjectContext(getProject()), null, "test", ActionUiKind.NONE, null);
    }

    private Presentation shown() throws Exception {
        AnActionEvent event = event();
        ApplicationManager.getApplication().executeOnPooledThread(() -> ApplicationManager.getApplication().runReadAction(
                () -> repeat.update(event))).get(30, TimeUnit.SECONDS);
        return event.getPresentation();
    }

    private void repeat() {
        repeat.actionPerformed(event());
    }

    private void openIn(String module) throws Exception {
        openFor(editor(file(module + "/src/main/java/A.java")));
    }

    /** Startet aus dem Popup und prüft, dass das Wiederholen mit anderer offener Datei dieselben Argumente ergibt. */
    private void repeatsExactly(KeyStroke key) throws Exception {
        press(key, '\n');
        BuildDoctorService.Run first = nextRun();
        List<String> arguments = arguments();
        String executor = executors.get(executors.size() - 1);
        myFixture.openFileInEditor(file("app/src/main/java/Other.java"));
        for (int i = 0; i < 2; i++) {
            Files.delete(maven.resolve("args"));
            repeat();
            BuildDoctorService.Run again = nextRun();
            assertEquals(withoutPort(arguments), withoutPort(arguments()));
            assertEquals(executor, executors.get(executors.size() - 1));
            assertEquals(List.of(first.name(), first.command()), List.of(again.name(), again.command()));
            assertEquals(root.toString(), directory());
        }
    }

    /** Listener und Debugger der IDE bekommen bei jedem Lauf einen neuen Port. */
    private static List<String> withoutPort(List<String> arguments) {
        List<String> out = new ArrayList<>();
        for (String a : arguments) {
            out.add(a.replaceAll("port=\\d+", "port=n"));
        }
        return out;
    }

    public void testDieselbenArgumenteMitRunUndDebug() throws Exception {
        projectJdk();
        write(root.resolve("core/src/main/java/demo/Box.java"), "package demo; class Box {}");
        MavenRunner.getInstance(getProject()).getSettings().setMavenProperties(Map.of("color", "always"));
        for (KeyStroke key : List.of(GoalPanel.RUN, GoalPanel.DEBUG)) {
            openFor(editor(write(root.resolve("core/src/main/java/demo/Box.java"), "package demo; class Box {}")));
            type("clean verify -Dtest=$class$ \"-Dtext=a b\" -Pextra,!ci");
            tab();
            press(GoalPanel.SWITCHES.get(LaunchSwitch.SKIP_TESTS), (char) 20);
            press(GoalPanel.SWITCHES.get(LaunchSwitch.OFFLINE), (char) 15);
            PlatformTestUtil.waitWithEventsDispatching("Klasse", () -> shownCommand() != null, 30);
            repeatsExactly(key);
            List<String> arguments = arguments();
            assertTrue(arguments.toString(), arguments.containsAll(List.of("-Dtest=Box", "-Dtext=a b", "-pl", ":core", "-am", "-DskipTests",
                    "-o", "-Dcolor=always")));
            Presentation shown = shown();
            assertEquals("Repeat: core with required modules: clean verify -Dtest=$class$ \"-D…", shown.getText());
            assertTrue(shown.getDescription(), shown.getDescription().contains(key == GoalPanel.RUN ? "“Run”" : "“Debug”"));
            assertTrue(shown.getDescription(), shown.getDescription().contains("-Dtest=Box"));
        }
    }

    /** Was danach in der IDE umgestellt wird, gilt für neue Starts, nicht für die Wiederholung. */
    public void testDieEinstellungenVonDamalsGelten() throws Exception {
        general().setThreads("3");
        openIn("core");
        type("verify");
        enter();
        nextRun();
        List<String> arguments = arguments();
        general().setThreads("5");
        general().setWorkOffline(true);
        MavenRunner.getInstance(getProject()).getSettings().setSkipTests(true);
        repeat();
        nextRun();
        assertEquals(withoutPort(arguments), withoutPort(arguments()));
    }

    public void testErgebnisDerWiederholungStehtAmEintrag() throws Exception {
        openIn("core");
        type("verify");
        enter();
        nextRun();
        exitCode(0);
        repeat();
        nextRun();
        openIn("core");
        type("verify");
        assertTrue(chosen(), chosen().contains("last run green, "));
    }

    public void testOhneLetztenLaufIstSieAus() throws Exception {
        assertTrue(shown().isVisible());
        assertFalse(shown().isEnabled());
        assertEquals("Repeat Last Goal", shown().getText());
        repeat();
        settled();
        assertEquals(List.of(), lines);
    }

    public void testFavoritAusDemMenueUndRunKonfiguration() throws Exception {
        RunnerAndConfigurationSettings settings = configuration("clean", "verify");
        settings.setName("Nightly");
        RunManager.getInstance(getProject()).addConfiguration(settings);
        ProjectGoals.of(getProject()).toggleFavourite(SavedGoal.phase("package"));
        ProjectGoals.of(getProject()).toggleFavourite(SavedGoal.configuration(settings.getUniqueID(), "Nightly"));
        FavouriteGoals menu = (FavouriteGoals) ActionManager.getInstance().getAction("MavenDetective.FavouriteGoals");
        AnActionEvent event = AnActionEvent.createEvent(menu, editor(file("core/src/main/java/A.java")), null, "test", ActionUiKind.NONE, null);
        for (AnAction favourite : menu.getChildren(event)) {
            favourite.actionPerformed(event);
            nextRun();
            List<String> arguments = arguments();
            repeat();
            nextRun();
            assertEquals(withoutPort(arguments), withoutPort(arguments()));
        }
        assertEquals("Repeat: Nightly", shown().getText());

        // Sie startet, wie sie jetzt gespeichert ist, auch unter neuem Namen
        parameters(settings).setGoals(List.of("install"));
        settings.setName("Nacht");
        RunManager.getInstance(getProject()).addConfiguration(settings);
        assertEquals("Repeat: Nacht", shown().getText());
        repeat();
        assertEquals("Nacht", nextRun().name());
        assertTrue(arguments().contains("install"));

        int started = lines.size();
        RunManager.getInstance(getProject()).removeConfiguration(settings);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        assertTrue(shown().isEnabled());
        repeat();
        says("Nacht was not started. This run configuration no longer exists.");
        assertEquals(started, lines.size());
    }

    private void says(String message) throws Exception {
        PlatformTestUtil.waitWithEventsDispatching("Meldung", () -> !messages.isEmpty(), 30);
        settled();
        assertEquals(List.of(message), messages);
        messages.clear();
    }

    public void testFehlendesModulStartetNichts() throws Exception {
        openIn("group/g1");
        type("verify");
        enter();
        nextRun();
        write(pom("group"), Files.readString(pom("group")).replace("<module>g1</module>", ""));
        sync(6);
        repeat();
        says("g1: verify was not started. The module g1 no longer exists.");
        assertEquals(1, lines.size());
    }

    /** Der Neustart: Was gespeichert ist, geht durch XML und in ein Projekt, das davon noch nichts weiß. */
    private String restart() throws Exception {
        ProjectGoals goals = getProject().getService(ProjectGoals.class);
        String xml = JDOMUtil.write(XmlSerializer.serialize(goals.getState()));
        goals.loadState(new ProjectGoals.Stored());
        assertNull(ProjectGoals.last(getProject()));
        goals.loadState(XmlSerializer.deserialize(JDOMUtil.load(xml), ProjectGoals.Stored.class));
        return xml;
    }

    public void testNachEinemNeustartGehtEsWeiter() throws Exception {
        MavenRunner.getInstance(getProject()).getSettings().setMavenProperties(Map.of("color", "always"));
        general().setThreads("3");
        general().setPrintErrorStackTraces(true);
        openIn("core");
        type("clean verify \"-Dtext=a & <b>\" -Pextra,!ci");
        tab();
        enter();
        nextRun();
        List<String> arguments = arguments();
        LastLaunch before = ProjectGoals.last(getProject());
        String xml = restart();
        assertEquals(before, ProjectGoals.last(getProject()));
        assertFalse("Pfade sind relativ zum Projekt", xml.contains(root.toString()));
        repeat();
        nextRun();
        assertEquals(withoutPort(arguments), withoutPort(arguments()));
    }

    public void testBefehlMitGeheimnisNurBisZumSchliessen() throws Exception {
        openIn("core");
        type("verify");
        enter();
        nextRun();
        openIn("core");
        type("deploy -Dpassword=hunter2");
        enter();
        nextRun();
        assertFalse(shown().getText(), shown().getText().contains("hunter2"));
        assertFalse(shown().getDescription(), shown().getDescription().contains("hunter2"));
        repeat();
        nextRun();
        assertTrue(arguments().contains("-Dpassword=hunter2"));
        assertFalse(restart().contains("hunter2"));
        assertFalse("nicht der vorletzte", shown().isEnabled());
    }

    /** Auch eines aus den Einstellungen der IDE schreibt dieses Plugin nicht auf. */
    public void testGeheimnisAusDenEinstellungenDerIde() throws Exception {
        MavenRunner.getInstance(getProject()).getSettings().setMavenProperties(Map.of("repo.password", "hunter2"));
        openIn("core");
        type("verify");
        enter();
        nextRun();
        assertTrue(shown().isEnabled());
        assertFalse(restart().contains("hunter2"));
    }
}
