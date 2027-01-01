package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.ui.EditorTextField;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator;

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

    public void testFeldArtifactIstBreitNichtHoeherAlsNoetig() {
        UpgradeSimulatorPanel panel = panel();
        panel.setSize(JBUI.scale(1400), JBUI.scale(400));
        UIUtil.layoutRecursively(panel);

        EditorTextField artifact = UIUtil.findComponentOfType(panel, EditorTextField.class);

        assertTrue("ausgelegt", artifact.getHeight() > 0);
        assertEquals(artifact.getPreferredSize().height, artifact.getHeight());
    }

    private UpgradeSimulatorPanel panel() {
        UpgradeSimulatorPanel panel = new UpgradeSimulatorPanel(getProject());
        Disposer.register(getTestRootDisposable(), panel);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        return panel;
    }
}
