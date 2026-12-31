package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ui.JBColor;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.WrapLayout;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;

import javax.swing.JPanel;
import java.awt.FlowLayout;
import java.awt.event.ActionListener;

/** Zeile über den Ansichten, solange der Scope-Filter etwas ausblendet: was er zeigt oder verbirgt, und wie er endet. */
final class FilterBar extends JPanel {

    private final JBLabel text = new JBLabel();

    FilterBar(@NotNull Runnable reset) {
        super(new WrapLayout(FlowLayout.LEFT, JBUI.scale(8), JBUI.scale(3)));
        setBorder(JBUI.Borders.customLineBottom(JBColor.border()));
        setBackground(JBUI.CurrentTheme.Banner.INFO_BACKGROUND);
        text.setBorder(JBUI.Borders.emptyRight(2));   // gebrochene Schriftbreiten schneiden sonst das letzte Zeichen an
        add(text);
        add(new ActionLink(MavenDetectiveBundle.message("views.filter.reset"), (ActionListener) e -> reset.run()));
        setVisible(false);
    }

    void show(@Nls @NotNull String message) {
        text.setText(message);
        text.setToolTipText(message);
        setVisible(true);
        revalidate();
    }

    @Nls @NotNull String text() {
        return isVisible() ? text.getText() : "";
    }
}
