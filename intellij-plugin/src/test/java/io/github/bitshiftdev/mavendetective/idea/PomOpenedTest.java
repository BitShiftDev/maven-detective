package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.ui.GotItTooltip;
import com.intellij.util.TimeoutUtil;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Hinweis beim ersten Öffnen einer {@code pom.xml}: die Frage nach dem Modul hält den EDT nicht auf. */
public class PomOpenedTest extends PomFixtureTestCase {

    private static final String SEEN = GotItTooltip.PROPERTY_PREFIX + "." + FirstSteps.POM;
    private static final String TEXT = "<project><dependencies>\n<dependency><artifactId>a</artifactId></dependency></dependencies></project>";

    /** Je Frage nach dem Modul, ob sie im EDT kam. */
    private final List<Boolean> asked = new CopyOnWriteArrayList<>();
    private final List<Integer> shown = new ArrayList<>();
    private volatile boolean answered;
    private @Nullable String seenBefore;
    private VirtualFile pom;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        seenBefore = PropertiesComponent.getInstance().getValue(SEEN);
        // der Hinweis des Plugins selbst bleibt beim Öffnen aus
        PropertiesComponent.getInstance().setValue(SEEN, "1");
        pom = writePom(TEXT);
        myFixture.openFileInEditor(pom);
        PropertiesComponent.getInstance().unsetValue(SEEN);
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            answered = true;
            PropertiesComponent.getInstance().setValue(SEEN, seenBefore);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    private void opened() {
        new FirstSteps.PomOpened(getProject(), this::isModule, this::show)
                .fileOpened(FileEditorManager.getInstance(getProject()), pom);
    }

    private boolean isModule(Path file) {
        boolean edt = ApplicationManager.getApplication().isDispatchThread();
        asked.add(edt);
        while (!edt && !answered) {
            ProgressManager.checkCanceled();   // eine Schreibaktion bricht die Frage ab, danach kommt sie noch einmal
            TimeoutUtil.sleep(5);
        }
        return true;
    }

    private void show(TextEditor editor, int offset) {
        assertTrue("Anzeigen nur im EDT", ApplicationManager.getApplication().isDispatchThread());
        shown.add(offset);
    }

    private void waitForQuestion() {
        PlatformTestUtil.waitWithEventsDispatching("niemand fragt nach dem Modul", () -> !asked.isEmpty(), 20);
    }

    public void testModulWirdImHintergrundGesuchtUndDerHinweisStehtAnDerErstenDependency() {
        answered = true;

        opened();

        PlatformTestUtil.waitWithEventsDispatching("kein Hinweis", () -> !shown.isEmpty(), 20);
        assertEquals(List.of(TEXT.indexOf("<dependency>")), shown);
        assertFalse("Frage nach dem Modul im EDT", asked.contains(true));
    }

    public void testVorherGeschlosseneDateiZeigtNichts() {
        opened();
        waitForQuestion();

        FileEditorManager.getInstance(getProject()).closeFile(pom);
        answered = true;

        assertNothingShown();
    }

    public void testInzwischenGesehenerHinweisErscheintNichtNochEinmal() {
        opened();
        waitForQuestion();

        PropertiesComponent.getInstance().setValue(SEEN, "1");
        answered = true;

        assertNothingShown();
    }

    public void testSchonGesehenFragtNiemandNachDemModul() {
        PropertiesComponent.getInstance().setValue(SEEN, "1");

        opened();

        assertNothingShown();
        assertTrue(asked.isEmpty());
    }

    /** Auch nicht, nachdem der Hintergrund fertig ist und der EDT alles Wartende erledigt hat. */
    private void assertNothingShown() {
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        PlatformTestUtil.waitForAlarm(200);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        assertTrue(shown.toString(), shown.isEmpty());
    }
}
