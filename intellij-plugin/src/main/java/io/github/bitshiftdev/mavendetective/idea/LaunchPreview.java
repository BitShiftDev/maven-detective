package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.util.text.StringUtil;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.panels.VerticalLayout;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectiveColors;
import io.github.bitshiftdev.mavendetective.idea.ui.Html;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.nio.file.Path;
import java.util.List;

/** Zeile unter der Liste: der Befehl, den Enter startet, und sein Ordner. Ein langer Befehl ist gekürzt, der Tooltip zeigt ihn ganz. */
final class LaunchPreview extends JPanel {

    private static final int MAX_FOLDER_CHARS = 40;
    /** Ab hier bricht der Tooltip um, in dieser Breite. */
    private static final int MAX_TOOLTIP_CHARS = 90;
    private static final int TOOLTIP_WIDTH = 520;
    /** Hält die Zeile so hoch wie mit Text. */
    private static final String BLANK = " ";

    final JBLabel command = new JBLabel(BLANK);
    final JBLabel folder = new JBLabel(BLANK);
    /** Was der Nutzer über diesen Lauf noch wissen soll, je Satz eine Zeile; meistens leer. */
    private final JPanel hints = new JPanel(new VerticalLayout(0));
    private List<@Nls String> notes = List.of();

    LaunchPreview() {
        super(new VerticalLayout(JBUI.scale(2)));
        setOpaque(false);
        setBorder(JBUI.Borders.compound(JBUI.Borders.customLineTop(JBUI.CurrentTheme.Popup.separatorColor()), JBUI.Borders.empty(6, 12)));
        // „<html>“ in einem Befehl ist Text
        command.putClientProperty("html.disable", true);
        folder.putClientProperty("html.disable", true);
        hints.setOpaque(false);
        hints.setVisible(false);
        JPanel line = new JPanel(new BorderLayout(JBUI.scale(16), 0));
        line.setOpaque(false);
        line.add(command, BorderLayout.CENTER);
        line.add(folder, BorderLayout.EAST);
        add(line);
        add(hints);
    }

    /**
     * @param run     {@code null}: Der Eintrag startet nichts, oder es ist noch nicht bekannt
     * @param project Ordner des Projekts; {@code null}: hat keinen
     * @param notes   Hinweise zu dem, was startet
     */
    void show(@Nullable ShownRun run, @Nullable Path project, @NotNull List<@Nls String> notes) {
        command.setText(run == null ? BLANK : MavenDetectiveBundle.message("goal.command", run.command()));
        command.setToolTipText(run == null ? null : tooltip(run.command()));
        folder.setText(run == null ? BLANK : MavenDetectiveBundle.message("goal.folder",
                StringUtil.shortenPathWithEllipsis(LaunchLabels.folder(run.directory(), project), MAX_FOLDER_CHARS)));
        folder.setToolTipText(run == null ? null : Html.esc(run.directory().toString()));
        if (!notes.equals(this.notes)) {
            this.notes = List.copyOf(notes);
            hints.removeAll();
            for (String note : notes) {
                hints.add(hint(note));
            }
            hints.setVisible(!notes.isEmpty());
        }
    }

    private static JBLabel hint(@Nls String note) {
        JBLabel hint = new JBLabel();
        hint.putClientProperty("html.disable", true);
        hint.setText(note);
        hint.setToolTipText(Html.esc(note));
        hint.setFont(JBFont.small());
        hint.setForeground(DetectiveColors.SECONDARY);
        return hint;
    }

    @NotNull List<@Nls String> notes() {
        return notes;
    }

    /** In der Liste hinter {@code -pl} steht kein Leerzeichen; umbrechen soll sie trotzdem zwischen zwei Modulen. */
    private static @Nls String tooltip(@NotNull String command) {
        String text = Html.esc(command).replace(",", ",\u200b");
        return command.length() <= MAX_TOOLTIP_CHARS ? "<html>" + text + "</html>"
                : "<html><div style='width:" + JBUI.scale(TOOLTIP_WIDTH) + "px'>" + text + "</div></html>";
    }

    /** Für einen Screenreader: der ganze Befehl und der Ordner; {@code null}: Es steht nichts da. */
    @Nls @Nullable String spoken() {
        if (BLANK.equals(command.getText())) {
            return null;
        }
        String text = command.getText() + ". " + folder.getText();
        return notes.isEmpty() ? text : text + ". " + String.join(" ", notes);
    }
}
