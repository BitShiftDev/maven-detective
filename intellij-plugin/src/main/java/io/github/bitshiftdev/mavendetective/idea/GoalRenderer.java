package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.keymap.KeymapUtil;
import com.intellij.ui.SimpleColoredComponent;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.EmptyIcon;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectiveColors;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.ListCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FontMetrics;
import java.awt.Insets;
import java.util.function.Function;

/** Zeile im Popup „Goal ausführen“: links der Name mit den getroffenen Stellen, rechts, wie es zuletzt ausging und was es ist. */
final class GoalRenderer extends JPanel implements ListCellRenderer<GoalEntries.Hit> {

    private static final Icon EMPTY = EmptyIcon.create(AllIcons.Nodes.Favorite);

    private static final String ELLIPSIS = "…";

    private final JBLabel mark = new JBLabel();
    private final SimpleColoredComponent name = new SimpleColoredComponent();
    private final JBLabel result = new JBLabel();
    private final JBLabel kind = new JBLabel();
    private final JPanel right = new JPanel(new BorderLayout(JBUI.scale(12), 0));
    private final Function<GoalEntry, GoalResults.@Nullable Result> results;

    /** @param results wie ein Eintrag zuletzt ausging, {@code null}: nicht bekannt */
    GoalRenderer(@NotNull Function<GoalEntry, GoalResults.@Nullable Result> results) {
        super(new BorderLayout(JBUI.scale(8), 0));
        this.results = results;
        setBorder(JBUI.Borders.empty(3, 12));
        name.setOpaque(false);
        name.setIpad(JBUI.emptyInsets());
        add(mark, BorderLayout.WEST);
        add(name, BorderLayout.CENTER);
        right.setOpaque(false);
        right.add(result, BorderLayout.WEST);
        right.add(kind, BorderLayout.EAST);
        add(right, BorderLayout.EAST);
    }

    /** Alle Zeilen sind gleich hoch. */
    int rowHeight() {
        mark.setIcon(EMPTY);
        name.clear();
        name.append("x");
        kind.setText("x");
        return getPreferredSize().height;
    }

    @Override
    public Component getListCellRendererComponent(JList<? extends GoalEntries.Hit> list, GoalEntries.Hit hit, int index,
                                                  boolean selected, boolean focused) {
        // Die Liste hat nie den Fokus, ihre Auswahl gilt trotzdem für Enter: Sie sieht deshalb immer aktiv aus
        setBackground(selected ? UIUtil.getListSelectionBackground(true) : list.getBackground());
        boolean startable = !(hit.entry() instanceof GoalEntry.Unavailable);
        Color foreground = selected || startable ? UIUtil.getListForeground(selected, true) : UIUtil.getInactiveTextColor();
        mark.setIcon(switch (hit.mark()) {
            case FAVOURITE -> AllIcons.Nodes.Favorite;
            case RECENT -> AllIcons.Vcs.History;
            case TYPED -> AllIcons.Actions.Execute;
            case NONE -> EMPTY;
        });
        kind.setText(kind(hit));
        kind.setForeground(selected ? foreground : DetectiveColors.SECONDARY);
        GoalResults.Result last = results.apply(hit.entry());
        result.setVisible(last != null);
        if (last != null) {
            result.setText(text(last));
            result.setForeground(selected ? foreground : last.green() ? DetectiveColors.DELTA_UP : DetectiveColors.DELTA_DOWN);
        }
        name.clear();
        String whole = text(hit);
        String text = shortened(whole, room(list));
        int shown = text.equals(whole) ? whole.length() : text.length() - ELLIPSIS.length();
        int shift = Math.max(0, whole.indexOf(hit.entry().name()));
        int from = 0;
        for (NameMatch.Range r : hit.ranges()) {
            int start = Math.min(shown, shift + r.start());
            int end = Math.min(shown, shift + r.end());
            append(text.substring(from, start), SimpleTextAttributes.STYLE_PLAIN, foreground);
            append(text.substring(start, end), SimpleTextAttributes.STYLE_SEARCH_MATCH, foreground);
            from = end;
        }
        append(text.substring(from), SimpleTextAttributes.STYLE_PLAIN, foreground);
        getAccessibleContext().setAccessibleName(spoken(hit, last));
        return this;
    }

    /** Platz für den Text des noch leeren Namens; was es ist, steht auch bei einem langen Befehl daneben. */
    private int room(JList<?> list) {
        Insets border = getInsets();
        int around = border.left + border.right + 2 * ((BorderLayout) getLayout()).getHgap();
        return list.getWidth() - around - mark.getPreferredSize().width - name.getPreferredSize().width - right.getPreferredSize().width;
    }

    /** So viel vom Anfang, wie Platz hat; ohne bekannte Breite der ganze Text. */
    private @Nls String shortened(@Nls String text, int room) {
        FontMetrics metrics = name.getFontMetrics(getFont());
        if (room <= 0 || metrics.stringWidth(text) <= room) {
            return text;
        }
        int width = metrics.stringWidth(ELLIPSIS);
        int end = 0;
        while (end < text.length() && width + metrics.charWidth(text.charAt(end)) <= room) {
            width += metrics.charWidth(text.charAt(end));
            end++;
        }
        return text.substring(0, end) + ELLIPSIS;
    }

    private void append(@Nls String text, int style, Color foreground) {
        if (!text.isEmpty()) {
            name.append(text, new SimpleTextAttributes(style, foreground));
        }
    }

    /** So liest ein Screenreader den Eintrag vor. */
    static @Nls @NotNull String spoken(@NotNull GoalEntries.Hit hit, GoalResults.@Nullable Result last) {
        String text = text(hit) + ", " + kind(hit);
        String marked = switch (hit.mark()) {
            case FAVOURITE -> text + ", " + MavenDetectiveBundle.message("goal.mark.favourite");
            case RECENT -> text + ", " + MavenDetectiveBundle.message("goal.mark.recent");
            case TYPED, NONE -> text;
        };
        return last == null ? marked : marked + ", " + text(last);
    }

    private static @Nls String text(GoalResults.Result last) {
        return MavenDetectiveBundle.message(last.green() ? "goal.result.green" : "goal.result.red", RunDurations.format(last.millis()));
    }

    /** Enthält den Namen, in dem die Suche trifft. */
    private static @Nls String text(GoalEntries.Hit hit) {
        GoalEntry entry = hit.entry();
        if (hit.mark() == GoalEntries.Mark.TYPED) {
            return MavenDetectiveBundle.message("goal.typed", entry.name());
        }
        if (!(entry instanceof GoalEntry.MissingPlugin missing)) {
            return entry.name();
        }
        String version = missing.plugin().version();
        return MavenDetectiveBundle.message("goal.missing", version == null ? entry.name() : entry.name() + " " + version);
    }

    private static @Nls String kind(GoalEntries.Hit hit) {
        if (hit.note() != null) {
            return hit.note();
        }
        return switch (hit.entry()) {
            case GoalEntry.Command ignored -> MavenDetectiveBundle.message("goal.kind.command");
            case GoalEntry.Phase ignored -> MavenDetectiveBundle.message("goal.kind.phase");
            case GoalEntry.Configuration ignored -> MavenDetectiveBundle.message("goal.kind.configuration");
            case GoalEntry.PluginGoal goal -> MavenDetectiveBundle.message("goal.kind.plugin", goal.origin());
            case GoalEntry.Unavailable ignored -> MavenDetectiveBundle.message("goal.kind.unavailable");
            case GoalEntry.MissingPlugin ignored ->
                    MavenDetectiveBundle.message("goal.kind.missing", KeymapUtil.getKeystrokeText(GoalPanel.RUN));
        };
    }
}
