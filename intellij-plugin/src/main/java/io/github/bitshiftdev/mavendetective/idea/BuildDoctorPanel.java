package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionPlaces;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.AnimatedIcon;
import com.intellij.ui.ColoredListCellRenderer;
import com.intellij.ui.EditorNotificationPanel;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBPanelWithEmptyText;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.panels.VerticalLayout;
import com.intellij.util.ui.JBUI;
import io.github.bitshiftdev.mavendetective.core.diagnosis.Diagnosis;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.env.SetupComparison;
import io.github.bitshiftdev.mavendetective.core.model.BuildFailure;
import io.github.bitshiftdev.mavendetective.core.preflight.Preflight;
import io.github.bitshiftdev.mavendetective.core.report.Reports;
import io.github.bitshiftdev.mavendetective.idea.BuildDoctorService.FixCheck;
import io.github.bitshiftdev.mavendetective.idea.BuildDoctorService.Run;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectivePanel;
import io.github.bitshiftdev.mavendetective.idea.ui.Html;
import io.github.bitshiftdev.mavendetective.idea.ui.Mascot;
import io.github.bitshiftdev.mavendetective.idea.ui.Responsive;
import io.github.bitshiftdev.mavendetective.idea.ui.TrackingPanel;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.DefaultListModel;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.ListCellRenderer;
import javax.swing.JPanel;
import javax.swing.ListSelectionModel;
import javax.swing.ScrollPaneConstants;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Insets;
import java.awt.datatransfer.StringSelection;
import java.util.List;
import java.util.Objects;

/**
 * Tab „Build Doctor“: links der Verlauf der letzten Läufe (rot/grün, Zeit, Kategorie), rechts die
 * Diagnose-Karte des gewählten Laufs (im schmalen Tool-Window der Verlauf oben, die Karte darunter) ({@link DiagnosisCard}), der Vergleich IDE gegen
 * Kommandozeile ({@link SetupComparisonView}), der Preflight vor dem Build ({@link PreflightView}) oder
 * das Log des Laufs im Log-Navigator ({@link LogNavigatorView}). Über der Karte: „Maven-Lauf läuft …“ bzw. nach einem
 * Quick-Fix „Neu bauen läuft …“ und danach „Behoben“ oder was sich geändert hat.
 */
public final class BuildDoctorPanel extends DetectivePanel implements BuildDoctorService.Listener, DiagnosisCard.Host,
        PreflightView.Host {

    private static final String VIEW_CARD = "card";
    private static final String VIEW_SETUP = "setup";
    private static final String VIEW_PREFLIGHT = "preflight";
    private static final String VIEW_LOG = "log";
    private static final String SPLIT_KEY = "MavenDetective.BuildDoctor.split";
    private static final float SPLIT_WIDE = 0.22f;
    private static final float SPLIT_NARROW = 0.25f;

    private final BuildDoctorService service;
    private final DefaultListModel<Run> historyModel = new DefaultListModel<>();
    private final JBList<Run> history = new JBList<>(historyModel);
    private final DiagnosisCard cards;
    /** „Got it“ zur Karte in dieser Sitzung schon angefordert. */
    private boolean firstStepsShown;
    private final CardLayout views = new CardLayout();
    private final JPanel right = new JPanel(views);
    private final JPanel cardHolder = new TrackingPanel(new BorderLayout());
    private final JBPanelWithEmptyText empty = new JBPanelWithEmptyText();
    private final JBScrollPane cardScroll;
    private final EditorNotificationPanel runningBanner = new EditorNotificationPanel(EditorNotificationPanel.Status.Info);
    /** Ausgang der Prüfung nach einem Fix; enthält je Lauf ein neues Banner (Status ist fest). */
    private final JPanel checkSlot = new JPanel(new BorderLayout());
    private final SetupComparisonView setupView;
    private final Background setupCheck = background(MavenDetectiveBundle.message("doctor.setup.loading"));
    private final PreflightView preflightView;
    /**
     * Ohne Ladeanzeige über dem ganzen Tab: die Prüfung mit Netz kann dauern, Karte und Verlauf bleiben nutzbar;
     * die Preflight-Ansicht und die Statuszeile zeigen „läuft“, „Stopp“ bricht ab.
     */
    private final Background preflightCheck = background(null);
    private final LogNavigatorView logView;
    /** Breit: Verlauf links, Karte rechts; schmal: Verlauf oben, Karte darunter ({@link #layoutFor}). */
    private final JBSplitter split = new JBSplitter(false, SPLIT_KEY, SPLIT_WIDE);
    private @Nullable Run shown;
    private int diagnosisIndex;
    /** Ob die gezeigte Karte mit Pom gebaut ist ({@link #updateMascot}). */
    private boolean mascotShown = DetectiveSettings.getInstance().isShowMascot();
    /** Welche Ansicht rechts steht (VIEW_*). */
    private String view = VIEW_CARD;

    public BuildDoctorPanel(@NotNull Project project) {
        super(project);
        this.service = BuildDoctorService.getInstance(project);
        this.cards = new DiagnosisCard(project, this);

        DefaultActionGroup actions = new DefaultActionGroup();
        actions.add(registered("MavenDetective.AnalyzeClipboard"));
        actions.add(registered("MavenDetective.CompareSetup"));
        actions.add(registered("MavenDetective.Preflight"));
        actions.add(registered("MavenDetective.ShowLog"));
        actions.add(registered("MavenDetective.Stop"));
        actions.addSeparator();
        actions.add(registered("MavenDetective.CopyMarkdown"));
        actions.add(registered("MavenDetective.ReportMisdiagnosis"));
        installToolbar(null, actions, null);

        history.getSelectionModel().setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        history.setCellRenderer(new HistoryRenderer());
        history.getEmptyText().setText(MavenDetectiveBundle.message("doctor.history.empty"));
        history.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                Run run = history.getSelectedValue();
                if (run != null && run != shown) {
                    show(run, 0);
                }
            }
        });

        intro(empty, Mascot.WAVING, MavenDetectiveBundle.message("doctor.empty"), MavenDetectiveBundle.message("doctor.empty.clipboard"),
                () -> ActionManager.getInstance().tryToExecute(registered("MavenDetective.AnalyzeClipboard"), null, this,
                        ActionPlaces.UNKNOWN, true));

        runningBanner.icon(AnimatedIcon.Default.INSTANCE);
        runningBanner.setVisible(false);
        checkSlot.setVisible(false);
        JPanel banners = new JPanel(new VerticalLayout(0));
        banners.add(runningBanner);
        banners.add(checkSlot);

        cardHolder.setBorder(JBUI.Borders.empty(10, 12));
        cardScroll = new JBScrollPane(cardHolder, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        cardScroll.setBorder(JBUI.Borders.empty());
        JPanel cardView = new JPanel(new BorderLayout());
        cardView.add(banners, BorderLayout.NORTH);
        cardView.add(cardScroll, BorderLayout.CENTER);

        setupView = new SetupComparisonView(this::showCardView);
        preflightView = new PreflightView(project, this);
        logView = new LogNavigatorView(project, this::showCardView);
        Disposer.register(this, logView);
        right.add(cardView, VIEW_CARD);
        right.add(setupView, VIEW_SETUP);
        right.add(preflightView, VIEW_PREFLIGHT);
        right.add(logView, VIEW_LOG);

        split.setFirstComponent(rows(history, () -> null, () -> {
            Run run = history.getSelectedValue();
            return run == null ? null : historyText(run);
        }));
        split.setSecondComponent(right);
        setBody(split);

        service.addListener(this, this);
        ApplicationManager.getApplication().getMessageBus().connect(this).subscribe(DetectiveSettings.Listener.TOPIC,
                (DetectiveSettings.Listener) () -> {
                    if (VIEW_PREFLIGHT.equals(view) && !DetectiveSettings.getInstance().isPreflight()) {
                        showCardView();
                    }
                    updateMascot();
                });
        reloadHistory(true);
        updateRunning();
    }

    @Override
    protected void layoutFor(@NotNull Responsive.Mode mode) {
        Responsive.splitter(split, SPLIT_KEY, SPLIT_WIDE, SPLIT_NARROW, mode);
    }

    // ---- Ereignisse ---------------------------------------------------------------------------

    @Override
    public void resultChanged(BuildDoctorService.Result result) {
        // Zwischenablage ohne Fehlerzeilen landet nicht im Verlauf – nur sagen, warum nichts passiert
        setStatus(!result.fromRun() && result.diagnoses().isEmpty()
                ? MavenDetectiveBundle.message("doctor.clipboard.no.errors") : null);
    }

    @Override
    public void historyChanged(@NotNull Run added) {
        reloadHistory(true);
    }

    @Override
    public void runningChanged() {
        updateRunning();
    }

    // ---- Anzeige ------------------------------------------------------------------------------

    /**
     * Liste neu füllen; {@code newest}: den neuesten Lauf zeigen (sonst die Auswahl behalten). Steht der Nutzer gerade
     * im Log-Navigator, Setup-Vergleich oder Preflight, bleibt er dort – ein neuer Lauf erscheint nur in der Liste.
     */
    private void reloadHistory(boolean newest) {
        Run keep = newest && VIEW_CARD.equals(view) ? null : shown;
        List<Run> runs = service.getHistory();
        historyModel.clear();
        runs.forEach(historyModel::addElement);
        Run target = keep != null && runs.contains(keep) ? keep : runs.isEmpty() ? null : runs.get(0);
        if (target == null) {
            shown = null;
            showCard(null);
        } else {
            history.setSelectedValue(target, true);
            if (target != shown) {
                show(target, 0);
            }
        }
    }

    private void show(@NotNull Run run, int index) {
        shown = run;
        diagnosisIndex = index;
        showCardView();
        renderRun(run);
        updateCheckBanner(run);
    }

    /** Die Karte zum Lauf aufbauen, ohne die Ansicht zu wechseln. */
    private void renderRun(@NotNull Run run) {
        if (run.green()) {
            showCard(cards.green(run));
        } else {
            JComponent card = cards.red(run, diagnosisIndex, i -> show(run, i));
            showCard(card);
            // Erste Schritte: beim ersten roten Build zeigen, wo die Ursache steht (einmal je Installation)
            if (!firstStepsShown && card.getClientProperty(DiagnosisCard.CAUSE) instanceof JComponent cause) {
                firstStepsShown = true;
                FirstSteps.redBuild(cause, this);
            }
        }
    }

    /**
     * Karte neu aufbauen, wenn Pom ein- oder ausgeblendet wurde. Bei jeder anderen Einstellung bleibt sie stehen:
     * ein Neuaufbau klappt ihre Abschnitte zu und scrollt nach oben.
     */
    private void updateMascot() {
        boolean show = DetectiveSettings.getInstance().isShowMascot();
        if (show == mascotShown) {
            return;
        }
        mascotShown = show;
        if (shown != null) {
            renderRun(shown);
        }
    }

    /** Steht im leeren Zustand vor dem ersten Lauf. */
    @Override
    protected @Nls @NotNull String about() {
        return MavenDetectiveBundle.message("doctor.empty.reference");
    }

    private void showCard(@Nullable JComponent card) {
        cardHolder.removeAll();
        cardHolder.add(card == null ? empty : card, card == null ? BorderLayout.CENTER : BorderLayout.NORTH);
        if (card == null) {
            checkSlot.removeAll();
            checkSlot.setVisible(false);
        }
        cardHolder.revalidate();
        cardHolder.repaint();
        cardScroll.getVerticalScrollBar().setValue(0);
    }

    /** Ausgang der Fix-und-Prüf-Schleife über der Karte. */
    private void updateCheckBanner(Run run) {
        checkSlot.removeAll();
        FixCheck check = run.check();
        if (check != null) {
            String key;
            EditorNotificationPanel.Status status;
            if (run.green()) {
                key = "doctor.check.fixed";
                status = EditorNotificationPanel.Status.Success;
            } else if (check.previousRule() != null && Objects.equals(check.previousRule(), run.ruleId())) {
                key = "doctor.check.same";
                status = EditorNotificationPanel.Status.Warning;
            } else {
                key = "doctor.check.other";
                status = EditorNotificationPanel.Status.Info;
            }
            EditorNotificationPanel banner = new EditorNotificationPanel(status);
            banner.setText(MavenDetectiveBundle.message(key, check.fix()));
            checkSlot.add(banner, BorderLayout.CENTER);
        }
        updateRunning();
    }

    private void updateRunning() {
        boolean running = service.isRunning();
        FixCheck check = service.getRunningCheck();
        runningBanner.setText(check != null
                ? MavenDetectiveBundle.message("doctor.running.check", check.fix())
                : MavenDetectiveBundle.message("doctor.running"));
        runningBanner.setVisible(running);
        // Während neu gebaut wird, gehört „Behoben/gleiche Ursache“ des alten Laufs nicht mehr dazu
        checkSlot.setVisible(!running && checkSlot.getComponentCount() > 0);
        checkSlot.revalidate();
    }

    private void showCardView() {
        showView(VIEW_CARD);
    }

    private void showView(String id) {
        view = id;
        views.show(right, id);
    }

    /**
     * Den Lauf zeigen, dessen Log die Zeile {@code finishedAt} enthält ({@code Finished at: …} hinter
     * {@code BUILD FAILURE}) – Link „Ursache anzeigen“ in der Konsole genau dieses Laufs. Ohne Treffer der neueste.
     */
    void showRun(@Nullable String finishedAt) {
        if (finishedAt != null) {
            for (int i = 0; i < historyModel.size(); i++) {
                Run r = historyModel.get(i);
                if (r.result() != null && r.result().rawLog() != null && r.result().rawLog().contains(finishedAt)) {
                    history.setSelectedValue(r, true);
                    show(r, 0);
                    return;
                }
            }
        }
        showLatest();
    }

    /** Neuesten Lauf zeigen (Benachrichtigung, Konsole ohne erkennbaren Lauf). */
    void showLatest() {
        if (!historyModel.isEmpty()) {
            Run newest = historyModel.get(0);
            history.setSelectedValue(newest, true);
            show(newest, 0);
        } else {
            showCardView();
        }
    }

    /** Kurze Meldung in der Statuszeile (z. B. leere Zwischenablage); die Karte bleibt. */
    void showMessage(@NotNull String text) {
        showCardView();
        setStatus(text);
    }

    /** Vergleich IDE gegen Kommandozeile anzeigen; ohne fertigen Vergleich wird er jetzt ermittelt. */
    void showSetupView() {
        showView(VIEW_SETUP);
        BuildDoctorService.Result result = shownResult();
        SetupComparison known = result == null ? null : result.setup();
        if (known != null) {
            setupView.show(known);
            return;
        }
        setupView.loading();
        BuildDoctorService.Result last = service.getLast();
        setupCheck.run(c -> service.compareSetups(last == null ? null : last.configuration()), comparison -> {
            if (comparison != null) {
                setupView.show(comparison);
            } else {
                setupView.unavailable();
                setStatus(MavenDetectiveBundle.message("doctor.setup.failed"));
            }
        });
    }

    /** Preflight anzeigen: letztes Ergebnis sofort, dann ohne Netz neu prüfen (liest nur Dateien). */
    void showPreflight() {
        if (!DetectiveSettings.getInstance().isPreflight()) {
            showCardView();   // abgeschaltet (z. B. Sprung von einer alten Kachel)
            return;
        }
        showView(VIEW_PREFLIGHT);
        Preflight.Report known = service.getLastPreflight();
        if (known != null) {
            preflightView.show(known);
        }
        check(false);
    }

    @Override
    public void back() {
        showCardView();
    }

    /** Abbruch oder Fehler: Ansichten, die noch „lädt …“ zeigen, auf „kein Ergebnis“ setzen. */
    @Override
    protected void aborted() {
        if (!setupCheck.isRunning()) {
            setupView.unavailable();
        }
        if (!preflightCheck.isRunning()) {
            preflightView.unavailable();
        }
    }

    @Override
    public void check(boolean network) {
        if (preflightView.report() == null) {
            preflightView.loading();
        }
        setStatus(MavenDetectiveBundle.message(network ? "preflight.network.running" : "preflight.loading"));
        preflightCheck.run(c -> service.preflight(network, c), report -> {
            setStatus(null);
            service.preflightDone(report);
        });
    }

    @Override
    public void preflightChanged(@NotNull Preflight.Report report) {
        preflightView.show(report);
    }

    /**
     * Quick-Fix aus dem Preflight: läuft wie auf der Karte, aber ohne Neubau danach (es gibt noch keinen
     * Lauf); das Löschen ist nur im lokalen Repository des Preflights erlaubt.
     */
    @Override
    public void runFix(@NotNull FixAction fix, @NotNull Preflight.Report report) {
        java.util.Map<String, String> params = new java.util.LinkedHashMap<>(fix.getParams());
        params.remove("args");
        BuildFailure failure = new BuildFailure(BuildFailure.Source.LOG);
        if (report.getLocalRepository() != null) {
            failure.getSession().setLocalRepository(report.getLocalRepository().toString());
        }
        FixRunner.run(project, new FixAction(fix.getType(), fix.getLabel(), params),
                new BuildDoctorService.Result(failure, List.of(), "", null, null, null, null, report.getLocalRepository()));
        if (!FixAction.OPEN_FILE.equals(fix.getType())) {
            setStatus(MavenDetectiveBundle.message("preflight.fix.started", fix.getLabel()));
        }
    }

    /** Log des gezeigten Laufs im Log-Navigator; {@code jump}: gleich zum ersten Fehler. */
    void showLog(boolean jump) {
        BuildDoctorService.Result r = shownResult();
        if (r == null) {
            setStatus(MavenDetectiveBundle.message("log.none"));
            return;
        }
        showView(VIEW_LOG);
        logView.show(r.rawLog(), jump);
    }

    /** Ob der gezeigte Lauf ein Log hat. */
    boolean hasLog() {
        BuildDoctorService.Result r = shownResult();
        return r != null && r.rawLog() != null && !r.rawLog().isBlank();
    }

    @Override
    public void showLog(@NotNull BuildDoctorService.Result result) {
        showView(VIEW_LOG);
        logView.show(result.rawLog(), true);
    }

    /** Ergebnis des gezeigten Laufs ({@code null}: keiner oder grün). */
    @Nullable BuildDoctorService.Result shownResult() {
        return shown == null ? null : shown.result();
    }

    // ---- Karte → Panel ------------------------------------------------------------------------

    @Override
    public void runFix(@NotNull FixAction fix, @NotNull BuildDoctorService.Result result) {
        FixRunner.run(project, fix, result);
    }

    @Override
    public void showSetup() {
        showSetupView();
    }

    @Override
    public void copyReport() {
        String md = markdown();
        if (md != null) {
            CopyPasteManager.getInstance().setContents(new StringSelection(md));
            setStatus(MavenDetectiveBundle.message("doctor.report.copied"));
        }
    }

    @Override
    public void reportMisdiagnosis(@NotNull BuildDoctorService.Result result) {
        new MisdiagnosisDialog(project, result).show();
    }

    // ---- gemeinsame Aktionen ------------------------------------------------------------------

    @Override
    public boolean canCopyMarkdown() {
        BuildDoctorService.Result r = shownResult();
        if (VIEW_PREFLIGHT.equals(view)) {
            return preflightView.report() != null;
        }
        return VIEW_CARD.equals(view) && r != null && !r.diagnoses().isEmpty();
    }

    @Override
    public @Nullable String markdown() {
        if (VIEW_PREFLIGHT.equals(view)) {
            Preflight.Report p = preflightView.report();
            return p == null ? null : p.markdown();
        }
        return canCopyMarkdown() ? report(Objects.requireNonNull(shownResult())) : null;
    }

    @Override
    public @Nullable String copyMarkdownText() {
        return MavenDetectiveBundle.message(VIEW_PREFLIGHT.equals(view) ? "preflight.copy" : "doctor.copy.report");
    }

    static String report(BuildDoctorService.Result r) {
        String md = Reports.markdown(r.diagnoses(), r.failure(), r.changes());
        SetupComparison setup = r.setup();
        if (setup != null && !setup.getDifferences().isEmpty()) {
            md = md.replace(Reports.footer(),
                    "\n**" + MavenDetectiveBundle.message("setup.title") + "**\n\n" + setup.markdown() + Reports.footer());
        }
        return md;
    }

    // ---- Verlauf ------------------------------------------------------------------------------

    /** Eine Zeile Verlauf als Text: „14:02 · #4 Kaputtes JAR · sicher · 1 min 23 s · mvn clean verify“. */
    static @NotNull String historyText(@NotNull Run run) {
        StringBuilder sb = new StringBuilder(OverviewPanel.time(run.at())).append(" · ").append(historyLabel(run));
        if (run.result() != null && !run.result().diagnoses().isEmpty()) {
            sb.append(" · ").append(DiagnosisCard.confidence(run.result().diagnoses().get(0).getConfidence()));
        }
        String details = historyDetails(run);
        if (details != null) {
            sb.append(" · ").append(details);
        }
        return sb.toString();
    }

    /**
     * Zweite Zeile eines Eintrags: Dauer und Befehl („1 min 23 s · mvn clean verify -Pci“); ohne Befehl der Name der
     * Run-Konfiguration bzw. „Log aus der Zwischenablage“. {@code null}: nichts davon bekannt.
     */
    static @Nls @Nullable String historyDetails(@NotNull Run run) {
        String what = run.command() != null ? run.command()
                : run.fromClipboard() ? MavenDetectiveBundle.message("doctor.history.clipboard") : run.name();
        String duration = RunDurations.format(run.duration());
        if (duration == null) {
            return what;
        }
        return what == null ? duration : duration + " · " + what;
    }

    /** Tooltip eines Eintrags: Name bzw. Herkunft, Befehl und Dauer je eine Zeile (HTML). */
    static @Nls @Nullable String historyTooltip(@NotNull Run run) {
        List<String> lines = new java.util.ArrayList<>();
        String origin = run.fromClipboard() ? MavenDetectiveBundle.message("doctor.history.clipboard") : run.name();
        if (origin != null) {
            lines.add(Html.esc(origin));
        }
        if (run.command() != null) {
            lines.add("<code>" + Html.esc(run.command()) + "</code>");
        }
        String duration = RunDurations.format(run.duration());
        if (duration != null) {
            lines.add(Html.esc(MavenDetectiveBundle.message("doctor.history.duration", duration)));
        }
        return lines.isEmpty() ? null : "<html>" + String.join("<br>", lines) + "</html>";
    }

    static @Nls @NotNull String historyLabel(@NotNull Run run) {
        if (run.green()) {
            return MavenDetectiveBundle.message("doctor.history.green");
        }
        List<Diagnosis> ds = run.result() == null ? List.of() : run.result().diagnoses();
        return ds.isEmpty() ? MavenDetectiveBundle.message("doctor.history.unknown") : DiagnosisCard.headline(ds.get(0));
    }

    /**
     * Zwei Zeilen je Eintrag: oben Icon, Uhrzeit und Ursache, darunter grau Dauer und Befehl (bündig mit dem Text
     * der ersten Zeile; zu lang für die Breite: abgeschnitten, ganz im Tooltip).
     */
    private static final class HistoryRenderer implements ListCellRenderer<Run> {
        private final JPanel panel = new JPanel(new BorderLayout());
        private final ColoredListCellRenderer<Run> top = new ColoredListCellRenderer<>() {
            @Override
            protected void customizeCellRenderer(@NotNull JList<? extends Run> list, Run run, int index, boolean selected, boolean focus) {
                setIcon(icon(run));
                append(OverviewPanel.time(run.at()), SimpleTextAttributes.GRAYED_ATTRIBUTES);
                append("  " + historyLabel(run));
                if (run.check() != null && run.green()) {
                    append("  " + MavenDetectiveBundle.message("doctor.history.fixed"), SimpleTextAttributes.GRAYED_ITALIC_ATTRIBUTES);
                }
            }
        };
        private final ColoredListCellRenderer<Run> bottom = new ColoredListCellRenderer<>() {
            @Override
            protected void customizeCellRenderer(@NotNull JList<? extends Run> list, Run run, int index, boolean selected, boolean focus) {
                String details = historyDetails(run);
                if (details != null) {
                    append(details, SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES);
                }
            }
        };

        /** Innenabstand des Renderers, wie die Plattform ihn setzt (vor dem Aufteilen auf zwei Zeilen). */
        private final Insets pad = (Insets) top.getIpad().clone();

        HistoryRenderer() {
            top.setIpad(new Insets(pad.top, pad.left, 0, pad.right));
            panel.add(top, BorderLayout.NORTH);
            panel.add(bottom, BorderLayout.CENTER);
        }

        private static Icon icon(Run run) {
            return run.green() ? AllIcons.RunConfigurations.TestPassed
                    : run.fromClipboard() ? AllIcons.Actions.MenuPaste : AllIcons.RunConfigurations.TestError;
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends Run> list, Run run, int index, boolean selected, boolean focus) {
            top.getListCellRendererComponent(list, run, index, selected, focus);
            bottom.getListCellRendererComponent(list, run, index, selected, focus);
            bottom.setIpad(new Insets(0, pad.left + icon(run).getIconWidth() + top.getIconTextGap(), pad.bottom, pad.right));
            bottom.setVisible(historyDetails(run) != null);
            // Nicht von einer der Zeilen: Ohne Auswahl haben sie keine eigene Farbe und nennen die des Panels vom letzten Mal
            panel.setBackground(selected ? list.getSelectionBackground() : list.getBackground());
            panel.setToolTipText(historyTooltip(run));
            panel.getAccessibleContext().setAccessibleName(historyText(run));
            return panel;
        }
    }
}
