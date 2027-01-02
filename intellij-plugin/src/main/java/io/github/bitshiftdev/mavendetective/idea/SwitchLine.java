package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectiveColors;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.event.ActionListener;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Consumer;

/** Zeile unter dem Suchfeld: was für den Lauf gilt. Ein Klick stellt es um. */
final class SwitchLine extends JPanel {

    /** Hält die Zeile so hoch wie mit Text. */
    private static final String BLANK = " ";

    private final Map<LaunchSwitch, ActionLink> links = new EnumMap<>(LaunchSwitch.class);

    SwitchLine(@NotNull Consumer<LaunchSwitch> flip) {
        super(new BorderLayout());
        setOpaque(false);
        JPanel switches = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
        switches.setOpaque(false);
        for (LaunchSwitch s : LaunchSwitch.values()) {
            ActionLink link = new ActionLink(BLANK, (ActionListener) e -> flip.accept(s));
            link.setFocusable(false);
            links.put(s, link);
            if (switches.getComponentCount() > 0) {
                switches.add(separator());
            }
            switches.add(link);
        }
        add(switches, BorderLayout.WEST);
    }

    private static JBLabel separator() {
        JBLabel dot = new JBLabel("·");
        dot.setForeground(DetectiveColors.SECONDARY);
        dot.setBorder(JBUI.Borders.empty(0, 6));
        return dot;
    }

    @NotNull ActionLink link(@NotNull LaunchSwitch of) {
        return links.get(of);
    }

    /** @param state {@code null}: noch nicht bekannt, die Zeile ist leer */
    void show(@Nullable LaunchState state) {
        links.forEach((s, link) -> link.setText(state == null ? BLANK : text(s, state)));
        // Ohne Text stünden nur die Trennpunkte da
        getComponent(0).setVisible(state != null);
    }

    private static @Nls String text(LaunchSwitch of, LaunchState state) {
        return switch (of) {
            case SKIP_TESTS -> state.skipTests() ? MavenDetectiveBundle.message("goal.switch.tests.off") : MavenDetectiveBundle.message("goal.switch.tests.on");
            case OFFLINE -> state.offline() ? MavenDetectiveBundle.message("goal.switch.offline") : MavenDetectiveBundle.message("goal.switch.online");
            case UPDATE_SNAPSHOTS -> switch (state.snapshots()) {
                case NORMAL -> MavenDetectiveBundle.message("goal.switch.snapshots.normal");
                case UPDATE -> MavenDetectiveBundle.message("goal.switch.snapshots.update");
                case NEVER -> MavenDetectiveBundle.message("goal.switch.snapshots.never");
            };
        };
    }

    /** Für einen Screenreader; {@code null}: Es ist noch nichts bekannt. */
    @Nls @Nullable String spoken() {
        StringBuilder out = new StringBuilder();
        for (ActionLink link : links.values()) {
            if (BLANK.equals(link.getText())) {
                return null;
            }
            out.append(out.isEmpty() ? "" : ". ").append(link.getText());
        }
        return out.toString();
    }
}
