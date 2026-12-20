package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectivePanel;

/** Konflikt-Matrix im Editor-Tab: eigene Datei, eigene Seite, gemeinsame Rechnung mit dem Tool-Window. */
public class ConflictMatrixEditorTest extends BasePlatformTestCase {

    private ConflictMatrixPanel toolWindowPage() {
        ConflictMatrixPanel page = new ConflictMatrixPanel(getProject());
        Disposer.register(getTestRootDisposable(), page);
        // Die erste Seite rechnet auf einem Pool-Thread; fertig ist sie erst nach der Rückmeldung auf dem EDT
        ConflictMatrixService service = ConflictMatrixService.getInstance(getProject());
        PlatformTestUtil.waitWithEventsDispatching("Konflikt-Matrix rechnet noch", () -> !service.isRunning(), 10);
        return page;
    }

    private ConflictMatrixEditor editor() {
        ConflictMatrixEditor.MatrixFile file = new ConflictMatrixEditor.MatrixFile();
        FileEditor editor = new ConflictMatrixEditor.Provider().createEditor(getProject(), file);
        Disposer.register(getTestRootDisposable(), editor);
        return (ConflictMatrixEditor) editor;
    }

    private AnActionEvent openActionEvent(ConflictMatrixPanel page) {
        ConflictMatrixEditor.OpenAction action = new ConflictMatrixEditor.OpenAction();
        AnActionEvent e = TestActionEvent.createTestEvent(action, SimpleDataContext.builder()
                .add(CommonDataKeys.PROJECT, getProject())
                .add(DetectivePanel.KEY, page)
                .build());
        action.update(e);
        return e;
    }

    public void testProviderNimmtNurDieMatrixDatei() {
        ConflictMatrixEditor.Provider provider = new ConflictMatrixEditor.Provider();
        ConflictMatrixEditor.MatrixFile file = new ConflictMatrixEditor.MatrixFile();
        assertTrue(provider.accept(getProject(), file));
        assertFalse(file.isWritable());
        assertFalse("eine andere Datei bleibt beim Texteditor", provider.accept(getProject(), new LightVirtualFile("pom.xml", "")));
    }

    public void testTabZeigtEigeneSeiteImEditor() {
        ConflictMatrixEditor editor = editor();
        assertSame(editor.panel(), editor.getComponent());
        assertTrue(editor.panel().isInEditor());
        assertFalse(toolWindowPage().isInEditor());
        assertTrue(editor.isValid());
        assertFalse(editor.isModified());
    }

    public void testTabRechnetNichtNeuWennDasToolWindowSchonGerechnetHat() {
        toolWindowPage();
        ConflictMatrixService service = ConflictMatrixService.getInstance(getProject());
        assertFalse(service.isRunning());

        ConflictMatrixEditor editor = editor();

        assertFalse("Stand übernommen, keine zweite Rechnung", service.isRunning());
        assertFalse(editor.panel().isRunning());
        assertEquals(service.matrix() != null, editor.panel().canCopyMarkdown());
    }

    public void testAbbrechenInEinerAnsichtBeendetDieRechnungFuerAlle() {
        ConflictMatrixPanel page = toolWindowPage();
        ConflictMatrixEditor editor = editor();
        ConflictMatrixService service = ConflictMatrixService.getInstance(getProject());

        page.refresh();
        assertTrue(editor.panel().isRunning());
        editor.panel().cancelRunning();

        assertFalse(service.isRunning());
        assertFalse(page.isRunning());
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        assertFalse("verworfenes Ergebnis startet nichts neu", service.isRunning());
    }

    public void testOeffnenGibtEsNurImToolWindow() {
        AnActionEvent inToolWindow = openActionEvent(toolWindowPage());
        assertTrue(inToolWindow.getPresentation().isVisible());
        assertTrue(inToolWindow.getPresentation().isEnabled());

        AnActionEvent inEditor = openActionEvent(editor().panel());
        assertFalse(inEditor.getPresentation().isVisible());
    }
}
