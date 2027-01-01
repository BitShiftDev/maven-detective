package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ide.IdeEventQueue;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.KeyboardShortcut;
import com.intellij.openapi.keymap.impl.ActionProcessor;
import com.intellij.openapi.keymap.impl.IdeKeyEventDispatcher;
import org.jetbrains.annotations.NotNull;

import javax.swing.JPanel;
import javax.swing.KeyStroke;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;

/** Drückt Kürzel so, wie die IDE sie über die Keymap verteilt. */
final class IdeKeys {

    private IdeKeys() {
    }

    /**
     * @param modal   Liegt der Fokus in einem modalen Fenster oder Popup?
     * @param perform führt die Aktion auch aus
     * @return IDs der Aktionen, die der Tastendruck auslöst
     */
    static List<String> press(String keystroke, DataContext context, boolean modal, boolean perform) {
        KeyStroke key = KeyStroke.getKeyStroke(keystroke);
        JPanel source = new JPanel();
        KeyEvent event = new KeyEvent(source, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), key.getModifiers(), key.getKeyCode(), 'r');
        IdeKeyEventDispatcher dispatcher = IdeEventQueue.getInstance().getKeyEventDispatcher();
        boolean before = dispatcher.getContext().isModalContext();
        List<String> out = new ArrayList<>();
        try {
            dispatcher.getContext().setInputEvent(event);
            dispatcher.getContext().setDataContext(context);
            dispatcher.getContext().setModalContext(modal);
            dispatcher.updateCurrentContext(source, new KeyboardShortcut(key, null));
            if (dispatcher.getContext().getShortcut() == null) {   // keine Aktion gilt hier
                return out;
            }
            dispatcher.processAction(event, new ActionProcessor() {
                @Override
                public void performAction(@NotNull InputEvent inputEvent, @NotNull AnAction action, @NotNull AnActionEvent e) {
                    out.add(ActionManager.getInstance().getId(action));
                    if (perform) {
                        action.actionPerformed(e);
                    }
                }
            });
        } finally {
            dispatcher.getContext().setModalContext(before);
        }
        return out;
    }
}
