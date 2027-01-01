package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ui.JBColor;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.WrapLayout;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;

import javax.swing.JPanel;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.event.ActionListener;

/**
 * Zeile über den Ansichten, solange für das Gezeigte etwas Besonderes gilt, etwa ein Filter: was gilt, und ein Link, der
 * es beendet.
 */
final class NoticeBar extends JPanel {

    private final JBLabel text = new JBLabel();

    NoticeBar(@NotNull Color background, @Nls @NotNull String link, @NotNull Runnable action) {
        super(new WrapLayout(FlowLayout.LEFT, JBUI.scale(8), JBUI.scale(3)));
        setBorder(JBUI.Borders.customLineBottom(JBColor.border()));
        setBackground(background);
        text.setBorder(JBUI.Borders.emptyRight(2));   // gebrochene Schriftbreiten schneiden sonst das letzte Zeichen an
        add(text);
        add(new ActionLink(link, (ActionListener) e -> action.run()));
        setVisible(false);
    }

    void show(@Nls @NotNull String message) {
        text.setText(message);
        text.setToolTipText(message);
        setVisible(true);
        revalidate();
    }

    /** Leer, solange die Zeile nicht zu sehen ist. */
    @Nls @NotNull String text() {
        return isVisible() ? text.getText() : "";
    }
}
