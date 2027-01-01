package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.Executor;
import com.intellij.execution.ProgramRunnerUtil;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.executors.DefaultDebugExecutor;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.DataKey;
import com.intellij.openapi.actionSystem.DataSink;
import com.intellij.openapi.actionSystem.UiDataProvider;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.keymap.KeymapUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.CollectionListModel;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.ScrollPaneFactory;
import com.intellij.ui.SimpleListCellRenderer;
import com.intellij.ui.awt.RelativePoint;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.TextComponentEmptyText;
import com.intellij.ui.components.fields.ExtendableTextComponent;
import com.intellij.ui.components.fields.ExtendableTextField;
import com.intellij.ui.components.panels.VerticalLayout;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import com.intellij.util.ui.accessibility.AccessibleAnnouncerUtil;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectiveColors;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.AbstractAction;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.event.DocumentEvent;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.util.List;

/**
 * Inhalt des Popups „Goal ausführen“: Ziel, Suche, Liste und Tasten. Der Fokus bleibt im Suchfeld, alle Tasten wirken dort.
 *
 * <p>Phasen stehen sofort da. Module und Run-Konfigurationen liest der Hintergrund, auch nach jedem Import, der fertig
 * wird, solange das Popup offen ist. Was der Nutzer vorher drückt, gilt, sobald sie da sind.
 */
final class GoalPanel extends JPanel implements UiDataProvider, Disposable {

    static final DataKey<GoalPanel> KEY = DataKey.create("MavenDetective.GoalPanel");

    private static final Logger LOG = Logger.getInstance(GoalPanel.class);

    static final KeyStroke RUN = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0);
    static final KeyStroke DEBUG = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK);
    static final KeyStroke NEXT_TARGET = KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0);
    static final KeyStroke PREVIOUS_TARGET = KeyStroke.getKeyStroke(KeyEvent.VK_TAB, InputEvent.SHIFT_DOWN_MASK);
    static final KeyStroke CLOSE = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0);
    private static final KeyStroke UP = KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0);
    private static final KeyStroke DOWN = KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0);
    private static final KeyStroke PAGE_UP = KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_UP, 0);
    private static final KeyStroke PAGE_DOWN = KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_DOWN, 0);

    private static final String LINK = "link";
    private static final String LABEL = "label";

    private static final int VISIBLE_ROWS = 10;
    private static final int WIDTH = 560;

    /**
     * Was der Hintergrund gelesen hat.
     *
     * @param ide Stand für die Vorschau; gestartet wird mit einem Plan auf dem Stand des Starts
     */
    private record Loaded(@NotNull GoalEntries entries, @NotNull LaunchContext ide, @NotNull List<GoalTarget> targets) {
    }

    /** Ein Start, bevor die Module bekannt waren: der Eintrag, der beim Tastendruck gewählt war. */
    private record Early(@NotNull GoalEntry entry, @NotNull Executor executor) {
    }

    private final Project project;
    private final List<VirtualFile> selection;
    private final Runnable close;
    private final DialogBackground loading = new DialogBackground();
    private final DialogBackground planning = new DialogBackground();

    final ExtendableTextField search = new ExtendableTextField();
    final CollectionListModel<GoalEntries.Hit> hits = new CollectionListModel<>();
    final JBList<GoalEntries.Hit> list = new JBList<>(hits);
    /** Zeigt das Ziel, solange es eine Wahl gibt, sonst steht es in {@link #targetLabel}. */
    final ActionLink targetLink = new ActionLink("", (ActionListener) e -> chooseTarget());
    private final JBLabel targetLabel = new JBLabel();
    private final CardLayout targetCards = new CardLayout();
    private final JPanel targetHolder = new JPanel(targetCards);
    final JTextArea reason = new JTextArea();

    private final GoalTargets targets;
    private GoalEntries entries = IdeMaven.phases();
    /** {@code null}: noch nicht gelesen. */
    private @Nullable LaunchContext ide;
    /** Das Lesen ist gescheitert, und es gibt keinen früheren Stand. */
    private boolean failed;
    /** Ist er gesetzt, ändert nichts mehr etwas daran, als wäre das Popup schon zu. */
    private @Nullable Early early;
    /** Hat der Nutzer die Auswahl in der Liste bewegt? Dann bleibt sie, wenn Einträge dazukommen. */
    private boolean moved;
    private volatile boolean disposed;

    /**
     * @param selection gewählte Dateien und Ordner; sie bestimmen das Modul
     * @param start     Ziel zu Beginn
     * @param close     schließt das Popup
     */
    GoalPanel(@NotNull Project project, @NotNull List<VirtualFile> selection, @NotNull LaunchTarget start, @NotNull Runnable close) {
        super(new BorderLayout());
        this.project = project;
        this.selection = List.copyOf(selection);
        this.close = close;
        this.targets = new GoalTargets(start);
        Disposer.register(this, loading);
        Disposer.register(this, planning);
        setBackground(JBUI.CurrentTheme.Popup.BACKGROUND);
        add(top(), BorderLayout.NORTH);
        add(center(), BorderLayout.CENTER);
        add(bottom(), BorderLayout.SOUTH);
        installKeys();
        refill();
        // Feste Größe: Das Popup springt nicht, wenn die Liste kürzer wird oder ein Grund dazukommt
        setPreferredSize(new Dimension(JBUI.scale(WIDTH), getPreferredSize().height));
        load();
        IdeMaven.onLoading(project, this, started -> {
            if (!started) {
                ApplicationManager.getApplication().invokeLater(this::load, ModalityState.any(), o -> disposed);
            }
        });
    }

    // ---- Aufbau ----------------------------------------------------------------------------

    private JPanel top() {
        JBLabel title = new JBLabel(MavenDetectiveBundle.message("goal.title"));
        title.setFont(JBFont.label().asBold());
        targetLink.setHorizontalAlignment(SwingConstants.RIGHT);
        targetLink.setFocusable(false);
        targetLink.setDropDownLinkIcon();
        targetLabel.setHorizontalAlignment(SwingConstants.RIGHT);
        targetHolder.setOpaque(false);
        targetHolder.add(targetLink, LINK);
        targetHolder.add(targetLabel, LABEL);
        JPanel header = new JPanel(new BorderLayout(JBUI.scale(16), 0));
        header.setOpaque(false);
        header.add(title, BorderLayout.WEST);
        header.add(targetHolder, BorderLayout.CENTER);

        search.addExtension(ExtendableTextComponent.Extension.create(AllIcons.Actions.Search, null, null));
        search.getEmptyText().setText(MavenDetectiveBundle.message("goal.search.empty"));
        // Das Feld hat immer den Fokus, sonst wäre der Hinweis nie zu sehen
        TextComponentEmptyText.setupPlaceholderVisibility(search);
        search.getAccessibleContext().setAccessibleName(MavenDetectiveBundle.message("goal.search.accessible"));
        search.getDocument().addDocumentListener(new DocumentAdapter() {
            @Override
            protected void textChanged(@NotNull DocumentEvent e) {
                moved = false;
                refill();
            }
        });

        JPanel top = new JPanel(new VerticalLayout(JBUI.scale(8)));
        top.setOpaque(false);
        top.setBorder(JBUI.Borders.empty(10, 12, 8, 12));
        top.add(header);
        top.add(search);
        return top;
    }

    private JScrollPane center() {
        list.setFocusable(false);
        list.setVisibleRowCount(VISIBLE_ROWS);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setBackground(JBUI.CurrentTheme.Popup.BACKGROUND);
        list.setCellRenderer(new GoalRenderer());
        list.getAccessibleContext().setAccessibleName(MavenDetectiveBundle.message("goal.list.accessible"));
        list.addListSelectionListener(e -> showState());
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && selectRow(e.getPoint())) {
                    start(DefaultRunExecutor.getRunExecutorInstance());
                }
            }
        });
        return ScrollPaneFactory.createScrollPane(list, true);
    }

    private boolean selectRow(Point at) {
        int row = list.locationToIndex(at);
        Rectangle bounds = row < 0 ? null : list.getCellBounds(row, row);
        if (bounds == null || !bounds.contains(at)) {
            return false;
        }
        moved = true;
        list.setSelectedIndex(row);
        return true;
    }

    private JPanel bottom() {
        reason.setEditable(false);
        reason.setFocusable(false);
        reason.setLineWrap(true);
        reason.setWrapStyleWord(true);
        reason.setFont(JBFont.label());
        reason.setForeground(UIUtil.getLabelForeground());
        reason.setBackground(DetectiveColors.WARNING_BACKGROUND);
        reason.setBorder(JBUI.Borders.empty(6, 12));
        reason.setVisible(false);

        JBLabel keys = new JBLabel(MavenDetectiveBundle.message("goal.keys", text(RUN), text(DEBUG), text(NEXT_TARGET),
                text(PREVIOUS_TARGET), text(UP), text(DOWN), text(CLOSE)));
        keys.setFont(JBFont.small());
        keys.setForeground(DetectiveColors.SECONDARY);
        keys.setBorder(JBUI.Borders.compound(JBUI.Borders.customLineTop(JBUI.CurrentTheme.Popup.separatorColor()),
                JBUI.Borders.empty(6, 12)));

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setOpaque(false);
        bottom.add(reason, BorderLayout.CENTER);
        bottom.add(keys, BorderLayout.SOUTH);
        return bottom;
    }

    private static String text(KeyStroke key) {
        return KeymapUtil.getKeystrokeText(key);
    }

    private void installKeys() {
        // Sonst wechselte Tab den Fokus
        search.setFocusTraversalKeysEnabled(false);
        onKey(RUN, () -> start(DefaultRunExecutor.getRunExecutorInstance()));
        onKey(DEBUG, () -> start(DefaultDebugExecutor.getDebugExecutorInstance()));
        onKey(NEXT_TARGET, () -> switchTarget(true));
        onKey(PREVIOUS_TARGET, () -> switchTarget(false));
        onKey(CLOSE, close);
        onKey(UP, () -> moveSelection(Math.floorMod(list.getSelectedIndex() - 1, Math.max(1, hits.getSize()))));
        onKey(DOWN, () -> moveSelection(Math.floorMod(list.getSelectedIndex() + 1, Math.max(1, hits.getSize()))));
        onKey(PAGE_UP, () -> moveSelection(Math.max(0, list.getSelectedIndex() - VISIBLE_ROWS)));
        onKey(PAGE_DOWN, () -> moveSelection(Math.min(hits.getSize() - 1, list.getSelectedIndex() + VISIBLE_ROWS)));
    }

    private void onKey(KeyStroke key, Runnable action) {
        search.getInputMap().put(key, key);
        search.getActionMap().put(key, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }
        });
    }

    private void moveSelection(int row) {
        if (!hits.isEmpty()) {
            moved = true;
            select(row);
        }
    }

    private void select(int row) {
        list.setSelectedIndex(row);
        list.ensureIndexIsVisible(row);
    }

    // ---- Laden -----------------------------------------------------------------------------

    private void load() {
        loading.run(check -> {
            List<Path> poms = IdeMaven.pomsOf(project, selection);
            check.check();
            LaunchContext context = IdeMaven.launchContext(project, null);
            return new Loaded(IdeMaven.goalEntries(project), context, GoalTarget.of(poms, context));
        }, this::loaded, e -> {
            LOG.error("Maven Detective: Module und Run-Konfigurationen nicht lesbar", e);
            failed = true;
            early = null;
            showState();
        });
    }

    private void loaded(Loaded fresh) {
        entries = fresh.entries();
        ide = fresh.ide();
        failed = false;
        targets.load(fresh.targets());
        refill();
        Early pressed = early;
        early = null;
        if (pressed != null) {
            start(pressed.entry(), pressed.executor());
        }
    }

    /** Liste zum Suchtext; gewählt ist der beste Treffer, außer der Nutzer hat selbst gewählt. */
    private void refill() {
        GoalEntry before = early != null ? early.entry() : moved ? selected() : null;
        String text = search.getText();
        List<GoalEntries.Hit> found = entries.find(text);
        hits.replaceAll(found);
        int row = 0;
        for (int i = 0; i < found.size(); i++) {
            if (found.get(i).entry().equals(before)) {
                row = i;
            }
        }
        list.getEmptyText().setText(ide == null ? "" : MavenDetectiveBundle.message("goal.no.match", text.trim()));
        if (!found.isEmpty()) {
            select(row);
        }
        showState();
    }

    private @Nullable GoalEntry selected() {
        GoalEntries.Hit hit = list.getSelectedValue();
        return hit == null ? null : hit.entry();
    }

    // ---- Ziel ------------------------------------------------------------------------------

    /** Beginnt wieder mit diesem Ziel; der Suchtext bleibt. */
    void restart(@NotNull LaunchTarget start) {
        if (early == null) {
            targets.restart(start);
            showState();
        }
    }

    private void switchTarget(boolean forward) {
        if (!targetApplies() || early != null) {
            return;
        }
        if (forward) {
            targets.next();
        } else {
            targets.previous();
        }
        showState();
    }

    /** Gilt das Ziel für den gewählten Eintrag? */
    private boolean targetApplies() {
        return !(selected() instanceof GoalEntry.Configuration);
    }

    private void chooseTarget() {
        JBPopupFactory.getInstance().createPopupChooserBuilder(options())
                .setRenderer(new SimpleListCellRenderer<GoalTarget>() {
                    @Override
                    public void customize(@NotNull JList<? extends GoalTarget> chooser, GoalTarget target, int index,
                                          boolean selected, boolean hasFocus) {
                        setText(target == null ? "" : target.label());
                    }
                })
                .setSelectedValue(targets.current(), true)
                .setItemChosenCallback(this::choose)
                .createPopup().show(new RelativePoint(targetLink, underTarget()));
    }

    /** Der Link füllt die Kopfzeile, sein Text steht rechts: Die Auswahl gehört unter den Text. */
    private Point underTarget() {
        return new Point(Math.max(0, targetLink.getWidth() - targetLink.getPreferredSize().width), targetLink.getHeight());
    }

    /** Ziele, die der Klick auf {@link #targetLink} zur Wahl stellt. */
    @NotNull List<GoalTarget> options() {
        return targets.options();
    }

    void choose(@NotNull GoalTarget target) {
        targets.select(target);
        showState();
    }

    private @Nls String targetText() {
        if (!targetApplies()) {
            return MavenDetectiveBundle.message("goal.target.saved");
        }
        if (ide == null && !failed) {
            return MavenDetectiveBundle.message("goal.target.loading");
        }
        GoalTarget target = targets.current();
        if (target != null) {
            return MavenDetectiveBundle.message("goal.target", target.label());
        }
        return targets.needsChoice() ? MavenDetectiveBundle.message("goal.target.choose") : MavenDetectiveBundle.message("goal.target.none");
    }

    // ---- Anzeige ---------------------------------------------------------------------------

    private void showState() {
        showState(whyNot());
    }

    private void showState(@Nls @Nullable String why) {
        String target = targetText();
        boolean choice = targetApplies() && targets.options().size() > 1;
        targetLink.setText(target);
        targetLink.setToolTipText(target);
        targetLabel.setText(target);
        targetLabel.setToolTipText(target);
        targetCards.show(targetHolder, choice ? LINK : LABEL);
        reason.setText(why == null ? "" : why);
        boolean resized = reason.isVisible() != (why != null);
        reason.setVisible(why != null);
        revalidate();
        repaint();
        if (resized) {
            // Der Grund nimmt der Liste Platz weg, die Auswahl soll trotzdem zu sehen sein
            validate();
            list.ensureIndexIsVisible(list.getSelectedIndex());
        }
        announce(target, why);
    }

    /** Der Fokus bleibt im Suchfeld: Was sonst im Popup gilt, erfährt ein Screenreader nur von dort. */
    private void announce(String target, @Nullable String why) {
        GoalEntries.Hit hit = list.getSelectedValue();
        String what = hit == null ? list.getEmptyText().getText() : GoalRenderer.spoken(hit.entry());
        String text = what + ". " + target + (why == null ? "" : ". " + why);
        if (!text.equals(search.getAccessibleContext().getAccessibleDescription())) {
            search.getAccessibleContext().setAccessibleDescription(text);
            if (isShowing() && AccessibleAnnouncerUtil.isAnnouncingAvailable()) {
                AccessibleAnnouncerUtil.announce(search, text, true);
            }
        }
    }

    /** Warum sich der gewählte Eintrag jetzt nicht starten lässt; {@code null}: er lässt sich, oder es ist noch nicht bekannt. */
    private @Nls @Nullable String whyNot() {
        if (!(selected() instanceof GoalEntry.Phase phase)) {
            return null;
        }
        if (ide == null) {
            return failed ? MavenDetectiveBundle.message("launch.reason.not.loaded") : null;
        }
        if (targets.needsChoice()) {
            return MavenDetectiveBundle.message("goal.reason.choose", text(NEXT_TARGET));
        }
        return LaunchPlanner.plan(request(phase), ide) instanceof LaunchPlan.Blocked blocked ? blocked.reason() : null;
    }

    // ---- Start -----------------------------------------------------------------------------

    private void start(Executor executor) {
        GoalEntry entry = selected();
        if (entry == null) {
            return;
        }
        if (ide != null) {
            start(entry, executor);
        } else if (!failed && early == null) {
            early = new Early(entry, executor);
        }
    }

    private void start(GoalEntry entry, Executor executor) {
        if (planning.isRunning()) {
            return;
        }
        if (entry instanceof GoalEntry.Configuration configuration) {
            RunnerAndConfigurationSettings settings = IdeMaven.savedConfiguration(project, configuration);
            if (settings == null) {
                showState(MavenDetectiveBundle.message("goal.reason.gone"));
            } else {
                // Der Start der Plattform: eigener Ordner, eigene Einstellungen, „Before launch“
                closeAndThen(() -> ProgramRunnerUtil.executeConfiguration(settings, executor));
            }
        } else if (entry instanceof GoalEntry.Phase phase && !targets.needsChoice()) {
            LaunchRequest request = request(phase);
            planning.run(check -> MavenLauncher.plan(project, request, null), plan -> {
                if (plan instanceof LaunchPlan.Ready ready) {
                    closeAndThen(() -> MavenLauncher.start(project, ready, executor));
                } else if (plan instanceof LaunchPlan.Blocked blocked) {
                    showState(blocked.reason());
                }
            }, e -> LOG.error("Maven Detective: Startplan gescheitert", e));
        }
    }

    private LaunchRequest request(GoalEntry.Phase phase) {
        GoalTarget target = targets.current();
        return target == null ? new LaunchRequest(List.of(phase.name()), LaunchTarget.MODULE, List.of())
                : new LaunchRequest(List.of(phase.name()), target.target(), target.poms());
    }

    /** Der Start speichert Dokumente und fragt vielleicht nach; beides geht erst, wenn das Popup weg ist. */
    private void closeAndThen(Runnable start) {
        close.run();
        ApplicationManager.getApplication().invokeLater(start, ModalityState.nonModal(), project.getDisposed());
    }

    @Override
    public void uiDataSnapshot(@NotNull DataSink sink) {
        sink.set(KEY, this);
    }

    @Override
    public void dispose() {
        disposed = true;
    }
}
