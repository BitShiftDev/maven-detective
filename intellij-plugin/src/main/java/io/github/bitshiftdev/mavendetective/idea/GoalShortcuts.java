package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.Shortcut;
import com.intellij.openapi.keymap.Keymap;
import com.intellij.openapi.keymap.KeymapManager;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Set;

/**
 * Teilt eine Taste mit dem Plugin Maven Helper, das dieselben Kürzel vorgibt: Solange der Nutzer nichts daran geändert
 * hat, öffnet sich dessen Popup. Ein Kürzel, das der Nutzer unserer Aktion selbst gegeben hat, gilt immer.
 */
final class GoalShortcuts {

    /** So beginnen die IDs der Aktionen von Maven Helper. */
    static final String MAVEN_HELPER_PREFIX = "MavenHelper.";

    private GoalShortcuts() {
    }

    /** Tritt die Aktion auf dieser Taste hinter Maven Helper zurück? */
    static boolean giveWay(@NotNull AnAction own, @NotNull List<? extends AnAction> onSameKey) {
        return shared(own, onSameKey) == Shared.DEFAULT;
    }

    /** Hat der Nutzer diese Taste unserer Aktion gegeben, obwohl sie auch Maven Helper hat? */
    static boolean comesFirst(@NotNull AnAction own, @NotNull List<? extends AnAction> onSameKey) {
        return shared(own, onSameKey) == Shared.CHOSEN;
    }

    private enum Shared {
        /** Maven Helper hat die Taste nicht. */
        NOT,
        /** Beide haben sie, unsere Aktion aus der Vorgabe. */
        DEFAULT,
        /** Beide haben sie, unsere Aktion vom Nutzer. */
        CHOSEN
    }

    private static Shared shared(AnAction own, List<? extends AnAction> onSameKey) {
        KeymapManager manager = KeymapManager.getInstance();
        String id = ActionManager.getInstance().getId(own);
        if (!MavenHelper.isActive() || manager == null || id == null) {
            return Shared.NOT;
        }
        Keymap keymap = manager.getActiveKeymap();
        Set<Shortcut> ours = Set.of(keymap.getShortcuts(id));
        Set<Shortcut> defaults = Set.of(bundled(keymap).getShortcuts(id));
        Shared out = Shared.NOT;
        for (AnAction other : onSameKey) {
            String otherId = ActionManager.getInstance().getId(other);
            if (otherId == null || !otherId.startsWith(MAVEN_HELPER_PREFIX)) {
                continue;
            }
            for (Shortcut s : keymap.getShortcuts(otherId)) {
                if (ours.contains(s)) {
                    if (!defaults.contains(s)) {
                        return Shared.CHOSEN;
                    }
                    out = Shared.DEFAULT;
                }
            }
        }
        return out;
    }

    /** Die mitgelieferte Keymap, von der die des Nutzers abstammt; nur mitgelieferte sind nicht änderbar. */
    private static Keymap bundled(Keymap keymap) {
        Keymap k = keymap;
        while (k.canModify() && k.getParent() != null) {
            k = k.getParent();
        }
        return k;
    }
}
