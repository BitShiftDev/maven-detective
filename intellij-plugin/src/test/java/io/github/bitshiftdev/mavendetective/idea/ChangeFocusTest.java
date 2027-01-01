package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.util.Disposer;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.util.ui.UIUtil;
import io.github.bitshiftdev.mavendetective.idea.ui.FocusHandover;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;

/** Wo die Tastatur in „Ausschließen“, „Entfernen“ und „Version festlegen“ steht. */
public class ChangeFocusTest extends ChangeTestCase {

    private <T extends ChangePanel<?>> T opened(T panel) {
        Disposer.register(getTestRootDisposable(), panel);
        assertSame("solange gelesen wird, hält der Inhalt den Fokus", panel.component(), panel.initialFocus());
        settle(panel);
        return panel;
    }

    public void testFokusImVersionsfeldSobaldEsDaIst() {
        VersionPanel panel = opened(new VersionPanel(getProject(), new ChangePanel.Target(app, LIB), host()));
        assertSame(panel.versions().getEditor().getEditorComponent(), panel.initialFocus());
        assertTabStops(panel);
    }

    public void testFokusAufDemErstenAenderbarenHaekchen() throws Exception {
        parent("");
        // der Weg über den fremden Parent lässt sich nicht ändern
        write(repo.resolve("org/company/company/5/company-5.pom"), """
                <project><modelVersion>4.0.0</modelVersion><groupId>org.company</groupId><artifactId>company</artifactId>
                <version>5</version><packaging>pom</packaging><dependencies>%s</dependencies></project>
                """.formatted(ModelProject.dep("org.b:b:1")));
        write(app, """
                <project><modelVersion>4.0.0</modelVersion>
                <parent><groupId>org.company</groupId><artifactId>company</artifactId><version>5</version></parent>
                <groupId>org.example</groupId><artifactId>app</artifactId><version>1</version>
                <dependencies>%s</dependencies></project>
                """.formatted(ModelProject.dep("org.a:a:1")));
        ExcludePanel panel = opened(new ExcludePanel(getProject(), new ChangePanel.Target(app, LIB), null, host()));

        assertEquals(2, panel.boxes().size());
        JBCheckBox focused = (JBCheckBox) panel.initialFocus();
        assertTrue(focused.isEnabled());
        assertEquals("org.a:a:1", focused.getText());
        assertTabStops(panel);
    }

    public void testOhneLesbarePomStehtDerFokusAufDemKnopf() throws Exception {
        write(app, "<project>");
        VersionPanel panel = opened(new VersionPanel(getProject(), new ChangePanel.Target(app, LIB), host()));
        assertSame(button, panel.initialFocus());
    }

    public void testOhneAuswahlStehtDerFokusAufDemKnopf() {
        RemovePanel panel = opened(new RemovePanel(getProject(), new ChangePanel.Target(app, "org.a:a"),
                tree().getChildren().get(0), host()));
        assertSame(button, panel.initialFocus());
        assertTabStops(panel);
    }

    private static void assertTabStops(ChangePanel<?> panel) {
        for (JTextArea area : UIUtil.findComponentsOfType(panel.component(), JTextArea.class)) {
            assertFalse(area.getText(), area.isFocusable());
        }
    }

    // ---- Übergabe: im Test ohne Bildschirm meldet der Test den Fokus selbst

    private static final class Field extends JTextField {
        private int requests;

        Field() {
            super("2.0");
        }

        @Override
        public boolean requestFocusInWindow() {
            requests++;
            return true;
        }
    }

    private final JPanel holder = new JPanel();
    private final Field field = new Field();

    private static void focus(JComponent c, int id, boolean temporary) {
        for (FocusListener l : c.getFocusListeners()) {
            FocusEvent e = new FocusEvent(c, id, temporary);
            if (id == FocusEvent.FOCUS_GAINED) {
                l.focusGained(e);
            } else {
                l.focusLost(e);
            }
        }
    }

    public void testFokusGehtUeberWennDerInhaltDaIst() {
        FocusHandover handover = new FocusHandover(holder, () -> field);
        assertSame(holder, handover.initial());
        focus(holder, FocusEvent.FOCUS_GAINED, false);
        assertEquals(0, field.requests);

        handover.ready();
        assertEquals(1, field.requests);
        assertEquals("Tippen ersetzt den Vorschlag", "2.0", field.getSelectedText());
        focus(holder, FocusEvent.FOCUS_LOST, false);
        assertFalse(holder.isFocusable());
        handover.ready();
        assertEquals("nur einmal", 1, field.requests);
    }

    public void testSelbstVersetzterFokusBleibt() {
        FocusHandover handover = new FocusHandover(holder, () -> field);
        handover.initial();
        focus(holder, FocusEvent.FOCUS_GAINED, false);
        focus(holder, FocusEvent.FOCUS_LOST, false);   // Tab zu „Abbrechen“

        handover.ready();
        assertEquals(0, field.requests);
        assertFalse(holder.isFocusable());
    }

    public void testNachWechselDesFenstersGehtDerFokusBeiDerRueckkehrUeber() {
        FocusHandover handover = new FocusHandover(holder, () -> field);
        handover.initial();
        focus(holder, FocusEvent.FOCUS_GAINED, false);
        focus(holder, FocusEvent.FOCUS_LOST, true);

        handover.ready();
        assertEquals("kein Fokus, während ein anderes Fenster vorn ist", 0, field.requests);
        focus(holder, FocusEvent.FOCUS_GAINED, true);
        assertEquals(1, field.requests);
    }

    public void testInhaltVorDemOeffnenBrauchtKeinenPlatzhalter() {
        FocusHandover handover = new FocusHandover(holder, () -> field);
        handover.ready();
        assertSame(field, handover.initial());
        assertFalse(holder.isFocusable());
    }
}
