package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.keymap.KeymapUtil;
import com.intellij.ui.SimpleColoredComponent;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectiveColors;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;

import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.ListCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;

/** Zeile im Popup „Goal ausführen“: links der Name mit den getroffenen Stellen, rechts, was es ist. */
final class GoalRenderer extends JPanel implements ListCellRenderer<GoalEntries.Hit> {

    private final SimpleColoredComponent name = new SimpleColoredComponent();
    private final JBLabel kind = new JBLabel();

    GoalRenderer() {
        super(new BorderLayout(JBUI.scale(16), 0));
        setBorder(JBUI.Borders.empty(3, 12));
        name.setOpaque(false);
        name.setIpad(JBUI.emptyInsets());
        add(name, BorderLayout.CENTER);
        add(kind, BorderLayout.EAST);
    }

    @Override
    public Component getListCellRendererComponent(JList<? extends GoalEntries.Hit> list, GoalEntries.Hit hit, int index,
                                                  boolean selected, boolean focused) {
        // Die Liste hat nie den Fokus, ihre Auswahl gilt trotzdem für Enter: Sie sieht deshalb immer aktiv aus
        setBackground(selected ? UIUtil.getListSelectionBackground(true) : list.getBackground());
        Color foreground = UIUtil.getListForeground(selected, true);
        name.clear();
        String text = text(hit.entry());
        int shift = Math.max(0, text.indexOf(hit.entry().name()));
        int from = 0;
        for (NameMatch.Range r : hit.ranges()) {
            append(text.substring(from, shift + r.start()), SimpleTextAttributes.STYLE_PLAIN, foreground);
            append(text.substring(shift + r.start(), shift + r.end()), SimpleTextAttributes.STYLE_SEARCH_MATCH, foreground);
            from = shift + r.end();
        }
        append(text.substring(from), SimpleTextAttributes.STYLE_PLAIN, foreground);
        kind.setText(kind(hit.entry()));
        kind.setForeground(selected ? foreground : DetectiveColors.SECONDARY);
        getAccessibleContext().setAccessibleName(spoken(hit.entry()));
        return this;
    }

    private void append(@Nls String text, int style, Color foreground) {
        if (!text.isEmpty()) {
            name.append(text, new SimpleTextAttributes(style, foreground));
        }
    }

    /** So liest ein Screenreader den Eintrag vor. */
    static @Nls @NotNull String spoken(@NotNull GoalEntry entry) {
        return text(entry) + ", " + kind(entry);
    }

    /** Enthält den Namen, in dem die Suche trifft. */
    private static @Nls String text(GoalEntry entry) {
        if (!(entry instanceof GoalEntry.MissingPlugin missing)) {
            return entry.name();
        }
        String version = missing.plugin().version();
        return MavenDetectiveBundle.message("goal.missing", version == null ? entry.name() : entry.name() + " " + version);
    }

    private static @Nls String kind(GoalEntry entry) {
        return switch (entry) {
            case GoalEntry.Phase ignored -> MavenDetectiveBundle.message("goal.kind.phase");
            case GoalEntry.Configuration ignored -> MavenDetectiveBundle.message("goal.kind.configuration");
            case GoalEntry.PluginGoal goal -> MavenDetectiveBundle.message("goal.kind.plugin", goal.origin());
            case GoalEntry.MissingPlugin ignored ->
                    MavenDetectiveBundle.message("goal.kind.missing", KeymapUtil.getKeystrokeText(GoalPanel.RUN));
        };
    }
}
