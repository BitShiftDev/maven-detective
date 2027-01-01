package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ui.JBColor;
import com.intellij.ui.components.ActionLink;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;

import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.text.View;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.event.ActionListener;

/**
 * Zeile über den Ansichten, solange für das Gezeigte etwas Besonderes gilt, etwa ein Filter: was gilt, und ein Link, der
 * es beendet. Passt beides nicht nebeneinander, bricht der Text um, und der Link steht darunter.
 */
final class NoticeBar extends JPanel {

    private static final int GAP_X = 8;
    private static final int GAP_Y = 3;

    private final JTextArea text = DiagnosisCard.text("", JBFont.label());
    private final ActionLink link;

    NoticeBar(@NotNull Color background, @Nls @NotNull String link, @NotNull Runnable action) {
        super(null);
        this.link = new ActionLink(link, (ActionListener) e -> action.run());
        setBorder(JBUI.Borders.compound(JBUI.Borders.customLineBottom(JBColor.border()), JBUI.Borders.empty(GAP_Y, GAP_X)));
        setBackground(background);
        text.setFocusable(false);
        add(text);
        add(this.link);
        setVisible(false);
    }

    void show(@Nls @NotNull String message) {
        text.setText(message);
        setVisible(true);
        revalidate();
    }

    /** Leer, solange die Zeile nicht zu sehen ist. */
    @Nls @NotNull String text() {
        return isVisible() ? text.getText() : "";
    }

    @Override
    public Dimension getPreferredSize() {
        Places p = places();
        Rectangle all = p.text().union(p.link());
        Insets in = getInsets();
        return new Dimension(all.width + in.left + in.right, all.height + in.top + in.bottom);
    }

    @Override
    public void doLayout() {
        Places p = places();
        text.setBounds(p.text());
        link.setBounds(p.link());
    }

    /** Die Höhe folgt aus der Breite; eine neue Breite braucht deshalb einen weiteren Durchgang des Containers. */
    @Override
    public void setBounds(int x, int y, int width, int height) {
        boolean resized = width != getWidth();
        super.setBounds(x, y, width, height);
        if (resized) {
            revalidate();
        }
    }

    /** Wo Text und Link bei der jetzigen Breite stehen; solange keine feststeht, in einer Zeile. */
    private Places places() {
        Insets in = getInsets();
        Dimension linkSize = link.getPreferredSize();
        int gap = JBUI.scale(GAP_X);
        FontMetrics font = text.getFontMetrics(text.getFont());
        int oneLine = font.stringWidth(text.getText()) + JBUI.scale(2);   // gebrochene Schriftbreiten brechen sonst um
        int available = getWidth() - in.left - in.right;
        if (getWidth() <= 0 || oneLine + gap + linkSize.width <= available) {
            int height = Math.max(font.getHeight(), linkSize.height);
            return new Places(new Rectangle(in.left, in.top + (height - font.getHeight()) / 2, oneLine, font.getHeight()),
                    new Rectangle(in.left + oneLine + gap, in.top + (height - linkSize.height) / 2, linkSize.width, linkSize.height));
        }
        int height = wrappedHeight(Math.max(1, available));
        return new Places(new Rectangle(in.left, in.top, available, height),
                new Rectangle(in.left, in.top + height + JBUI.scale(GAP_Y), Math.min(linkSize.width, available), linkSize.height));
    }

    private int wrappedHeight(int width) {
        View root = text.getUI().getRootView(text);
        root.setSize(width, Short.MAX_VALUE);
        return (int) Math.ceil(root.getPreferredSpan(View.Y_AXIS));
    }

    private record Places(@NotNull Rectangle text, @NotNull Rectangle link) {
    }
}
