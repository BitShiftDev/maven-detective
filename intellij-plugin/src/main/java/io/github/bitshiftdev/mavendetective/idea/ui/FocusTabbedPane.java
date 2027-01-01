package io.github.bitshiftdev.mavendetective.idea.ui;

import com.intellij.ui.components.JBTabbedPane;
import com.intellij.util.ui.JBUI;

import java.awt.BasicStroke;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;
import java.awt.geom.RoundRectangle2D;

/**
 * Reiter, die den Tastaturfokus zeigen: ein Ring in der Fokusfarbe des Themes um den gewählten Reiter. Die Oberfläche der
 * IDE zeichnet an Reitern keinen.
 */
public final class FocusTabbedPane extends JBTabbedPane {

    private static final int RING_WIDTH = 2;
    private static final int RING_ARC = 8;

    public FocusTabbedPane() {
        addFocusListener(new FocusListener() {
            @Override
            public void focusGained(FocusEvent e) {
                repaint();
            }

            @Override
            public void focusLost(FocusEvent e) {
                repaint();
            }
        });
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        int tab = getSelectedIndex();
        if (tab < 0 || !isFocusOwner()) {
            return;
        }
        Rectangle r = getBoundsAt(tab);
        float width = JBUI.scale((float) RING_WIDTH);
        float arc = JBUI.scale((float) RING_ARC);
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g2.setColor(JBUI.CurrentTheme.Focus.focusColor());
            g2.setStroke(new BasicStroke(width));
            g2.draw(new RoundRectangle2D.Float(r.x + width / 2, r.y + width / 2, r.width - width, r.height - width, arc, arc));
        } finally {
            g2.dispose();
        }
    }
}
