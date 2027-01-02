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
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.keymap.KeymapUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.ui.popup.JBPopupListener;
import com.intellij.openapi.ui.popup.LightweightWindowEvent;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.IdeFocusManager;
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
import javax.swing.Action;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultEditorKit;
import javax.swing.text.DocumentFilter;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Inhalt des Popups „Goal ausführen“: Ziel, Suche, Liste und Tasten. Der Fokus bleibt im Suchfeld, alle Tasten wirken dort.
 *
 * <p>Phasen stehen sofort da. Module, Plugins und Run-Konfigurationen liest der Hintergrund, auch nach jedem Import, der fertig
 * wird, solange das Popup offen ist. Was der Nutzer vorher drückt, gilt, sobald sie da sind.
 *
 * <p>Alles, woran ein Plan hängt, ändert sich nur auf dem EDT und mit {@link #showState()} danach: Der Plan beim Start ist
 * deshalb der, den das Popup zeigt.
 */
final class GoalPanel extends JPanel implements UiDataProvider, Disposable {

    static final DataKey<GoalPanel> KEY = DataKey.create("MavenDetective.GoalPanel");

    private static final Logger LOG = Logger.getInstance(GoalPanel.class);

    static final KeyStroke RUN = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0);
    static final KeyStroke DEBUG = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK);
    static final KeyStroke NEXT_TARGET = KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0);
    static final KeyStroke PREVIOUS_TARGET = KeyStroke.getKeyStroke(KeyEvent.VK_TAB, InputEvent.SHIFT_DOWN_MASK);
    /** Schreibt kein Zeichen, Alt täte es auf macOS. */
    private static final int COMMAND = SystemInfo.isMac ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK;
    /** Wie das Lesezeichen im Browser. */
    static final KeyStroke FAVOURITE = KeyStroke.getKeyStroke(KeyEvent.VK_D, COMMAND);
    static final Map<LaunchSwitch, KeyStroke> SWITCHES = Map.of(
            LaunchSwitch.SKIP_TESTS, KeyStroke.getKeyStroke(KeyEvent.VK_T, COMMAND),
            LaunchSwitch.OFFLINE, KeyStroke.getKeyStroke(KeyEvent.VK_O, COMMAND),
            LaunchSwitch.UPDATE_SNAPSHOTS, KeyStroke.getKeyStroke(KeyEvent.VK_U, COMMAND));
    static final KeyStroke PROFILES = KeyStroke.getKeyStroke(KeyEvent.VK_P, COMMAND);
    static final KeyStroke CLOSE = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0);
    /** Nur am Ende des Textes, sonst bewegt sie wie immer die Einfügemarke. */
    static final KeyStroke ACCEPT = KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0);
    private static final KeyStroke ACCEPT_KEYPAD = KeyStroke.getKeyStroke(KeyEvent.VK_KP_RIGHT, 0);
    private static final KeyStroke UP = KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0);
    private static final KeyStroke DOWN = KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0);
    private static final KeyStroke PAGE_UP = KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_UP, 0);
    private static final KeyStroke PAGE_DOWN = KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_DOWN, 0);

    private static final String LINK = "link";
    private static final String LABEL = "label";

    private static final int VISIBLE_ROWS = 10;
    private static final int WIDTH = 600;

    /** Ein Start, bevor alles gelesen war: der Eintrag, der beim Tastendruck gewählt war. */
    private record Early(@NotNull GoalEntry entry, @NotNull Executor executor) {
    }

    private final Project project;
    private final List<VirtualFile> selection;
    private final MavenLauncher.@Nullable Caret caret;
    private final Runnable close;
    private final DialogBackground loading = new DialogBackground();
    private final DialogBackground readingClass = new DialogBackground();
    private final DialogBackground downloading = new DialogBackground();

    final ExtendableTextField search = new ExtendableTextField();
    final CollectionListModel<GoalEntries.Hit> hits = new CollectionListModel<>();
    final JBList<GoalEntries.Hit> list = new JBList<>(hits) {
        /** Zur Seite rollt sie nie: Einen langen Befehl kürzt der {@link GoalRenderer}. */
        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        /** Ein Klick, der eine Auswahl über der Liste schließt, startet nicht auch noch die Zeile darunter. */
        @Override
        protected void processMouseEvent(MouseEvent e) {
            if (e.getID() == MouseEvent.MOUSE_PRESSED) {
                closesChooser = choosing;
            }
            if (!closesChooser) {
                super.processMouseEvent(e);
            }
        }
    };
    /** Zeigt das Ziel, solange es eine Wahl gibt, sonst steht es in {@link #targetLabel}. */
    final ActionLink targetLink = new ActionLink("", (ActionListener) e -> chooseTarget());
    private final JBLabel targetLabel = new JBLabel();
    private final CardLayout targetCards = new CardLayout();
    private final JPanel targetHolder = new JPanel(targetCards);
    final SwitchLine switches = new SwitchLine(this::flip, this::chooseProfiles);
    final JTextArea reason = new JTextArea();
    final JPanel notice = new JPanel(new BorderLayout(JBUI.scale(12), 0));
    final LaunchPreview preview = new LaunchPreview();
    /** Zeigt entweder {@link #preview} oder {@link #notice}. */
    private final JPanel state = new JPanel(new VerticalLayout(0));
    /** Bricht den Download ab; nur währenddessen zu sehen. */
    final ActionLink cancelLink = new ActionLink(MavenDetectiveBundle.message("goal.download.cancel"),
            (ActionListener) e -> cancelDownload());

    /** Ist eine Auswahl offen, oder schließt sie das Ereignis, das gerade läuft? */
    private boolean choosing;
    /** Hat der letzte Mausdruck eine Auswahl geschlossen? */
    private boolean closesChooser;

    private final GoalTargets targets;
    private final ChoiceEditor choice = new ChoiceEditor();
    private final GoalMemory memory;
    private final GoalResults results;
    private final ProjectPaths paths;
    /** Module des gewählten Ziels; {@code null}: noch nicht bekannt. */
    private @Nullable GoalRun.Scope scope;
    private GoalEntries entries;
    private GoalSearch rows;
    /** Was die gespeicherten Run-Konfigurationen starten, Schlüssel ist ihre Kennung. */
    private final Map<String, ShownRun> configurations = new HashMap<>();
    /** Klasse an der Einfügemarke; {@code null}: keine, oder noch hat kein Befehl danach gefragt. */
    private @Nullable EditorClass editorClass;
    private boolean classRead;
    /** {@code null}: noch nicht gelesen. */
    private @Nullable GoalSelection loaded;
    /** Das Lesen ist gescheitert, und es gibt keinen früheren Stand. */
    private boolean failed;
    /** Ist er gesetzt, ändert nichts mehr etwas daran, als wäre das Popup schon zu. */
    private @Nullable Early early;
    /** Hat der Nutzer die Auswahl in der Liste bewegt? Dann bleibt sie, wenn Einträge dazukommen. */
    private boolean moved;
    /** Wird gerade geladen oder ließ sich nicht laden; {@code null}: keines von beiden. */
    private @Nullable PluginId download;
    /** Warum es sich nicht laden ließ; {@code null}: lädt noch. */
    private @Nls @Nullable String downloadError;
    private volatile boolean disposed;

    /**
     * @param selection gewählte Dateien und Ordner; sie bestimmen das Modul
     * @param caret     offene Datei für Platzhalter wie {@code $class$}; {@code null}: keine
     * @param start     Ziel zu Beginn
     * @param close     schließt das Popup
     */
    GoalPanel(@NotNull Project project, @NotNull List<VirtualFile> selection, MavenLauncher.@Nullable Caret caret,
              @NotNull LaunchTarget start, @NotNull Runnable close) {
        super(new BorderLayout());
        this.project = project;
        this.selection = List.copyOf(selection);
        this.caret = caret;
        this.classRead = caret == null;
        this.close = close;
        this.targets = new GoalTargets(start);
        this.memory = ProjectGoals.of(project);
        this.results = ProjectGoals.results(project);
        this.paths = ProjectGoals.paths(project);
        Disposer.register(this, loading);
        Disposer.register(this, readingClass);
        Disposer.register(this, downloading);
        setBackground(JBUI.CurrentTheme.Popup.BACKGROUND);
        add(top(), BorderLayout.NORTH);
        add(center(), BorderLayout.CENTER);
        add(bottom(), BorderLayout.SOUTH);
        installKeys();
        update();
        // Feste Größe: Das Popup springt nicht, wenn die Liste kürzer wird oder ein Grund dazukommt
        setPreferredSize(new Dimension(JBUI.scale(WIDTH), getPreferredSize().height));
        load();
        IdeMaven.onLoading(project, this, started -> {
            if (!started) {
                ApplicationManager.getApplication().invokeLater(this::load, ModalityState.any(), o -> disposed);
            }
        });
        BuildDoctorService.getInstance(project).addListener(new BuildDoctorService.Listener() {
            @Override
            public void resultChanged(BuildDoctorService.Result result) {
            }

            /** Auch ein Lauf von vorhin kann enden, solange das Popup offen ist. */
            @Override
            public void runningChanged() {
                list.repaint();
                announce(targetLink.getText(), notice.isVisible() ? reason.getText() : null);
            }
        }, this);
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
        joinPastedLines();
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
        top.add(switches);
        return top;
    }

    /**
     * Ein Textfeld macht aus Zeilenumbrüchen nur Leerzeichen; der {@code \} davor bliebe mitten im Befehl stehen. Fügt eine
     * Aktion der IDE ein, sind es hier schon Leerzeichen, und nur die Zwischenablage weiß noch, wo eine Zeile endete.
     */
    private void joinPastedLines() {
        ((AbstractDocument) search.getDocument()).setDocumentFilter(new DocumentFilter() {
            @Override
            public void insertString(FilterBypass bypass, int offset, String text, AttributeSet attributes) throws BadLocationException {
                super.insertString(bypass, offset, text == null ? null : oneLine(text), attributes);
            }

            @Override
            public void replace(FilterBypass bypass, int offset, int length, String text,
                                AttributeSet attributes) throws BadLocationException {
                super.replace(bypass, offset, length, text == null ? null : oneLine(text), attributes);
            }
        });
    }

    private static String oneLine(String text) {
        boolean pasted = text.length() > 1 && text.indexOf('\\') >= 0;
        String copied = !pasted ? null : CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor);
        return TypedCommand.oneLine(copied != null && TypedCommand.isSameInOneLine(copied, text) ? copied : text);
    }

    private JScrollPane center() {
        list.setFocusable(false);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setBackground(JBUI.CurrentTheme.Popup.BACKGROUND);
        GoalRenderer renderer = new GoalRenderer(this::lastResult);
        list.setCellRenderer(renderer);
        // Sonst mäße die Liste bei jedem Tastendruck alle Zeilen; so breit wie das Popup sind sie ohnehin
        list.setFixedCellHeight(renderer.rowHeight());
        list.setFixedCellWidth(1);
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
        JScrollPane scroll = ScrollPaneFactory.createScrollPane(list, true);
        // Die Liste wünscht sich sonst weniger Platz, solange sie weniger Einträge hat, und die meisten kommen erst noch
        scroll.setPreferredSize(new Dimension(JBUI.scale(WIDTH), VISIBLE_ROWS * list.getFixedCellHeight()));
        return scroll;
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
        reason.setOpaque(false);
        cancelLink.setFocusable(false);
        cancelLink.setVisible(false);
        notice.setBackground(DetectiveColors.WARNING_BACKGROUND);
        notice.setBorder(JBUI.Borders.empty(6, 12));
        notice.add(reason, BorderLayout.CENTER);
        notice.add(cancelLink, BorderLayout.EAST);
        notice.setVisible(false);

        JPanel keys = new JPanel(new VerticalLayout(JBUI.scale(2)));
        keys.setOpaque(false);
        keys.add(keys(MavenDetectiveBundle.message("goal.keys", text(RUN), text(DEBUG), text(NEXT_TARGET), text(FAVOURITE))));
        keys.add(keys(MavenDetectiveBundle.message("goal.keys.switches", text(SWITCHES.get(LaunchSwitch.SKIP_TESTS)),
                text(SWITCHES.get(LaunchSwitch.OFFLINE)), text(SWITCHES.get(LaunchSwitch.UPDATE_SNAPSHOTS)),
                text(PROFILES))));
        keys.setBorder(JBUI.Borders.compound(JBUI.Borders.customLineTop(JBUI.CurrentTheme.Popup.separatorColor()),
                JBUI.Borders.empty(6, 12)));

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setOpaque(false);
        state.setOpaque(false);
        state.add(preview);
        state.add(notice);
        bottom.add(state, BorderLayout.CENTER);
        bottom.add(keys, BorderLayout.SOUTH);
        return bottom;
    }

    private static JBLabel keys(@Nls String text) {
        JBLabel line = new JBLabel(text);
        line.setFont(JBFont.small());
        line.setForeground(DetectiveColors.SECONDARY);
        return line;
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
        onKey(FAVOURITE, this::toggleFavourite);
        SWITCHES.forEach((s, key) -> onKey(key, () -> flip(s)));
        onKey(PROFILES, this::chooseProfiles);
        onKey(CLOSE, () -> {
            if (isDownloading()) {
                cancelDownload();
            } else {
                close.run();
            }
        });
        for (KeyStroke key : List.of(ACCEPT, ACCEPT_KEYPAD)) {
            Action forward = search.getActionMap().get(DefaultEditorKit.forwardAction);
            onKey(key, () -> {
                if (!accept()) {
                    forward.actionPerformed(new ActionEvent(search, ActionEvent.ACTION_PERFORMED, DefaultEditorKit.forwardAction));
                }
            });
        }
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

    /**
     * Schreibt den gewählten Eintrag ins Suchfeld, damit man weitertippen kann.
     *
     * @return {@code false}: Die Einfügemarke steht nicht am Ende, oder der Eintrag ist kein Befehl
     */
    private boolean accept() {
        boolean atEnd = search.getSelectionStart() == search.getDocument().getLength();
        String text = atEnd && early == null ? acceptable(selected()) : null;
        if (text == null) {
            return false;
        }
        if (!text.equals(search.getText())) {
            search.setText(text);
        }
        return true;
    }

    /** {@code null}: Eine Run-Konfiguration und ein Plugin, das nicht geladen ist, sind kein Befehl. */
    private static @Nullable String acceptable(@Nullable GoalEntry entry) {
        if (entry instanceof GoalEntry.Command command) {
            String text = command.command().text();
            String option = new MavenArguments(command.command().arguments()).optionWithoutValue();
            // Danach kommt der Wert: „-pl “, aber „-Dname=…“
            return option == null || option.equals(MavenOption.DEFINE.flag()) ? text : text + " ";
        }
        return entry instanceof GoalEntry.Phase || entry instanceof GoalEntry.PluginGoal || entry instanceof GoalEntry.Unavailable
                ? entry.name() : null;
    }

    /** Der Eintrag wechselt vielleicht den Platz; gewählt bleibt er, oder was jetzt an seiner Stelle steht. */
    private void toggleFavourite() {
        GoalEntry entry = selected();
        SavedGoal saved = entry == null ? null : entry.saved();
        if (saved == null || early != null) {
            return;
        }
        int row = list.getSelectedIndex();
        memory.toggleFavourite(saved);
        moved = true;
        update();
        if (indexOf(hits.getItems(), entry) < 0 && !hits.isEmpty()) {
            select(Math.min(row, hits.getSize() - 1));
        }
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

    /** Sind Module, Plugins und Run-Konfigurationen gelesen, oder ist das gescheitert? */
    boolean isLoaded() {
        return loaded != null || failed;
    }

    private void load() {
        loading.run(check -> GoalSelection.load(project, selection, check), this::loaded, e -> {
            LOG.error("Maven Detective: Module, Plugins und Run-Konfigurationen nicht lesbar", e);
            failed = true;
            early = null;
            showState();
        });
    }

    private void loaded(GoalSelection fresh) {
        loaded = fresh;
        configurations.clear();
        configurations.putAll(fresh.runs());
        failed = false;
        targets.load(fresh.targets());
        update();
        GoalEntry flipped = early == null ? selected() : early.entry();
        choice.flipEarly(c -> launchState(fresh, flipped, c));
        showState();
        startEarly();
    }

    /** Holt einen Start nach, wenn jetzt alles gelesen ist. */
    private void startEarly() {
        Early pressed = early;
        if (pressed == null) {
            return;
        }
        SavedGoal saved = pressed.entry().saved();
        List<GoalEntry> now = saved == null ? List.of() : entries.current(saved);
        GoalEntry entry = now.isEmpty() ? pressed.entry() : now.get(0);
        if (isReady(entry)) {
            early = null;
            start(entry, pressed.executor());
        }
    }

    private boolean isReady(GoalEntry entry) {
        return loaded != null && (classRead || !needsClass(entry));
    }

    private static boolean needsClass(GoalEntry entry) {
        return entry instanceof GoalEntry.Command command && LaunchPlaceholders.needEditor(command.command().arguments());
    }

    /** Liest die Klasse erst, wenn ein gewählter Befehl nach ihr fragt: Die meisten tun es nicht, und es dauert. */
    private void readClass() {
        MavenLauncher.Caret at = caret;
        if (at != null && !readingClass.isRunning()) {
            readingClass.run(check -> EditorClasses.read(project, at.file(), at.offset()), this::classRead, e -> {
                LOG.error("Maven Detective: Klasse an der Einfügemarke nicht lesbar", e);
                classRead(null);
            });
        }
    }

    private void classRead(@Nullable EditorClass read) {
        editorClass = read;
        classRead = true;
        showState();
        startEarly();
    }

    /** Sammelt die Einträge neu. Auch das Ziel zählt: Ohne Modul wählt es den Build, und damit dessen Plugins. */
    private void update() {
        GoalEntries.Available available = loaded == null ? IdeMaven.goals(null, null, List.of()) : loaded.available(targets.current());
        entries = new GoalEntries(available, memory.lists());
        rows = new GoalSearch(available, entries, loaded != null);
        GoalTarget target = targets.current();
        scope = loaded == null || target == null ? null : paths.scope(target, loaded.ide());
        refill();
    }

    /** Wofür das Ergebnis dieses Eintrags gilt; {@code null}: Das Projekt merkt es sich nicht, oder das Ziel fehlt noch. */
    private @Nullable GoalRun goalRun(GoalEntry entry) {
        SavedGoal saved = entry.saved();
        if (saved == null) {
            return null;
        }
        if (entry instanceof GoalEntry.Configuration) {
            return GoalRun.configuration(saved);
        }
        return scope == null ? null : new GoalRun(saved, scope);
    }

    /** Wie der Eintrag für das gewählte Ziel zuletzt ausging; {@code null}: nicht bekannt. */
    @Nullable GoalResults.Result lastResult(@NotNull GoalEntry entry) {
        GoalRun run = goalRun(entry);
        return run == null ? null : results.of(run);
    }

    /** Liste zum Suchtext; gewählt ist der beste Treffer, außer der Nutzer hat selbst gewählt. */
    private void refill() {
        GoalEntry before = early != null ? early.entry() : moved ? selected() : null;
        String text = search.getText();
        List<GoalEntries.Hit> found = rows.find(text);
        hits.replaceAll(found);
        int row = Math.max(0, indexOf(found, before));
        list.getEmptyText().setText(loaded == null ? "" : MavenDetectiveBundle.message("goal.no.match", text.trim()));
        if (!found.isEmpty()) {
            select(row);
        }
        showState();
    }

    /** Derselbe Eintrag, sonst ein gleichbedeutender: Ein gemerktes Plugin-Goal bekommt seine Version erst mit den Modulen. */
    private static int indexOf(List<GoalEntries.Hit> found, @Nullable GoalEntry wanted) {
        int similar = -1;
        for (int i = 0; wanted != null && i < found.size(); i++) {
            GoalEntry entry = found.get(i).entry();
            if (entry.equals(wanted)) {
                return i;
            }
            if (similar < 0 && entry.saved() != null && wanted.saved() != null && entry.saved().sameAs(wanted.saved())) {
                similar = i;
            }
        }
        return similar;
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
            update();
        }
    }

    private void switchTarget(boolean forward) {
        if (early != null) {
            return;
        }
        if (forward) {
            targets.next();
        } else {
            targets.previous();
        }
        update();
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
                .addListener(new Choosing())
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
        update();
    }

    private @Nls String targetText() {
        GoalTarget target = targets.current();
        if (selected() instanceof GoalEntry.Configuration) {
            // Die Taste für das Ziel wirkt auch hier, für den nächsten Eintrag: Oft ist sie vor dem Suchtext gedrückt
            return target == null ? MavenDetectiveBundle.message("goal.target.saved")
                    : MavenDetectiveBundle.message("goal.target.saved.not.for", target.label());
        }
        if (loaded == null && !failed) {
            return MavenDetectiveBundle.message("goal.target.loading");
        }
        if (target != null) {
            return MavenDetectiveBundle.message("goal.target", target.label());
        }
        return targets.needsChoice() ? MavenDetectiveBundle.message("goal.target.choose") : MavenDetectiveBundle.message("goal.target.none");
    }

    // ---- Schalter --------------------------------------------------------------------------

    private void flip(LaunchSwitch pressed) {
        GoalSelection on = loaded;
        if (early != null) {
            return;
        }
        if (on == null) {
            choice.flipLater(pressed);
        } else {
            choice.flip(pressed, c -> launchState(on, selected(), c));
            showState();
        }
    }

    /** Was für diesen Eintrag gilt. Bei einer Run-Konfiguration ist es das, was ein Eintrag ohne eigene Schalter bekäme. */
    private LaunchState launchState(GoalSelection on, @Nullable GoalEntry entry, LaunchChoice with) {
        List<String> command = entry instanceof GoalEntry.Command typed ? typed.command().arguments() : List.of();
        return on.state(command, targets.current(), with);
    }

    /** Nach dem Schließen hat wieder das Suchfeld den Fokus. Solange noch geladen wird, geschieht nichts: Es gäbe nichts zu wählen. */
    private void chooseProfiles() {
        GoalSelection on = loaded;
        if (on == null || early != null) {
            return;
        }
        GoalEntry entry = selected();
        JBPopup[] self = {null};
        ProfileChooser chooser = new ProfileChooser(profiles(on, launchState(on, entry, choice.choice())),
                id -> launchState(on, entry, choice.choice()).profile(id), (id, wanted) -> {
                    choice.choose(id, wanted, c -> launchState(on, entry, c));
                    showState();
                }, () -> self[0].cancel());
        self[0] = JBPopupFactory.getInstance().createComponentPopupBuilder(chooser, chooser.list)
                .setProject(project)
                .setRequestFocus(true)
                .setCancelOnClickOutside(true)
                .setCancelKeyEnabled(false)   // Esc beendet zuerst die Suche in der Liste
                .addListener(new Choosing())
                .createPopup();
        Disposer.register(this, self[0]);
        self[0].show(new RelativePoint(switches.profiles, new Point(0, switches.profiles.getHeight())));
    }

    /** Hört einer Auswahl über dem Popup zu; danach hat wieder das Suchfeld den Fokus. */
    private final class Choosing implements JBPopupListener {

        Choosing() {
            choosing = true;
        }

        @Override
        public void onClosed(@NotNull LightweightWindowEvent event) {
            if (!disposed) {
                IdeFocusManager.getInstance(project).requestFocus(search, true);
                ApplicationManager.getApplication().invokeLater(() -> choosing = false, ModalityState.any(), o -> disposed);
            }
        }
    }

    /** Was die IDE kennt, danach, was nur im Befehl oder in der Wahl steht. */
    private List<String> profiles(GoalSelection on, LaunchState state) {
        Set<String> out = new LinkedHashSet<>(on.profiles().all());
        for (String id : state.profiles().keySet()) {
            out.add(EffectiveCommand.profileId(id));
        }
        out.addAll(choice.choice().profiles().keySet());
        return new ArrayList<>(out);
    }

    /**
     * Hinweise zu dem, was startet.
     *
     * @param plan {@code null}: Der gewählte Eintrag hat keinen
     */
    private List<@Nls String> notes(@Nullable LaunchState state, @Nullable LaunchPlan.Ready plan) {
        List<String> out = new ArrayList<>();
        GoalEntry entry = selected();
        if (entry instanceof GoalEntry.Configuration) {
            out.add(MavenDetectiveBundle.message("goal.switch.saved"));
        } else if (state != null) {
            for (String option : state.fixed()) {
                out.add(MavenDetectiveBundle.message("goal.switch.fixed", option));
            }
            List<String> unknown = loaded == null ? List.of() : state.unknownProfiles(loaded.profiles().all());
            if (!unknown.isEmpty()) {
                out.add(MavenDetectiveBundle.message("goal.switch.profile.unknown", String.join(", ", unknown)));
            }
            List<String> missing = loaded == null || plan == null ? List.of() : loaded.missingProfiles(plan);
            if (!missing.isEmpty()) {
                out.add(MavenDetectiveBundle.message("goal.switch.profile.missing", String.join(", ", missing)));
            }
            List<String> optional = state.optionalProfiles();
            if (!optional.isEmpty()) {
                out.add(MavenDetectiveBundle.message("goal.switch.profile.optional", String.join(", ", optional)));
            }
        }
        if (entry instanceof GoalEntry.Command command && command.command().hasSecret()) {
            out.add(MavenDetectiveBundle.message("goal.command.secret"));
        }
        return out;
    }

    // ---- Anzeige ---------------------------------------------------------------------------

    private void showState() {
        showState(whyNot(), null);
    }

    /**
     * @param why   warum nichts startet; steht an der Stelle des Befehls
     * @param first Hinweis vor allen anderen
     */
    private void showState(@Nls @Nullable String why, @Nls @Nullable String first) {
        String target = targetText();
        boolean several = targets.options().size() > 1;
        targetLink.setText(target);
        targetLink.setToolTipText(target);
        targetLabel.setText(target);
        targetLabel.setToolTipText(target);
        targetCards.show(targetHolder, several ? LINK : LABEL);
        LaunchState launch = loaded == null ? null : launchState(loaded, selected(), choice.choice());
        switches.show(launch, loaded != null && loaded.profiles().all().isEmpty());
        LaunchPlan.Ready plan = readyPlan();
        List<String> notes = notes(launch, plan);
        if (first != null) {
            notes.add(0, first);
        }
        int before = state.getPreferredSize().height;
        reason.setText(why == null ? "" : why);
        notice.setVisible(why != null);
        preview.setVisible(why == null);
        preview.show(why == null ? shownRun(plan) : null, projectFolder(), why == null ? notes : List.of());
        cancelLink.setVisible(isDownloading());
        notice.setOpaque(!isDownloading());   // farbig ist nur, was den Nutzer aufhält
        // Der Grund nimmt der Liste Platz weg, die Auswahl soll trotzdem zu sehen sein. Ohne Breite bräche er nach
        // jedem Zeichen um und ließe der Liste für einen Moment gar keinen Platz; sie würde grundlos rollen.
        Insets border = notice.getInsets();
        reason.setSize(Math.max(1, getWidth() - border.left - border.right), Short.MAX_VALUE);
        revalidate();
        repaint();
        if (state.getPreferredSize().height != before) {
            validate();
            list.ensureIndexIsVisible(list.getSelectedIndex());
        }
        announce(target, why);
    }

    private @Nullable Path projectFolder() {
        String path = project.getBasePath();
        return path == null ? null : Path.of(path);
    }

    /** {@code null}: Der gewählte Eintrag startet so nicht, es ist noch nicht bekannt, oder er ist eine Run-Konfiguration. */
    private @Nullable LaunchPlan.Ready readyPlan() {
        GoalEntry entry = selected();
        return entry != null && loaded != null && canPlan(entry) && plan(entry, loaded) instanceof LaunchPlan.Ready ready ? ready : null;
    }

    /** {@code null}: Der gewählte Eintrag startet nichts, oder es ist noch nicht bekannt. */
    private @Nullable ShownRun shownRun(@Nullable LaunchPlan.Ready plan) {
        if (selected() instanceof GoalEntry.Configuration configuration) {
            return configurations.get(configuration.id());
        }
        return plan == null ? null : new ShownRun(plan.command(), plan.directory());
    }

    /** Der Fokus bleibt im Suchfeld: Was sonst im Popup gilt, erfährt ein Screenreader nur von dort. */
    private void announce(String target, @Nullable String why) {
        GoalEntries.Hit hit = list.getSelectedValue();
        String what = hit == null ? list.getEmptyText().getText() : GoalRenderer.spoken(hit, lastResult(hit.entry()));
        String rest = why == null ? preview.spoken() : why;
        String set = switches.spoken();
        String text = what + ". " + target + (set == null ? "" : ". " + set) + (rest == null ? "" : ". " + rest);
        if (!text.equals(search.getAccessibleContext().getAccessibleDescription())) {
            search.getAccessibleContext().setAccessibleDescription(text);
            if (isShowing() && AccessibleAnnouncerUtil.isAnnouncingAvailable()) {
                AccessibleAnnouncerUtil.announce(search, text, true);
            }
        }
    }

    /** Warum sich der gewählte Eintrag jetzt nicht starten lässt; {@code null}: er lässt sich, oder es ist noch nicht bekannt. */
    private @Nls @Nullable String whyNot() {
        if (isDownloading()) {
            return MavenDetectiveBundle.message("goal.download.running", download.artifactId());
        }
        GoalEntry entry = selected();
        if (entry == null || entry instanceof GoalEntry.Configuration) {
            return null;
        }
        if (loaded != null && !isReady(entry)) {
            readClass();
            return null;
        }
        if (entry instanceof GoalEntry.MissingPlugin missing) {
            return missing.plugin().equals(download) ? downloadError : null;
        }
        if (entry instanceof GoalEntry.Unavailable unavailable) {
            return unavailable.reason();
        }
        if (loaded == null) {
            return failed ? MavenDetectiveBundle.message("launch.reason.not.loaded") : null;
        }
        if (targets.needsChoice()) {
            return MavenDetectiveBundle.message("goal.reason.choose", text(NEXT_TARGET));
        }
        return plan(entry, loaded) instanceof LaunchPlan.Blocked blocked ? blocked.reason() : null;
    }

    /** Ist alles bekannt, was der Plan für diesen Eintrag braucht? Run-Konfigurationen und Plugins zum Laden haben keinen. */
    private boolean canPlan(GoalEntry entry) {
        boolean runsForTarget = entry instanceof GoalEntry.Phase || entry instanceof GoalEntry.PluginGoal
                || entry instanceof GoalEntry.Command;
        return runsForTarget && isReady(entry) && !targets.needsChoice();
    }

    private LaunchPlan plan(GoalEntry entry, GoalSelection on) {
        LaunchRequest request = LaunchRequest.of(entry, targets.current(), entries.plugins()).with(choice.choice());
        return LaunchPlanner.plan(entry, request, on.ide().withEditor(editorClass));
    }

    // ---- Start -----------------------------------------------------------------------------

    private void start(Executor executor) {
        GoalEntry entry = selected();
        if (entry == null) {
            return;
        }
        if (isReady(entry)) {
            start(entry, executor);
        } else if (!failed && early == null) {
            early = new Early(entry, executor);
        }
    }

    private void start(GoalEntry entry, Executor executor) {
        if (entry instanceof GoalEntry.MissingPlugin missing) {
            download(missing.plugin());
        } else if (entry instanceof GoalEntry.Unavailable unavailable) {
            showState(unavailable.reason(), null);
        } else if (entry instanceof GoalEntry.Configuration configuration) {
            RunnerAndConfigurationSettings settings = IdeMaven.savedConfiguration(project, configuration.id());
            if (settings == null) {
                showState(MavenDetectiveBundle.message("goal.reason.gone"), null);
            } else if (!isShown(configuration, IdeMaven.shown(project, settings))) {
                showState(null, MavenDetectiveBundle.message("goal.command.changed"));
            } else {
                // Der Start der Plattform: eigener Ordner, eigene Einstellungen, „Before launch“
                memory.used(configuration.saved());
                closeAndThen(() -> ProgramRunnerUtil.executeConfiguration(settings, executor));
            }
        } else if (canPlan(entry) && plan(entry, loaded) instanceof LaunchPlan.Ready ready) {
            SavedGoal saved = entry.saved();
            if (saved != null) {
                memory.used(saved);
            }
            GoalRun run = goalRun(entry);
            closeAndThen(() -> MavenLauncher.start(project, ready, executor, run));
        }
    }

    /** Eine Run-Konfiguration startet, wie sie jetzt gespeichert ist. Steht noch etwas anderes da, sieht es der Nutzer zuerst. */
    private boolean isShown(GoalEntry.Configuration configuration, @Nullable ShownRun now) {
        boolean same = Objects.equals(configurations.get(configuration.id()), now);
        if (now == null) {
            configurations.remove(configuration.id());
        } else {
            configurations.put(configuration.id(), now);
        }
        return same;
    }

    // ---- Plugin laden ----------------------------------------------------------------------

    /** Nur auf Enter oder Klick: Das ist die einzige Stelle im Popup, die ins Netz geht. */
    private void download(PluginId plugin) {
        if (isDownloading()) {
            return;
        }
        download = plugin;
        downloadError = null;
        downloading.run(check -> {
            String error = PluginDownload.run(project, plugin, check);
            return new Downloaded(error == null ? GoalSelection.load(project, selection, check) : null, error);
        }, this::downloaded, e -> {
            LOG.error("Maven Detective: Plugin nicht geladen", e);
            downloaded(new Downloaded(null,
                    MavenDetectiveBundle.message("goal.download.failed", plugin.artifactId(), String.valueOf(e.getMessage()))));
        });
        showState();
    }

    /** Genau eines von beiden ist {@code null}. */
    private record Downloaded(@Nullable GoalSelection selection, @Nls @Nullable String error) {
    }

    private void downloaded(Downloaded result) {
        PluginId plugin = download;
        downloadError = result.error();
        if (result.selection() != null) {
            loaded(result.selection());
            if (selected() instanceof GoalEntry.MissingPlugin missing && missing.plugin().equals(plugin)) {
                downloadError = MavenDetectiveBundle.message("goal.download.no.goals", missing.name());
            } else {
                download = null;
            }
        }
        showState();
    }

    boolean isDownloading() {
        return downloading.isRunning();
    }

    private void cancelDownload() {
        downloading.cancel();
        download = null;
        showState();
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
