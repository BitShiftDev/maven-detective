package io.github.bitshiftdev.mavendetective.idea.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import org.jetbrains.annotations.NotNull;

import javax.swing.JComponent;
import java.awt.BorderLayout;

/**
 * Hülle um ein Editorfeld in einer Seite des Tool-Windows, damit es seinen Rahmen behält: {@link DetectivePanel} ist ohne
 * Rahmen, deshalb nimmt die Plattform bei jeder neuen Komponente darin allen Rollflächen den Rahmen, und auf der Rollfläche
 * im Editor sitzt der des Feldes. Sie sucht nur in {@code JPanel} und {@code JLayeredPane}; diese Hülle ist keines davon.
 *
 * <p>Ein neues Theme ersetzt den Rahmen ebenfalls und lässt die Textfarbe des alten stehen. Danach bekommt das Feld einen
 * neuen Editor.
 */
public final class OwnBorder extends JComponent {

    private final JComponent field;

    public OwnBorder(@NotNull JComponent field) {
        this.field = field;
        setLayout(new BorderLayout());
        add(field, BorderLayout.CENTER);
    }

    /** Beim Wechsel des Themes wächst das Feld erst nach dem Zeichnen auf seine Höhe; ohne dies blieben Reste stehen. */
    @Override
    public void doLayout() {
        super.doLayout();
        repaint();
    }

    @Override
    public void updateUI() {
        super.updateUI();
        // Erst kommt noch das Feld selbst an die Reihe
        ApplicationManager.getApplication().invokeLater(this::renewEditor, ModalityState.any());
    }

    /** Ein Editorfeld gibt seinen Editor ab, sobald es aus der Oberfläche verschwindet, und legt beim Einfügen einen neuen an. */
    private void renewEditor() {
        if (isDisplayable()) {
            remove(field);
            add(field, BorderLayout.CENTER);
            revalidate();
            repaint();
        }
    }
}
