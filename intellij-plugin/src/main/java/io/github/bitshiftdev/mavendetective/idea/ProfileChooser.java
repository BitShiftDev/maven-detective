package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.keymap.KeymapUtil;
import com.intellij.ui.CollectionListModel;
import com.intellij.ui.ListSpeedSearch;
import com.intellij.ui.ScrollPaneFactory;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.util.ui.EmptyIcon;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import com.intellij.util.ui.accessibility.AccessibleAnnouncerUtil;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectiveColors;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;

import javax.swing.AbstractAction;
import javax.swing.Icon;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

/** Auswahl der Profile für einen Lauf. Jede Zeile nennt den Zustand; was der Nutzer umstellt, gilt sofort. */
final class ProfileChooser extends JPanel {

    static final KeyStroke CHANGE = KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0);
    static final KeyStroke DONE = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0);
    private static final KeyStroke CLOSE = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0);

    private static final int VISIBLE_ROWS = 10;
    private static final int MIN_WIDTH = 280;
    private static final int MAX_WIDTH = 480;
    private static final int EMPTY_HEIGHT = 72;

    final JBList<String> list;
    private final Function<String, ProfileState> state;
    private final BiConsumer<String, ProfileState> choose;

    /**
     * @param state  was für ein Profil gerade gilt
     * @param choose stellt es um
     * @param close  schließt die Auswahl
     */
    ProfileChooser(@NotNull List<String> profiles, @NotNull Function<String, ProfileState> state,
                   @NotNull BiConsumer<String, ProfileState> choose, @NotNull Runnable close) {
        super(new BorderLayout());
        this.state = state;
        this.choose = choose;
        this.list = new JBList<>(new CollectionListModel<>(profiles)) {
            /** Auch während der Suche stellt die Leertaste um; sonst suchte sie nach einem Leerzeichen. */
            @Override
            protected void processKeyEvent(KeyEvent e) {
                if (e.getKeyCode() != KeyEvent.VK_SPACE && e.getKeyChar() != ' ') {
                    super.processKeyEvent(e);
                    return;
                }
                SwingUtilities.processKeyBindings(e);
                e.consume();
            }

            /** Ein langer Name wird gekürzt; sonst schöbe er den Zustand aller Zeilen aus dem Bild. */
            @Override
            public boolean getScrollableTracksViewportWidth() {
                return true;
            }
        };
        setBackground(JBUI.CurrentTheme.Popup.BACKGROUND);
        list.setBackground(JBUI.CurrentTheme.Popup.BACKGROUND);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.getEmptyText().setText(MavenDetectiveBundle.message("goal.profiles.empty"));
        list.getAccessibleContext().setAccessibleName(MavenDetectiveBundle.message("goal.profiles.accessible"));
        list.setCellRenderer(new Row());
        list.setVisibleRowCount(Math.max(1, Math.min(VISIBLE_ROWS, profiles.size())));
        list.setSelectedIndex(0);
        ListSpeedSearch.installOn(list);
        onKey(CHANGE, this::change);
        for (KeyStroke key : List.of(DONE, CLOSE, GoalPanel.PROFILES)) {
            onKey(key, close);
        }
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int row = list.locationToIndex(e.getPoint());
                Rectangle bounds = row < 0 ? null : list.getCellBounds(row, row);
                if (e.getButton() == MouseEvent.BUTTON1 && bounds != null && bounds.contains(e.getPoint())) {
                    list.setSelectedIndex(row);
                    change();
                }
            }
        });
        JScrollPane scroll = ScrollPaneFactory.createScrollPane(list, true);
        Dimension size = scroll.getPreferredSize();
        int width = Math.max(JBUI.scale(MIN_WIDTH), Math.min(JBUI.scale(MAX_WIDTH), size.width));
        scroll.setPreferredSize(new Dimension(width, profiles.isEmpty() ? JBUI.scale(EMPTY_HEIGHT) : size.height));
        add(scroll, BorderLayout.CENTER);
        add(keys(profiles.isEmpty()), BorderLayout.SOUTH);
    }

    private static JBLabel keys(boolean empty) {
        String done = KeymapUtil.getKeystrokeText(DONE);
        JBLabel keys = new JBLabel(empty ? MavenDetectiveBundle.message("goal.profiles.keys.empty", done)
                : MavenDetectiveBundle.message("goal.profiles.keys", KeymapUtil.getKeystrokeText(CHANGE), done));
        keys.setFont(JBFont.small());
        keys.setForeground(DetectiveColors.SECONDARY);
        keys.setBorder(JBUI.Borders.compound(JBUI.Borders.customLineTop(JBUI.CurrentTheme.Popup.separatorColor()), JBUI.Borders.empty(6, 12)));
        return keys;
    }

    private void onKey(KeyStroke key, Runnable action) {
        list.getInputMap().put(key, key);
        list.getActionMap().put(key, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }
        });
    }

    /** Maven entscheidet → an → aus. */
    private void change() {
        String profile = list.getSelectedValue();
        if (profile == null) {
            return;
        }
        choose.accept(profile, switch (state.apply(profile)) {
            case MAVEN -> ProfileState.ON;
            case ON -> ProfileState.OFF;
            case OFF -> ProfileState.MAVEN;
        });
        list.repaint();
        if (list.isShowing() && AccessibleAnnouncerUtil.isAnnouncingAvailable()) {
            AccessibleAnnouncerUtil.announce(list, spoken(profile), true);
        }
    }

    /** So liest ein Screenreader die Zeile vor. */
    @Nls @NotNull String spoken(@NotNull String profile) {
        return profile + ", " + text(state.apply(profile));
    }

    private static @Nls String text(ProfileState state) {
        return switch (state) {
            case ON -> MavenDetectiveBundle.message("goal.profiles.on");
            case OFF -> MavenDetectiveBundle.message("goal.profiles.off");
            case MAVEN -> MavenDetectiveBundle.message("goal.profiles.maven");
        };
    }

    private final class Row extends JPanel implements ListCellRenderer<String> {

        private static final Icon EMPTY = EmptyIcon.create(AllIcons.Actions.Checked);

        private final JBLabel name = new JBLabel();
        private final JBLabel kind = new JBLabel();

        Row() {
            super(new BorderLayout(JBUI.scale(16), 0));
            setBorder(JBUI.Borders.empty(3, 12));
            name.putClientProperty("html.disable", true);
            add(name, BorderLayout.CENTER);
            add(kind, BorderLayout.EAST);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends String> rows, String profile, int index, boolean selected, boolean focused) {
            ProfileState now = state.apply(profile);
            Color foreground = UIUtil.getListForeground(selected, true);
            setBackground(selected ? UIUtil.getListSelectionBackground(true) : rows.getBackground());
            name.setText(profile);
            name.setForeground(foreground);
            name.setIcon(switch (now) {
                case ON -> AllIcons.Actions.Checked;
                case OFF -> AllIcons.Actions.Cancel;
                case MAVEN -> EMPTY;
            });
            kind.setText(text(now));
            kind.setForeground(selected ? foreground : DetectiveColors.SECONDARY);
            getAccessibleContext().setAccessibleName(spoken(profile));
            return this;
        }
    }
}
