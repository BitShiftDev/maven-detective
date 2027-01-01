package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.application.WriteIntentReadAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.ui.EditorNotificationPanel;
import com.intellij.ui.EditorTextField;
import com.intellij.ui.HyperlinkLabel;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator;

import javax.swing.SwingUtilities;
import javax.swing.border.Border;
import java.awt.event.ComponentEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * A6 in der IDE: Simulation über das Projekt der IDE (ohne Maven-Import: Bäume aus den POMs), Übernehmen über
 * {@link FixRunner#editPoms} samt Import, danach ist das Ziel erreicht; der Editor-Tab des Ergebnisses.
 */
public class UpgradeFlowTest extends PomFixtureTestCase {

    private static final String POM = """
            <project>
              <modelVersion>4.0.0</modelVersion>
              <groupId>org.example</groupId>
              <artifactId>app</artifactId>
              <version>1</version>
              <properties>
                <lib.version>1.0</lib.version>
              </properties>
              <dependencies>
                <dependency>
                  <groupId>org.lib</groupId>
                  <artifactId>lib</artifactId>
                  <version>${lib.version}</version>
                </dependency>
              </dependencies>
            </project>
            """;

    private VirtualFile pom;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        repoPom("org.lib", "lib", "1.0", "org.lib:json:1.0");
        repoPom("org.lib", "lib", "2.0", "org.lib:json:2.0", "org.lib:extra:1.0");
        repoPom("org.lib", "json", "1.0");
        repoPom("org.lib", "json", "2.0");
        repoPom("org.lib", "extra", "1.0");
        pom = writePom(POM);
    }

    private UpgradeSimulator.Result simulate(String version) {
        UpgradeSimulator.Result result = UpgradeSimulatorPanel.compute(getProject(),
                UpgradeSimulator.Request.artifact("org.lib", "lib", version), Cancellation.NONE);
        assertNotNull(result);
        return result;
    }

    private static List<String> deltas(UpgradeSimulator.Result result) {
        List<String> out = new ArrayList<>();
        for (UpgradeSimulator.ModuleResult m : result.getModules()) {
            for (UpgradeSimulator.Delta d : m.getDeltas()) {
                out.add(d.getKind() + " " + d.ga() + " " + d.getBeforeVersion() + "→" + d.getAfterVersion());
            }
        }
        return out;
    }

    public void testSimulationZeigtWasSichImBaumAendertOhneDiePomZuAendern() throws Exception {
        UpgradeSimulator.Result result = simulate("2.0");

        assertTrue(result.isComplete());
        assertTrue(result.getProblems().toString(), result.getProblems().isEmpty());
        List<String> deltas = deltas(result);
        assertTrue(deltas.toString(), deltas.contains("UPGRADED org.lib:lib 1.0→2.0"));
        assertTrue(deltas.toString(), deltas.contains("UPGRADED org.lib:json 1.0→2.0"));
        assertTrue(deltas.toString(), deltas.contains("ADDED org.lib:extra null→1.0"));
        assertFalse(result.getSteps().isEmpty());
        assertEquals("Simulation schreibt nichts", POM, Files.readString(pom.toNioPath(), StandardCharsets.UTF_8));
        assertTrue(reimported.isEmpty());
    }

    public void testUebernehmenSetztDiePropertyUndDanachIstNichtsMehrZuTun() throws Exception {
        UpgradeSimulator.Result result = simulate("2.0");

        int changed = FixRunner.editPoms(getProject(), result.fixes(), "Upgrade");

        assertEquals(1, changed);
        String text = Files.readString(pom.toNioPath(), StandardCharsets.UTF_8);
        assertTrue(text, text.contains("<lib.version>2.0</lib.version>"));
        assertTrue("Version bleibt über die Property", text.contains("<version>${lib.version}</version>"));
        assertEquals(List.of(pom), reimported);

        UpgradeSimulator.Result again = simulate("2.0");
        assertTrue("Ziel erreicht: " + deltas(again), deltas(again).isEmpty());
        assertTrue(again.getSteps().isEmpty());
    }

    public void testFehlendePomDerNeuenVersionMachtDieSimulationUnvollstaendig() {
        UpgradeSimulator.Result result = simulate("3.0");
        assertFalse(result.isComplete());
        assertTrue(result.getMissing().toString(), result.getMissing().get(0).contains("org.lib:lib:3.0"));
    }

    public void testErgebnisTabOhneErgebnisBietetNurErneutSimulierenAn() {
        UpgradeSimulatorPanel panel = panel();
        UpgradeResultEditor.ResultFile file = new UpgradeResultEditor.ResultFile("Upgrade", panel);
        UpgradeResultEditor.Provider provider = new UpgradeResultEditor.Provider();

        assertTrue(provider.accept(getProject(), file));
        assertFalse("eine echte Datei bleibt beim Texteditor", provider.accept(getProject(), pom));
        assertFalse(file.isWritable());

        FileEditor editor = provider.createEditor(getProject(), file);
        Disposer.register(getTestRootDisposable(), editor);
        assertNotNull(editor.getComponent());
        assertTrue(editor.isValid());
    }

    public void testMehrereHeutigeVersionenSimulierenGleichMitDerHoechstenLokalen() throws Exception {
        repoPom("org.up", "bom", "1.0");
        repoPom("org.up", "bom", "2.0");
        writePom("""
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>org.example</groupId>
                  <artifactId>parent</artifactId>
                  <version>1</version>
                  <packaging>pom</packaging>
                  <modules><module>a</module><module>b</module></modules>
                </project>
                """);
        bomModule("a", "2.0");
        bomModule("b", "1.0");
        UpgradeSimulatorPanel panel = new UpgradeSimulatorPanel(getProject());   // die Versionen von heute laden noch
        Disposer.register(getTestRootDisposable(), panel);

        panel.show("org.up", "bom");

        PlatformTestUtil.waitWithEventsDispatching("simuliert nicht", () -> panel.result() != null && !panel.isBusy(), 20);
        assertEquals("2.0", panel.result().getRequest().getVersion());
        assertEquals(1, panel.result().getSteps().size());
        assertEquals(root.resolve("b").resolve("pom.xml").toString(), panel.result().getSteps().get(0).getFile());
    }

    private void bomModule(String name, String bom) throws Exception {
        write(root.resolve(name).resolve("pom.xml"), """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <parent><groupId>org.example</groupId><artifactId>parent</artifactId><version>1</version></parent>
                  <artifactId>%s</artifactId>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>org.up</groupId><artifactId>bom</artifactId><version>%s</version><type>pom</type><scope>import</scope>
                  </dependency></dependencies></dependencyManagement>
                </project>
                """.formatted(name, bom));
    }

    public void testFeldArtifactIstBreitNichtHoeherAlsNoetig() {
        UpgradeSimulatorPanel panel = panel();
        panel.setSize(JBUI.scale(1400), JBUI.scale(400));
        UIUtil.layoutRecursively(panel);

        EditorTextField artifact = UIUtil.findComponentOfType(panel, EditorTextField.class);

        assertTrue("ausgelegt", artifact.getHeight() > 0);
        assertEquals(artifact.getPreferredSize().height, artifact.getHeight());
    }

    public void testFeldArtifactBehaeltSeinenRahmenWennDieBreiteWechselt() {
        UpgradeSimulatorPanel panel = panel();
        panel.addNotify();   // wie im Tool-Window: erst angezeigt hat das Feld einen Editor
        try {
            Class<?> before = artifactBorder(panel).getClass();

            resize(panel, 1400);
            assertEquals("erste Größe", before, artifactBorder(panel).getClass());
            resize(panel, 300);
            assertTrue("schmal angeordnet", panel.isNarrow());
            assertEquals("schmal", before, artifactBorder(panel).getClass());
            resize(panel, 1400);
            assertFalse("breit angeordnet", panel.isNarrow());
            assertEquals("wieder breit", before, artifactBorder(panel).getClass());

            SwingUtilities.updateComponentTreeUI(panel);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            assertEquals("nach dem Wechsel des Themes", before, artifactBorder(panel).getClass());
        } finally {
            panel.removeNotify();
        }
    }

    private static Border artifactBorder(UpgradeSimulatorPanel panel) {
        EditorEx editor = (EditorEx) UIUtil.findComponentOfType(panel, EditorTextField.class).getEditor();
        assertNotNull("das Feld hat seinen Editor", editor);
        return editor.getScrollPane().getBorder();
    }

    private static void resize(UpgradeSimulatorPanel panel, int width) {
        panel.setSize(JBUI.scale(width), JBUI.scale(400));
        // wie die Event-Queue der IDE; die der Tests reicht die neue Breite ohne Sperre weiter
        WriteIntentReadAction.run((Runnable) () -> panel.dispatchEvent(new ComponentEvent(panel, ComponentEvent.COMPONENT_RESIZED)));
        UIUtil.layoutRecursively(panel);
    }

    public void testErgebnisTabVerlinktDieStelleImProfilStattDenPfadZuZeigen() throws Exception {
        pom = writePom(POM.replace("</project>", """
                  <profiles><profile><id>extra</id><activation><activeByDefault>true</activeByDefault></activation>
                  <properties>
                    <lib.version>1.0</lib.version>
                  </properties></profile></profiles>
                </project>"""));
        UpgradeSimulatorPanel panel = panel();
        panel.show("org.lib", "lib");
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        UIUtil.findComponentOfType(panel, ComboBox.class).setSelectedItem("2.0");
        panel.refresh();
        PlatformTestUtil.waitWithEventsDispatching("Simulation läuft noch", () -> panel.result() != null && !panel.isBusy(), 20);

        EditorNotificationPanel warning = warning(panel);

        assertTrue(warning.getText(), warning.getText().contains("extra"));
        assertFalse(warning.getText(), warning.getText().contains(root.toString()));
        HyperlinkLabel link = UIUtil.findComponentOfType(warning, HyperlinkLabel.class);
        assertNotNull("kein Link zur Stelle", link);
        link.doClick();
        Editor editor = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
        assertNotNull(editor);
        int line = editor.getCaretModel().getLogicalPosition().line;
        assertEquals("<lib.version>1.0</lib.version>", Files.readAllLines(pom.toNioPath()).get(line).strip());
    }

    private UpgradeSimulatorPanel panel() {
        UpgradeSimulatorPanel panel = new UpgradeSimulatorPanel(getProject());
        Disposer.register(getTestRootDisposable(), panel);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        return panel;
    }

    /** Warnbalken im Ergebnis-Tab von {@code panel}. */
    private EditorNotificationPanel warning(UpgradeSimulatorPanel panel) {
        FileEditor editor = new UpgradeResultEditor.Provider().createEditor(getProject(), new UpgradeResultEditor.ResultFile("Upgrade", panel));
        Disposer.register(getTestRootDisposable(), editor);
        return UIUtil.findComponentsOfType(editor.getComponent(), EditorNotificationPanel.class).get(0);
    }
}
