package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionUiKind;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys;
import com.intellij.openapi.actionSystem.ex.ActionUtil;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;

import javax.swing.KeyStroke;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.nio.file.Files;
import java.util.List;

/** Ein getippter Befehl, von der Taste bis zum Prozess. */
public class GoalCommandTest extends GoalPluginTestCase {

    private static final String SET = STAMP + ":1.0:set";

    private void openIn(String module) throws Exception {
        openFor(editor(file(module + "/src/main/java/A.java")));
    }

    private void up() {
        press(KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), KeyEvent.CHAR_UNDEFINED);
    }

    public void testTippenUndEnterFuerJedesZielMitRunUndDebug() throws Exception {
        sync(7);
        projectJdk();
        String[][] expected = {{"clean", "install", "-DskipTests", "-pl", ":core", "-o"},
                {"clean", "install", "-DskipTests", "-pl", ":core", "-am", "-o"},
                {"clean", "install", "-DskipTests", "-pl", ":core", "-amd", "-o"},
                {"clean", "install", "-DskipTests", "-o"}};
        for (KeyStroke key : List.of(GoalPanel.RUN, GoalPanel.DEBUG)) {
            for (int i = 0; i < expected.length; i++) {
                openIn("core");
                type("clean install -DskipTests");
                for (int n = 0; n < i; n++) {
                    tab();
                }
                String label = target().substring("Target: ".length());
                assertEquals("clean install -DskipTests", panel.list.getSelectedValue().entry().name());
                press(key, '\n');
                started(key == GoalPanel.RUN ? "Run" : "Debug", expected[i]);
                assertEquals(label + ": clean install -DskipTests", service.getHistory().get(0).name());
                assertTrue(popup.isDisposed());
            }
        }
    }

    public void testAngefangenesWortStartetErstNachPfeilHoch() throws Exception {
        sync(7);
        openIn("core");
        type("foo:bar");
        assertEquals("Run “foo:bar” as typed, Command", chosen());
        panel.search.setText("veri");
        assertEquals("verify, Phase", chosen());
        up();
        assertEquals("Run “veri” as typed, Command", chosen());
        enter();
        started("Run", "veri", "-pl", ":core", "-o");
    }

    public void testEigeneModulauswahlUndPomGewinnen() throws Exception {
        sync(7);
        openIn("core");
        type("verify -pl :app -Pci");
        enter();
        started("Run", "verify", "-pl", ":app", "-o");
        assertTrue(arguments().toString(), arguments().contains("ci"));
        assertEquals("root: verify -pl :app -Pci", service.getHistory().get(0).name());
    }

    public void testPraefixWirdMitVollenKoordinatenGestartet() throws Exception {
        install("stamp-maven-plugin", "1.0", "stamp", "set");
        use("app", "stamp-maven-plugin", "1.0");
        sync(7);
        openIn("app");
        type("clean stamp:set@release foo:bar -Dx=1");
        tab();
        enter();
        started("Run", "clean", SET + "@release", "foo:bar", "-Dx=1", "-pl", ":app", "-am", "-o");
        assertEquals("app with required modules: clean stamp:set@release foo:bar -Dx=1", service.getHistory().get(0).name());

        openIn("core");
        type("clean stamp:set");
        enter();
        started("Run", "clean", "stamp:set", "-pl", ":core", "-o");
    }

    /** Aus dem Terminal kopiert, über die Zwischenablage wie in der IDE. */
    /** So fügt die Taste ein: Die Aktion der IDE macht aus Zeilenumbrüchen schon Leerzeichen. */
    private void paste(String clipboard) {
        CopyPasteManager.getInstance().setContents(new StringSelection(clipboard));
        AnAction action = ActionManager.getInstance().getAction(IdeActions.ACTION_EDITOR_PASTE);
        DataContext context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, getProject())
                .add(PlatformCoreDataKeys.CONTEXT_COMPONENT, panel.search).build();
        AnActionEvent event = AnActionEvent.createEvent(action, context, null, "test", ActionUiKind.NONE, null);
        ActionUtil.updateAction(action, event);
        assertTrue(event.getPresentation().isEnabled());
        ActionUtil.performAction(action, event);
    }

    public void testEingefuegterBefehlUeberMehrereZeilen() throws Exception {
        sync(7);
        openIn("core");
        for (String clipboard : List.of("mvn clean\\\n  validate", "mvn clean \\\r\n  validate\n", "mvn clean\nvalidate")) {
            panel.search.setText("");
            paste(clipboard);
            assertEquals(clipboard, "mvn clean validate", panel.search.getText());
            assertEquals("Run “clean validate” as typed, Command", chosen());
        }
        panel.search.setText("verify ");
        paste("-f C:\\shop\\");
        assertEquals("einzeilig bleibt, was eingefügt ist", "verify -f C:\\shop\\", panel.search.getText());
        paste(" a\\ b");
        assertEquals("verify -f C:\\shop\\ a\\ b", panel.search.getText());
    }

    public void testKopierterBefehlUeberMehrereZeilen() throws Exception {
        sync(7);
        openIn("core");
        paste("mvn clean \\\n    install \\\n    '-Dname=a b'\n");
        assertEquals("mvn clean install '-Dname=a b'", panel.search.getText());
        assertEquals("Run “clean install '-Dname=a b'” as typed, Command", chosen());
        enter();
        started("Run", "clean", "install", "-Dname=a b", "-pl", ":core", "-o");
    }

    public void testWasNichtGehtSagtWarumUndStartetNicht() throws Exception {
        sync(7);
        openIn("core");
        String[][] expected = {{"clean \"install", "A quotation mark is not closed."},
                {"-DskipTests", "The command contains only options. Add a phase or a goal; the POM does not name a default goal."},
                {"verify -pl", "“-pl” needs a value."},
                {"verify -Dtest=$classWithMethod$", "“$classWithMethod$” needs a class, and A does not contain one."},
                {"verify -Dx=$mine$", "Values are missing for: $mine$"}};
        for (String[] e : expected) {
            panel.search.setText(e[0]);
            PlatformTestUtil.waitWithEventsDispatching(e[0], () -> e[1].equals(reason()), 30);
            enter();
            settled();
            assertEquals(e[1], reason());
            assertFalse(popup.isDisposed());
        }
        assertEquals(List.of(), lines);
        panel.search.setText("-v");
        assertNull(reason());
        enter();
        started("Run", "-v", "-pl", ":core", "-o");
    }

    public void testStandardGoalDerPomGenuegt() throws Exception {
        write(pom("core"), Files.readString(pom("core")).replace("</project>", "<build><defaultGoal>verify</defaultGoal></build></project>"));
        sync(7);
        openIn("core");
        type("-DskipTests");
        enter();
        started("Run", "-DskipTests", "-pl", ":core", "-o");
    }

    public void testKlasseUndMethodeBeimOeffnen() throws Exception {
        sync(7);
        VirtualFile test = write(root.resolve("core/src/test/java/ATest.java"), "class ATest { void works() { } }");
        var context = editor(test);
        myFixture.getEditor().getCaretModel().moveToOffset(25);
        // Auch ohne zu warten: Der Start folgt, sobald Module und Klasse gelesen sind
        open(new RunGoalAction(), context);
        panel.search.setText("test -Dtest=$classWithMethod$");
        enter();
        started("Run", "test", "-Dtest=ATest#works", "-pl", ":core", "-o");
        assertEquals("core: test -Dtest=$classWithMethod$", service.getHistory().get(0).name());
    }

    /** Was schon gewählt ist, zählt auch, wenn der Fokus beim Öffnen in der Projektansicht lag. */
    public void testKlasseDerOffenenDateiAusDerProjektansicht() throws Exception {
        sync(7);
        myFixture.openFileInEditor(write(root.resolve("core/src/test/java/ATest.java"), "class ATest { }"));
        openFor(selected("Project", pomFile("core")));
        panel.search.setText("test -Dtest=$class$");
        enter();
        started("Run", "test", "-Dtest=ATest", "-pl", ":core", "-o");
    }

    public void testFruehesEnterAufEinemVollstaendigenBefehl() throws Exception {
        sync(7);
        open(new RunGoalAction(), editor(file("core/src/main/java/A.java")));
        type("clean install");
        enter();
        started("Run", "clean", "install", "-pl", ":core", "-o");
    }

    private void right() {
        press(GoalPanel.ACCEPT, KeyEvent.CHAR_UNDEFINED);
    }

    // --- Vervollständigen ---

    public void testUebernehmenUndWeitertippen() throws Exception {
        install("stamp-maven-plugin", "1.0", "stamp", "set");
        use("app", "stamp-maven-plugin", "1.0");
        write(pom(""), Files.readString(pom("")).replace("<profiles>", "<profiles><profile><id>nightly</id></profile>"));
        sync(7);
        openIn("app");
        type("cle");
        right();
        assertEquals("clean", panel.search.getText());
        type(" sta");
        assertEquals("clean stamp:set, Command", chosen());
        right();
        type(" -P");
        assertEquals("clean stamp:set -Pextra, Turn profile on", chosen());
        type("!n");
        down();
        assertEquals("clean stamp:set -P!nightly, Turn profile off", chosen());
        right();
        type(" --off");
        assertEquals("clean stamp:set -P!nightly --offline, Work offline", chosen());
        enter();
        nextRun();
        List<String> arguments = arguments();
        assertTrue(arguments.toString(), arguments.containsAll(List.of("clean", SET, "--offline", "!nightly")));
    }

    /** Enter startet den Vorschlag so, wie er dasteht, auch ohne Übernehmen. */
    public void testEnterStartetDenVorschlag() throws Exception {
        sync(7);
        openIn("core");
        type("clean ver");
        assertEquals("clean verify, Command", chosen());
        assertEquals("mvn clean verify -pl :core -o", shownCommand());
        enter();
        started("Run", "clean", "verify", "-pl", ":core", "-o");
    }

    public void testOptionMitWertLaesstPlatzFuerIhn() throws Exception {
        sync(7);
        openIn("core");
        type("verify --thr");
        assertEquals("“--threads” needs a value.", reason());
        enter();
        right();
        assertEquals("verify --threads ", panel.search.getText());
        type("4");
        enter();
        started("Run", "verify", "--threads", "4", "-pl", ":core", "-o");

        openIn("core");
        type("verify -D");
        up();
        right();
        assertEquals("der Name folgt ohne Leerzeichen", "verify -D", panel.search.getText());
    }

    /** Mitten im Text bewegt die Taste die Einfügemarke, und eine Run-Konfiguration ist kein Befehl. */
    public void testUebernehmenNurAmEndeUndNichtFuerRunKonfigurationen() throws Exception {
        sync(7);
        RunnerAndConfigurationSettings settings = configuration("verify");
        settings.setName("Nachtlauf");
        RunManager.getInstance(getProject()).addConfiguration(settings);
        openIn("core");
        type("nacht");
        right();
        assertEquals("nacht", panel.search.getText());
        paintSearch();
        panel.search.setText("veri");
        panel.search.setCaretPosition(1);
        right();
        assertEquals("veri", panel.search.getText());
        assertEquals(2, panel.search.getCaretPosition());
        panel.search.setCaretPosition(4);
        right();
        assertEquals("verify", panel.search.getText());
        assertEquals(6, panel.search.getCaretPosition());
    }

    public void testOhneEnterKeinProzess() throws Exception {
        use("app", "stamp-maven-plugin", "1.0");
        sync(7);
        openIn("app");
        type("clean stamp:set -P");
        right();
        type(" -Dx=1 verify -");
        down();
        tab();
        settled();
        assertEquals(List.of(), lines);
        assertFalse(panel.isDownloading());
    }

    /** Vorher kennt Swing keine Stelle rechts von der Einfügemarke. */
    private void paintSearch() {
        panel.search.setSize(panel.search.getPreferredSize());
        Graphics2D graphics = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics();
        panel.search.paint(graphics);
        graphics.dispose();
    }
}
