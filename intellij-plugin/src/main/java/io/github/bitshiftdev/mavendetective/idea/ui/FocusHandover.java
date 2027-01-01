package io.github.bitshiftdev.mavendetective.idea.ui;

import org.jetbrains.annotations.NotNull;

import javax.swing.JComponent;
import javax.swing.text.JTextComponent;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;
import java.util.function.Supplier;

/**
 * Fokus für einen Dialog, dessen Inhalt erst nach dem Öffnen entsteht: Bis dahin hält ihn eine Fläche ohne eigene
 * Bedienung, danach geht er an das Ziel. Hat der Nutzer ihn vorher selbst versetzt, bleibt er dort. Nur EDT.
 */
public final class FocusHandover {

    private final JComponent holder;
    private final Supplier<JComponent> target;
    private boolean waiting = true;
    /** Die Fläche hat den Fokus oder bekommt ihn gleich, auch nach einem Wechsel zu einem anderen Fenster. */
    private boolean held;
    private boolean focused;

    /**
     * @param holder Fläche, die den Fokus hält, etwa der Inhalt des Dialogs
     * @param target wer ihn danach bekommt
     */
    public FocusHandover(@NotNull JComponent holder, @NotNull Supplier<JComponent> target) {
        this.holder = holder;
        this.target = target;
        holder.setFocusable(true);
        holder.addFocusListener(new FocusListener() {
            @Override
            public void focusGained(FocusEvent e) {
                focused = true;
                if (!waiting) {
                    pass();
                }
            }

            @Override
            public void focusLost(FocusEvent e) {
                focused = false;
                if (!e.isTemporary()) {
                    held = false;
                    holder.setFocusable(false);   // sonst hielte Tab dort
                }
            }
        });
    }

    /** Wer den Fokus beim Öffnen des Dialogs bekommen soll. */
    public @NotNull JComponent initial() {
        if (!waiting) {
            return target.get();
        }
        held = true;
        return holder;
    }

    /** Der Inhalt ist da. Nur der erste Aufruf wirkt. */
    public void ready() {
        if (!waiting) {
            return;
        }
        waiting = false;
        if (focused) {
            pass();
        } else if (!held) {
            holder.setFocusable(false);
        }
    }

    private void pass() {
        JComponent next = target.get();
        if (next instanceof JTextComponent field) {
            field.selectAll();   // wie beim Öffnen eines Dialogs: Tippen ersetzt den Vorschlag
        }
        next.requestFocusInWindow();
    }
}
