package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ui.ColorUtil;
import io.github.bitshiftdev.mavendetective.core.deps.ChangeEffect;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectiveColors;
import io.github.bitshiftdev.mavendetective.idea.ui.Html;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** {@link ChangeEffect} als HTML für Dialog und Vorschau und als Zeilen für eine Meldung. */
final class EffectText {

    /** Mehr Zeilen zeigt eine Meldung nicht; sie würde sonst den halben Bildschirm füllen. */
    static final int MAX_LINES = 8;

    private EffectText() {
    }

    static @NotNull String html(@NotNull ChangeEffect effect) {
        StringBuilder out = new StringBuilder();
        for (ChangeEffect.Line line : effect.getGeneral()) {
            append(out, line);
        }
        boolean named = isNamed(effect);
        for (ChangeEffect.Module module : effect.getModules()) {
            if (named) {
                out.append("<div style=\"margin-top:4\"><b>")
                        .append(Html.esc(MavenDetectiveBundle.message("effect.module", module.getName()))).append("</b></div>");
            }
            for (ChangeEffect.Line line : module.getLines()) {
                append(out, line);
            }
        }
        if (effect.getUnchanged() != null) {
            out.append("<div style=\"margin-top:4\">").append(secondary(effect.getUnchanged())).append("</div>");
        }
        return out.toString();
    }

    private static void append(StringBuilder out, ChangeEffect.Line line) {
        String text = Html.esc(line.getText());
        out.append("<div>").append(switch (line.getKind()) {
            case PLACE, RESULT -> text;
            case CHANGE, REMAINING -> "• " + text;
            case RISK -> Html.error(text);
            case GAP -> secondary(line.getText());
        }).append("</div>");
    }

    private static String secondary(String text) {
        return "<span style=\"color:#" + ColorUtil.toHex(DetectiveColors.SECONDARY) + "\">" + Html.esc(text) + "</span>";
    }

    /** Die wichtigsten Zeilen zuerst, höchstens {@link #MAX_LINES}; was fehlt, nennt die letzte. */
    static @NotNull List<String> lines(@NotNull ChangeEffect effect) {
        List<String> all = new ArrayList<>();
        for (ChangeEffect.Line line : effect.getGeneral()) {
            all.add(line.getText());
        }
        boolean named = isNamed(effect);
        for (ChangeEffect.Module module : effect.getModules()) {
            for (ChangeEffect.Line line : module.getLines()) {
                all.add(named ? MavenDetectiveBundle.message("effect.module.line", module.getName(), line.getText()) : line.getText());
            }
        }
        if (effect.getUnchanged() != null) {
            all.add(effect.getUnchanged());
        }
        if (all.size() <= MAX_LINES) {
            return all;
        }
        List<String> out = new ArrayList<>(all.subList(0, MAX_LINES));
        out.add(MavenDetectiveBundle.message("effect.more", all.size() - MAX_LINES));
        return out;
    }

    /** Ein einzelnes Modul braucht keine Überschrift. */
    private static boolean isNamed(ChangeEffect effect) {
        return effect.getModules().size() > 1 || effect.getUnchanged() != null;
    }
}
