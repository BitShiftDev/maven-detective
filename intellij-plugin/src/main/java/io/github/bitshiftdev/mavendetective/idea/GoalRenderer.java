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

import javax.swing.Icon;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.ListCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;

/** Zeile im Popup „Goal ausführen“: links der Name mit den getroffenen Stellen, rechts, was es ist. */
final class GoalRenderer extends JPanel implements ListCellRenderer<GoalEntries.Hit> {

    private static final Icon EMPTY = EmptyIcon.create(AllIcons.Nodes.Favorite);

    private final JBLabel mark = new JBLabel();
    private final SimpleColoredComponent name = new SimpleColoredComponent();
    private final JBLabel kind = new JBLabel();

    GoalRenderer() {
        super(new BorderLayout(JBUI.scale(8), 0));
        setBorder(JBUI.Borders.empty(3, 12));
        name.setOpaque(false);
        name.setIpad(JBUI.emptyInsets());
        add(mark, BorderLayout.WEST);
        add(name, BorderLayout.CENTER);
        add(kind, BorderLayout.EAST);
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
        name.clear();
        String text = text(hit);
        int shift = Math.max(0, text.indexOf(hit.entry().name()));
        int from = 0;
        for (NameMatch.Range r : hit.ranges()) {
            append(text.substring(from, shift + r.start()), SimpleTextAttributes.STYLE_PLAIN, foreground);
            append(text.substring(shift + r.start(), shift + r.end()), SimpleTextAttributes.STYLE_SEARCH_MATCH, foreground);
            from = shift + r.end();
        }
        append(text.substring(from), SimpleTextAttributes.STYLE_PLAIN, foreground);
        kind.setText(kind(hit));
        kind.setForeground(selected ? foreground : DetectiveColors.SECONDARY);
        getAccessibleContext().setAccessibleName(spoken(hit));
        return this;
    }

    private void append(@Nls String text, int style, Color foreground) {
        if (!text.isEmpty()) {
            name.append(text, new SimpleTextAttributes(style, foreground));
        }
    }

    /** So liest ein Screenreader den Eintrag vor. */
    static @Nls @NotNull String spoken(@NotNull GoalEntries.Hit hit) {
        String text = text(hit) + ", " + kind(hit);
        return switch (hit.mark()) {
            case FAVOURITE -> text + ", " + MavenDetectiveBundle.message("goal.mark.favourite");
            case RECENT -> text + ", " + MavenDetectiveBundle.message("goal.mark.recent");
            case TYPED, NONE -> text;
        };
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
