package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ui.ClickListener;

import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JTree;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;

/** Mausklicks auf Listen und Bäume, wie das Betriebssystem oder die IDE sie meldet. */
final class Clicks {

    private static final int WIDTH = 600;
    private static final int HEIGHT = 2000;

    private static long time = 1_000;

    private Clicks() {
    }

    /** Mitte der Zeile; die Ansicht bekommt dafür eine Größe. */
    static Point row(JComponent view, int row) {
        view.setSize(WIDTH, HEIGHT);
        Rectangle bounds = view instanceof JTree tree ? tree.getRowBounds(row) : ((JList<?>) view).getCellBounds(row, row);
        return new Point(bounds.x + 5, bounds.y + bounds.height / 2);
    }

    /** Ein Punkt weit unter der letzten Zeile. */
    static Point below(JComponent view) {
        view.setSize(WIDTH, HEIGHT);
        return new Point(20, HEIGHT - 5);
    }

    /** Rechtsklick wie unter Linux und macOS: Schon das Drücken öffnet das Menü. */
    static void right(JComponent view, Point at) {
        popup(view, MouseEvent.MOUSE_PRESSED, InputEvent.BUTTON3_DOWN_MASK, at);
        send(view, MouseEvent.MOUSE_RELEASED, 0, at, 1, false, MouseEvent.BUTTON3);
    }

    /** Rechtsklick wie unter Windows: Erst das Loslassen öffnet das Menü. */
    static void rightOnRelease(JComponent view, Point at) {
        send(view, MouseEvent.MOUSE_PRESSED, InputEvent.BUTTON3_DOWN_MASK, at, 1, false, MouseEvent.BUTTON3);
        popup(view, MouseEvent.MOUSE_RELEASED, 0, at);
    }

    /** Kontextmenü per Tastatur: Die IDE meldet dafür einen Klick ohne gedrückte Taste. */
    static void menuKey(JComponent view, Point at) {
        popup(view, MouseEvent.MOUSE_PRESSED, 0, at);
    }

    /**
     * Doppelklick für die {@link ClickListener}. Die Auswahl setzt Swing beim Klick selbst, aber nicht ohne Bildschirm:
     * Der Test wählt vorher.
     */
    static void twice(JComponent view, Point at) {
        for (MouseListener listener : view.getMouseListeners()) {
            if (listener.getClass().getEnclosingClass() == ClickListener.class) {
                for (int count = 1; count <= 2; count++) {
                    listener.mousePressed(event(view, MouseEvent.MOUSE_PRESSED, InputEvent.BUTTON1_DOWN_MASK, at, count, false, MouseEvent.BUTTON1));
                    listener.mouseReleased(event(view, MouseEvent.MOUSE_RELEASED, 0, at, count, false, MouseEvent.BUTTON1));
                }
            }
        }
        time += 10_000;
    }

    /** Ohne Bildschirm lässt sich das Menü nicht zeigen; bis dahin ist alles gelaufen, was es vorbereitet. */
    private static void popup(JComponent view, int id, int modifiers, Point at) {
        try {
            send(view, id, modifiers, at, 1, true, MouseEvent.BUTTON3);
            throw new AssertionError("kein Kontextmenü");
        } catch (IllegalArgumentException e) {
            if (!String.valueOf(e.getMessage()).startsWith("component must be shown on the screen")) {
                throw e;
            }
        }
    }

    private static void send(JComponent view, int id, int modifiers, Point at, int count, boolean popup, int button) {
        view.dispatchEvent(event(view, id, modifiers, at, count, popup, button));
    }

    private static MouseEvent event(JComponent view, int id, int modifiers, Point at, int count, boolean popup, int button) {
        return new MouseEvent(view, id, time += 10, modifiers, at.x, at.y, count, popup, button);
    }
}
