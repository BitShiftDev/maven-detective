package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.notification.Notification;
import com.intellij.notification.Notifications;
import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionUiKind;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.wm.ToolWindowId;
import com.intellij.testFramework.PlatformTestUtil;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** Favoriten im Menü „Maven“. */
public class FavouriteGoalsTest extends GoalPluginTestCase {

    private final List<String> messages = new ArrayList<>();

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        getProject().getMessageBus().connect(getTestRootDisposable()).subscribe(Notifications.TOPIC, new Notifications() {
            @Override
            public void notify(@NotNull Notification notification) {
                messages.add(notification.getContent());
            }
        });
    }

    private void favourite(SavedGoal goal) {
        ProjectGoals.of(getProject()).toggleFavourite(goal);
    }

    private AnAction[] menu(DataContext context) {
        ActionGroup group = (ActionGroup) ActionManager.getInstance().getAction("MavenDetective.FavouriteGoals");
        assertEquals(ActionUpdateThread.BGT, group.getActionUpdateThread());
        return group.getChildren(event(group, context));
    }

    private static AnActionEvent event(AnAction action, DataContext context) {
        return AnActionEvent.createEvent(action, context, null, "test", ActionUiKind.NONE, null);
    }

    private static List<String> texts(AnAction[] actions) {
        List<String> out = new ArrayList<>();
        for (AnAction a : actions) {
            out.add(a.getTemplatePresentation().getText());
        }
        return out;
    }

    private void click(int index, DataContext context) {
        AnAction action = menu(context)[index];
        action.actionPerformed(event(action, context));
    }

    public void testHoechstensZehnInIhrerReihenfolgeUndKeineGeloeschten() throws Exception {
        sync(7);
        favourite(SavedGoal.configuration("gibt es nicht", "weg"));
        favourite(SavedGoal.phase("verify_all"));
        for (int i = 1; i <= 11; i++) {
            favourite(SavedGoal.phase("p" + i));
        }
        assertEquals(List.of("verify_all", "p1", "p2", "p3", "p4", "p5", "p6", "p7", "p8", "p9"),
                texts(menu(editor(file("core/src/main/java/A.java")))));
    }

    public void testKlickStartetFuerDieAuswahl() throws Exception {
        install("stamp-maven-plugin", "1.0", "stamp", "set");
        use("app", "stamp-maven-plugin", "1.0");
        sync(7);
        favourite(SavedGoal.phase("verify"));
        favourite(SavedGoal.pluginGoal(new PluginId("org.demo", "stamp-maven-plugin", "0.9"), "set", "stamp:set"));
        click(0, selected(ToolWindowId.PROJECT_VIEW, pomFile("core"), pomFile("app")));
        started("Run", "verify", "-pl", ":core,:app", "-o");
        click(1, editor(file("app/src/main/java/A.java")));
        started("Run", STAMP + ":1.0:set", "-pl", ":app", "-o");
        assertEquals("zählt nicht als Start aus dem Popup", List.of(), ProjectGoals.of(getProject()).lists().recent());
    }

    public void testGetippterBefehlStartetWieAusDemPopup() throws Exception {
        install("stamp-maven-plugin", "1.0", "stamp", "set");
        use("app", "stamp-maven-plugin", "1.0");
        sync(7);
        favourite(SavedGoal.command("clean stamp:set@mark -Dtest=$class$ -am"));
        click(0, editor(write(root.resolve("app/src/main/java/demo/Box.java"), "package demo; class Box {}")));
        started("Run", "clean", STAMP + ":1.0:set@mark", "-Dtest=Box", "-am", "-pl", ":app", "-o");
    }

    public void testLangerBefehlIstImMenueGekuerzt() throws Exception {
        sync(7);
        String command = "clean install -DskipTests -Dstyle.color=always -Denforcer.skip=true -Dspotbugs.skip=true";
        favourite(SavedGoal.command(command));
        AnAction entry = menu(editor(file("core/src/main/java/A.java")))[0];
        String text = entry.getTemplatePresentation().getText();
        assertTrue(text, text.startsWith("clean install -DskipTests -D") && text.endsWith("…") && text.length() == 60);
        assertTrue(entry.getTemplatePresentation().getDescription().contains(command));
    }

    public void testRunKonfigurationStartetWieGespeichert() throws Exception {
        sync(7);
        RunnerAndConfigurationSettings settings = configuration("clean", "verify");
        settings.setName("Nachtlauf");
        RunManager.getInstance(getProject()).addConfiguration(settings);
        favourite(SavedGoal.configuration(settings.getUniqueID(), "Nachtlauf"));
        click(0, editor(file("core/src/main/java/A.java")));
        assertEquals("Nachtlauf", nextRun().name());
        assertFalse(arguments().contains("-pl"));
    }

    public void testWasNichtGehtSagtWarum() throws Exception {
        sync(7);
        favourite(SavedGoal.phase("verify"));
        favourite(SavedGoal.pluginGoal(new PluginId("org.demo", "stamp-maven-plugin", "1.0"), "set", "stamp:set"));
        expect("stamp:set was not started. The selection does not use the plugin stamp-maven-plugin.", 1,
                editor(file("core/src/main/java/A.java")));
        expect("verify was not started. The selection does not belong to a module, and the project has several builds. "
                + "Select a module or start it from “Run Goal…”.", 0, editor(outsideOfEveryModule()));
        assertEquals(List.of(), lines);
    }

    public void testVorDemImportSagtErDas() throws Exception {
        favourite(SavedGoal.pluginGoal(new PluginId("org.demo", "stamp-maven-plugin", "1.0"), "set", "stamp:set"));
        expect("stamp:set was not started. The Maven project is not loaded yet. Try again when the import has finished.", 0,
                editor(file("core/src/main/java/A.java")));
    }

    private void expect(String message, int index, DataContext context) {
        messages.clear();
        click(index, context);
        PlatformTestUtil.waitWithEventsDispatching("Meldung", () -> !messages.isEmpty(), 30);
        assertEquals(List.of(message), messages);
    }
}
