package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectiveColors;
import io.github.bitshiftdev.mavendetective.idea.ui.Html;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JPanel;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.event.ActionListener;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/** Zeile unter dem Suchfeld: was für den Lauf gilt. Ein Klick stellt es um. */
final class SwitchLine extends JPanel {

    /** Hält die Zeile so hoch wie mit Text. */
    private static final String BLANK = " ";

    private final Map<LaunchSwitch, ActionLink> links = new EnumMap<>(LaunchSwitch.class);

    /** Füllt den Rest der Zeile; viele Profile sind gekürzt, der Tooltip nennt alle. */
    final ActionLink profiles;
    private @Nls String spokenProfiles = "";

    SwitchLine(@NotNull Consumer<LaunchSwitch> flip, @NotNull Runnable chooseProfiles) {
        super(new BorderLayout());
        setOpaque(false);
        JPanel switches = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
        switches.setOpaque(false);
        for (LaunchSwitch s : LaunchSwitch.values()) {
            ActionLink link = new ActionLink(BLANK, (ActionListener) e -> flip.accept(s));
            link.setFocusable(false);
            links.put(s, link);
            switches.add(link);
            switches.add(separator());
        }
        profiles = new ActionLink(BLANK, (ActionListener) e -> chooseProfiles.run());
        profiles.putClientProperty("html.disable", true);
        profiles.setHorizontalAlignment(SwingConstants.LEADING);
        profiles.setFocusable(false);
        profiles.setDropDownLinkIcon();
        add(profiles, BorderLayout.CENTER);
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

    /**
     * @param state {@code null}: noch nicht bekannt, die Zeile ist leer
     * @param none  hat das Projekt keine Profile?
     */
    void show(@Nullable LaunchState state, boolean none) {
        links.forEach((s, link) -> link.setText(state == null ? BLANK : text(s, state)));
        // Ohne Text stünden nur die Trennpunkte da
        getComponent(0).setVisible(state != null);
        profiles.setVisible(state != null);
        if (state != null) {
            profiles.setText(profiles(state, none, id -> id, id -> "!" + id));
            profiles.setToolTipText(Html.esc(profiles.getText()));
            spokenProfiles = profiles(state, none, id -> MavenDetectiveBundle.message("goal.switch.profile.on", id),
                    id -> MavenDetectiveBundle.message("goal.switch.profile.off", id));
        }
    }

    private static @Nls String profiles(LaunchState state, boolean none, UnaryOperator<String> on, UnaryOperator<String> off) {
        if (state.profiles().isEmpty()) {
            return none ? MavenDetectiveBundle.message("goal.switch.profiles.none")
                    : MavenDetectiveBundle.message("goal.switch.profiles.maven");
        }
        List<String> names = new ArrayList<>();
        state.profiles().forEach((id, active) -> names.add((active ? on : off).apply(id)));
        return MavenDetectiveBundle.message("goal.switch.profiles", String.join(", ", names));
    }

    private static @Nls String text(LaunchSwitch of, LaunchState state) {
        return switch (of) {
            case SKIP_TESTS -> state.skipTests() ? MavenDetectiveBundle.message("goal.switch.tests.off")
                    : MavenDetectiveBundle.message("goal.switch.tests.on");
            case OFFLINE -> state.offline() ? MavenDetectiveBundle.message("goal.switch.offline")
                    : MavenDetectiveBundle.message("goal.switch.online");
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
            out.append(link.getText()).append(". ");
        }
        return out.append(spokenProfiles).toString();
    }
}
