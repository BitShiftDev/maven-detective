package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.ui.EditorNotifications;
import com.intellij.ui.BadgeIconSupplier;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectiveIcons;
import io.github.bitshiftdev.mavendetective.core.BuildDoctor;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.env.BuildSetup;
import io.github.bitshiftdev.mavendetective.core.preflight.Preflight;
import io.github.bitshiftdev.mavendetective.core.diagnosis.Diagnosis;
import io.github.bitshiftdev.mavendetective.core.env.Environment;
import io.github.bitshiftdev.mavendetective.core.io.MavenLogParser;
import io.github.bitshiftdev.mavendetective.core.model.BuildFailure;
import io.github.bitshiftdev.mavendetective.core.env.SetupComparison;
import io.github.bitshiftdev.mavendetective.core.snapshot.BuildSnapshot;
import io.github.bitshiftdev.mavendetective.core.snapshot.SnapshotDiff;
import io.github.bitshiftdev.mavendetective.core.snapshot.SnapshotStore;
import io.github.bitshiftdev.mavendetective.idea.ui.Html;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Hält die letzte Diagnose eines Projekts, den Verlauf der letzten Läufe und die Prüfung nach einem
 * Quick-Fix und benachrichtigt das Tool-Window.
 * Die Analyse läuft im Hintergrund, die Anzeige auf dem EDT.
 */
@Service(Service.Level.PROJECT)
public final class BuildDoctorService {

    public static final String TOOL_WINDOW_ID = "Maven Detective";

    /**
     * Ergebnis einer Analyse, wie es das Tool-Window anzeigt.
     *
     * @param changes Vergleich mit dem letzten grünen Build ({@code null}: keiner gespeichert oder Log ohne Lauf)
     * @param setup   IDE gegen Kommandozeile ({@code null}: nicht ermittelbar)
     */
    /**
     * @param environment     Lauf zum Neustarten; nur beim neuesten Eintrag des Verlaufs (er hält Konsole und Prozess)
     * @param configuration   Maven-Run-Konfiguration des Laufs ({@code null}: Log aus der Zwischenablage)
     * @param localRepository lokales Repository, mit dem die Diagnose gerechnet hat (Lauf, IDE-Einstellung oder
     *                        {@code <localRepository>} der settings.xml) – dort darf {@code delete-files} löschen
     */
    public record Result(BuildFailure failure, List<Diagnosis> diagnoses, String rawLog,
                         @Nullable ExecutionEnvironment environment, @Nullable RunConfiguration configuration,
                         @Nullable SnapshotDiff changes, @Nullable SetupComparison setup,
                         @Nullable Path localRepository) {

        /** Höchstens so viel Log behält ein älterer Eintrag im Verlauf (das Ende, dort stehen die Fehler). */
        static final int SLIM_LOG_CHARS = 256 * 1024;

        /** Kommt aus einem Lauf der IDE, nicht aus der Zwischenablage. */
        public boolean fromRun() {
            return environment != null || configuration != null;
        }

        /**
         * Für ältere Einträge im Verlauf: ohne {@link ExecutionEnvironment} (hält Konsole, Prozess und Daten-Kontext)
         * und nur mit dem Ende des Logs. Neu bauen geht dann über die Run-Konfiguration.
         */
        @NotNull Result slim() {
            String log = rawLog == null || rawLog.length() <= SLIM_LOG_CHARS ? rawLog
                    : MavenRunListener.startCutMarker() + rawLog.substring(rawLog.length() - SLIM_LOG_CHARS);
            return environment == null && log == rawLog ? this
                    : new Result(failure, diagnoses, log, null, configuration, changes, setup, localRepository);
        }
    }

    public interface Listener {
        void resultChanged(Result result);

        /** Ein Maven-Lauf aus der IDE ist zu Ende (grün oder rot); siehe {@link #getLastRun()}. */
        default void runFinished(@NotNull Run run) {
        }

        /** Neuer Eintrag im Verlauf (Lauf aus der IDE oder Log aus der Zwischenablage), steht vorn. */
        default void historyChanged(@NotNull Run added) {
        }

        /** Ein Maven-Lauf aus der IDE hat begonnen oder ist samt Analyse fertig; siehe {@link #isRunning()}. */
        default void runningChanged() {
        }

        /** Neuer Preflight; siehe {@link #getLastPreflight()}. */
        default void preflightChanged(@NotNull Preflight.Report report) {
        }
    }

    /**
     * Ein Eintrag im Verlauf: Maven-Lauf aus der IDE (grün oder rot) oder ein Log aus der Zwischenablage.
     *
     * @param at     Ende des Laufs bzw. Zeitpunkt der Analyse, Millisekunden seit 1970
     * @param result Diagnose bei rotem Lauf oder Log aus der Zwischenablage
     * @param name   Name der Run-Konfiguration ({@code null}: Zwischenablage)
     * @param check    Lauf nach einem Quick-Fix: welcher Fix, welche Ursache vorher
     * @param command  Befehl des Laufs ({@link IdeMaven#command}; {@code null}: Zwischenablage oder nicht lesbar)
     * @param duration Dauer in Millisekunden ({@link RunDurations#UNKNOWN}: unbekannt)
     */
    public record Run(boolean green, long at, @Nullable Result result, @Nullable String name, @Nullable FixCheck check,
                      @Nullable String command, long duration) {

        /** Ohne Befehl und Dauer. */
        public Run(boolean green, long at, @Nullable Result result, @Nullable String name, @Nullable FixCheck check) {
            this(green, at, result, name, check, null, RunDurations.UNKNOWN);
        }

        public boolean fromClipboard() {
            return result != null && !result.fromRun();
        }

        /** Derselbe Eintrag mit {@link Result#slim()}. */
        @NotNull Run slim() {
            Result r = result == null ? null : result.slim();
            return r == result ? this : new Run(green, at, r, name, check, command, duration);
        }

        /** Regel der ersten Diagnose ({@code null}: grün oder keine erkannt). */
        public @Nullable String ruleId() {
            return result == null || result.diagnoses().isEmpty() ? null : result.diagnoses().get(0).getRuleId();
        }
    }

    /**
     * Fix-und-Prüf-Schleife: Nach einem Quick-Fix startet derselbe Lauf neu; genau dieser Neubau trägt,
     * welcher Fix davor lief und welche Regel ihn ausgelöst hatte.
     */
    public record FixCheck(@NotNull String fix, @Nullable String previousRule) {
    }

    /** Erwartete Prüfung samt dem Lauf, zu dem sie gehört – ein anderer Build daneben darf sie nicht bekommen. */
    private record PendingCheck(@NotNull FixCheck check, @NotNull IdeMaven.RunKey run) {
    }

    /** So viele Einträge hält der Verlauf (nur im Speicher). */
    static final int HISTORY_SIZE = 20;

    private static final BadgeIconSupplier BADGE = new BadgeIconSupplier(DetectiveIcons.TOOL_WINDOW);

    private final Project project;
    private static final Logger LOG = Logger.getInstance(BuildDoctorService.class);

    private final BuildDoctor doctor = BuildDoctor.withDefaults();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private volatile Result last;
    private volatile Run lastRun;
    private volatile @Nullable Preflight.Report lastPreflight;
    /** Neueste zuerst; nur EDT. */
    private final Deque<Run> history = new ArrayDeque<>();
    /** Laufende Maven-Läufe samt anschließender Analyse; nur EDT. */
    private int running;
    /** Fix, dessen Neubau noch nicht begonnen hat; nur EDT. */
    private @Nullable PendingCheck pendingCheck;
    /** Laufende Neubauten nach einem Fix; andere Maven-Läufe stehen nicht drin. Nur EDT. */
    private final Map<ExecutionEnvironment, FixCheck> runningChecks = new IdentityHashMap<>();
    /** {@link Run#at()} des Laufs, dessen Editor-Banner der Nutzer weggeklickt hat (gelesen im Hintergrund). */
    private volatile long bannerDismissed = -1;

    public BuildDoctorService(Project project) {
        this.project = project;
    }

    public static BuildDoctorService getInstance(@NotNull Project project) {
        return project.getService(BuildDoctorService.class);
    }

    public @Nullable Result getLast() {
        return last;
    }

    public @Nullable Run getLastRun() {
        return lastRun;
    }

    /** Verlauf, neueste zuerst (EDT). */
    public @NotNull List<Run> getHistory() {
        return new ArrayList<>(history);
    }

    /** Läuft gerade ein Maven-Lauf aus der IDE oder seine Analyse? (EDT) */
    public boolean isRunning() {
        return running > 0;
    }

    /** Fix, dessen Neubau angestoßen ist, aber noch nicht läuft ({@code null}: keiner). (EDT) */
    public @Nullable FixCheck getPendingCheck() {
        return pendingCheck == null ? null : pendingCheck.check();
    }

    /** Fix, nach dem gerade neu gebaut wird ({@code null}: keiner). (EDT) */
    public @Nullable FixCheck getRunningCheck() {
        return runningChecks.isEmpty() ? null : runningChecks.values().iterator().next();
    }

    /** {@link MavenRunListener}: ein Maven-Lauf beginnt; ist es der erwartete Neubau, trägt er ab jetzt die Prüfung. */
    void runStarted(@NotNull ExecutionEnvironment env) {
        IdeMaven.RunKey key = IdeMaven.runKey(IdeMaven.mavenConfiguration(env));
        ApplicationManager.getApplication().invokeLater(() -> {
            if (pendingCheck != null && pendingCheck.run().equals(key)) {
                runningChecks.put(env, pendingCheck.check());
                pendingCheck = null;
            }
            running++;
            listeners.forEach(Listener::runningChanged);
        }, project.getDisposed());
    }

    /** {@link MavenRunListener}: Der Start kam nicht zustande (Vorbereitung gescheitert, vom Nutzer abgelehnt). */
    void runNotStarted(@NotNull ExecutionEnvironment env) {
        IdeMaven.RunKey key = IdeMaven.runKey(IdeMaven.mavenConfiguration(env));
        ApplicationManager.getApplication().invokeLater(() -> {
            if (pendingCheck != null && pendingCheck.run().equals(key)) {
                pendingCheck = null;
            }
        }, project.getDisposed());
    }

    /** {@link MavenRunListener}: vom Nutzer gestoppt – zählt nicht als Prüfung eines Fixes. */
    void runAborted(@NotNull ExecutionEnvironment env) {
        ApplicationManager.getApplication().invokeLater(() -> {
            takeCheck(env);
            runEnded();
        }, project.getDisposed());
    }

    private void runEnded() {
        running = Math.max(0, running - 1);
        listeners.forEach(Listener::runningChanged);
    }

    /**
     * {@link FixRunner}: Nach dem Fix startet der Lauf neu; dessen Ergebnis wird als Prüfung des Fixes
     * gezeigt („Behoben“ oder die neue Diagnose). EDT.
     *
     * @param run der Lauf, der jetzt startet ({@code null}: nicht erkennbar, dann keine Prüfung)
     */
    void expectCheck(@NotNull String fix, @Nullable Result before, @Nullable IdeMaven.RunKey run) {
        String rule = before == null || before.diagnoses().isEmpty() ? null : before.diagnoses().get(0).getRuleId();
        pendingCheck = run == null ? null : new PendingCheck(new FixCheck(fix, rule), run);
        listeners.forEach(Listener::runningChanged);
    }

    /** Meldet sich ab, sobald {@code parent} entsorgt wird – kein Panel bleibt am Service hängen. */
    public void addListener(@NotNull Listener l, @NotNull Disposable parent) {
        listeners.add(l);
        Disposer.register(parent, () -> listeners.remove(l));
    }

    /**
     * Analysiert einen Text-Log. Stammt er aus einem Lauf der IDE ({@code env} gesetzt), wird der Lauf
     * als „rot“ abgelegt und mit dem letzten grünen verglichen. {@code notify}: Sprechblase zeigen.
     * Die Dauer steht dann im Verlauf, wenn der Log eine Zeile {@code Total time:} hat.
     */
    public void analyzeLog(String log, @Nullable ExecutionEnvironment env, boolean notify) {
        analyzeLog(log, env, notify, IdeMaven.StartedRun.UNKNOWN, RunDurations.UNKNOWN);
    }

    /**
     * Wie {@link #analyzeLog(String, ExecutionEnvironment, boolean)}, für einen Lauf aus der IDE mit dem, was
     * beim Start feststand, und gemessener Dauer ({@link RunDurations#UNKNOWN}: aus {@code Total time:} des Logs).
     */
    void analyzeLog(String log, @Nullable ExecutionEnvironment env, boolean notify, @NotNull IdeMaven.StartedRun started,
                    long duration) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            Result result;
            try {
                BuildFailure failure = MavenLogParser.parse(log);
                RunConfiguration cfg = IdeMaven.mavenConfiguration(env);
                // Lauf aus der IDE: Der Text-Log nennt weder settings.xml noch lokales Repository – es gelten die
                // Maven-Einstellungen der IDE, nicht ~/.m2. Ein Log aus der Zwischenablage stammt eher vom Terminal.
                BuildSetup ide = env == null ? null : ideSetup(cfg);
                Environment environment = Environment.forBuild(failure, projectDir(), ide, IdeWsl.host(project));
                // die Klassen-Herkunft durchsucht bis zu 600 JARs: beim Schließen des Projekts abbrechen
                List<Diagnosis> diagnoses = doctor.diagnose(failure, environment, () -> {
                    if (project.isDisposed()) {
                        throw new ProcessCanceledException();
                    }
                });
                LOG.info("Maven Detective: Analyse " + (env == null ? "Zwischenablage" : "Lauf") + ", " + failure.getErrors().size()
                        + " Fehlerblöcke, Diagnose: " + (diagnoses.isEmpty() ? "keine" : diagnoses.get(0).getRuleId()));
                SnapshotDiff changes = env == null ? null : changesSinceGreen(cfg, started.offline());
                result = new Result(failure, diagnoses, log, env, cfg, changes, compareSetups(cfg), environment.getLocalRepository());
            } catch (ProcessCanceledException e) {
                abandonAnalysis(env);
                throw e;
            } catch (RuntimeException | Error e) {   // Error: StackOverflowError aus einer Regex, LinkageError nach einem IDE-Update
                abandonAnalysis(env);
                // Ohne diese Meldung täte der Knopf „Log aus Zwischenablage analysieren“ scheinbar nichts
                LOG.warn("Maven Detective: Analyse fehlgeschlagen", e);
                ApplicationManager.getApplication().invokeLater(() -> {
                    NotificationGroupManager.getInstance().getNotificationGroup(TOOL_WINDOW_ID)
                            .createNotification(MavenDetectiveBundle.message("notification.analysis.failed"),
                                    FixRunner.plainToHtml(e.getMessage() == null ? e.toString() : e.getMessage()), NotificationType.ERROR)
                            .notify(project);
                }, project.getDisposed());
                return;
            }
            long took = duration >= 0 ? duration : RunDurations.totalTime(log);
            ApplicationManager.getApplication().invokeLater(() -> publish(result, notify, started.command(), took), project.getDisposed());
        });
    }

    /** Analyse ohne Ergebnis beendet: Der Lauf zählt nicht mehr als laufend, sonst stünde „Build läuft“ für immer da. */
    private void abandonAnalysis(@Nullable ExecutionEnvironment env) {
        if (env == null) {
            return;
        }
        ApplicationManager.getApplication().invokeLater(() -> {
            takeCheck(env);
            runEnded();
        }, project.getDisposed());
    }

    /**
     * Ein Lauf aus der IDE war grün: Schnappschuss wird die neue Referenz für „Was hat sich geändert?“.
     * {@code duration}: für den Verlauf ({@link RunDurations#UNKNOWN}: unbekannt).
     */
    void recordGreen(@Nullable ExecutionEnvironment env, @NotNull IdeMaven.StartedRun started, long duration) {
        long at = System.currentTimeMillis();
        String name = env == null ? null : env.getRunProfile().getName();
        ApplicationManager.getApplication().invokeLater(
                () -> finished(new Run(true, at, null, name, takeCheck(env), started.command(), duration)), project.getDisposed());
        Path dir = projectDir();
        SnapshotStore store = DetectiveSettings.getInstance().snapshotStore();
        if (dir == null || store == null) {
            return;
        }
        RunConfiguration cfg = IdeMaven.mavenConfiguration(env);
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                BuildSnapshot s = IdeMaven.snapshot(project, cfg, started.offline()).setSuccessful(true);
                Path file = store.saveGreen(dir, s);
                store.saveLatest(dir, s);
                LOG.info("Maven Detective: grüner Schnappschuss gespeichert: " + file + " (" + s.getModules().size() + " Module)");
            } catch (IOException | RuntimeException e) {
                LOG.warn("Maven Detective: grüner Schnappschuss nicht gespeichert", e);
            }
        });
    }

    /**
     * Grüne Referenz für „Was hat sich geändert?“ ({@code null}: keine oder Schnappschüsse abgeschaltet);
     * liest Dateien, nicht auf dem EDT aufrufen.
     */
    public @Nullable BuildSnapshot loadGreen() {
        Path dir = projectDir();
        SnapshotStore store = DetectiveSettings.getInstance().snapshotStore();
        try {
            return dir == null || store == null ? null : store.loadGreen(dir, BuildSnapshot.ORIGIN_IDE);
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: grüner Schnappschuss nicht lesbar", e);
            return null;
        }
    }

    private @Nullable SnapshotDiff changesSinceGreen(@Nullable RunConfiguration cfg, @Nullable Boolean offline) {
        Path dir = projectDir();
        SnapshotStore store = DetectiveSettings.getInstance().snapshotStore();
        if (dir == null || store == null) {
            return null;
        }
        try {
            BuildSnapshot current = IdeMaven.snapshot(project, cfg, offline).setSuccessful(false);
            store.saveLatest(dir, current);
            BuildSnapshot green = store.loadGreen(dir, BuildSnapshot.ORIGIN_IDE);
            LOG.info("Maven Detective: roter Lauf abgelegt, grüne Referenz " + (green == null ? "fehlt" : "vom " + green.getCreatedAt()));
            return green == null ? null : SnapshotDiff.compare(green, current);
        } catch (IOException | RuntimeException e) {
            LOG.warn("Maven Detective: Vergleich mit dem letzten grünen Build fehlgeschlagen", e);
            return null;
        }
    }

    /**
     * Preflight mit dem Setup, mit dem die IDE baut (Maven, Runner-JDK, settings.xml der IDE), über den
     * eigenen Nexus aus den Einstellungen, falls eingetragen. Liest
     * Dateien, mit {@code network} auch das Netz – nicht auf dem EDT aufrufen.
     */
    public @NotNull Preflight.Report preflight(boolean network, @NotNull Cancellation cancellation) {
        AnalysisTiming timing = new AnalysisTiming(network ? "Preflight mit Netz" : "Preflight");
        Result r = last;
        BuildSetup setup = IdeMaven.ideSetup(project, r == null ? null : r.configuration());
        Path home = IdeMaven.mavenHome(project);
        if (home != null) {
            setup.setMavenHome(home.toString());
        } else {
            setup.setMavenHome(IdeMaven.cliSetup(project).getMavenHome());   // Wrapper: dessen entpacktes Maven
        }
        Path root = IdeMaven.reactorRoot(project);
        if (root == null) {
            String base = project.getBasePath();
            root = base == null ? Paths.get("").toAbsolutePath() : Paths.get(base);
        }
        String nexus = DetectiveSettings.getInstance().getPreflightNexus();
        timing.step("Setup");
        Preflight.Report report = Preflight.run(root, setup, new Preflight.Options().network(network).nexus(nexus)
                .cancellation(cancellation).host(IdeWsl.host(project)));
        timing.step("Prüfungen");
        timing.done();
        return report;
    }

    /** Ergebnis eines Preflights merken und melden (EDT). */
    public void preflightDone(@NotNull Preflight.Report report) {
        lastPreflight = report;
        for (Listener l : listeners) {
            l.preflightChanged(report);
        }
    }

    /** Letzter Preflight dieser Sitzung, oder {@code null}. */
    public @Nullable Preflight.Report getLastPreflight() {
        return lastPreflight;
    }

    /** IDE gegen Kommandozeile ({@code null}: nicht ermittelbar); liest Dateien, nicht auf dem EDT aufrufen. */
    /** Maven-Einstellungen der IDE für diesen Lauf (samt Maven-Installation); {@code null}, wenn nicht ermittelbar. */
    private @Nullable BuildSetup ideSetup(@Nullable RunConfiguration cfg) {
        try {
            BuildSetup s = IdeMaven.ideSetup(project, cfg);
            if (s.getMavenHome() == null) {
                Path home = IdeMaven.mavenHome(project);
                if (home != null) {
                    s.setMavenHome(home.toString());
                }
            }
            return s;
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Maven-Einstellungen der IDE nicht lesbar", e);
            return null;
        }
    }

    public @Nullable SetupComparison compareSetups(@Nullable RunConfiguration cfg) {
        try {
            return SetupComparison.compare(IdeMaven.ideSetup(project, cfg), IdeMaven.cliSetup(project));
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Umgebungsvergleich fehlgeschlagen", e);
            return null;
        }
    }

    private void publish(Result result, boolean notify, @Nullable String command, long duration) {
        last = result;
        for (Listener l : listeners) {
            l.resultChanged(result);
        }
        if (result.environment() != null) {
            finished(new Run(false, System.currentTimeMillis(), result, result.environment().getRunProfile().getName(),
                    takeCheck(result.environment()), command, duration));
        } else if (!result.diagnoses().isEmpty()) {
            remember(new Run(false, System.currentTimeMillis(), result, null, null, null, duration));
        }
        // Sprechblase nur, wenn das Tool-Window nicht ohnehin zu sehen ist – sonst genügt das Badge;
        // abschaltbar (Einstellungen), das Badge bleibt
        ToolWindow window = Navigator.window(project);
        if (notify && DetectiveSettings.getInstance().isNotifyRedBuild() && !result.diagnoses().isEmpty()
                && (window == null || !window.isVisible())) {
            Diagnosis d = result.diagnoses().get(0);
            NotificationGroupManager.getInstance().getNotificationGroup(TOOL_WINDOW_ID)
                    .createNotification(Html.esc(MavenDetectiveBundle.message("notification.build.failed", d.getCategory())),
                            FixRunner.plainToHtml(d.getCause()),
                            NotificationType.WARNING)
                    .addAction(NotificationAction.createSimple(MavenDetectiveBundle.message("notification.show.diagnosis"),
                            () -> Navigator.buildDoctor(project, BuildDoctorPanel::showLatest)))
                    .notify(project);
        }
    }

    /**
     * Lauf aus der IDE ist samt Analyse fertig: merken, Badge an der Tool-Window-Leiste setzen (rot)
     * oder entfernen (grün), melden (EDT).
     */
    private void finished(Run run) {
        lastRun = run;
        ToolWindow window = Navigator.window(project);
        if (window != null) {
            window.setIcon(run.green() ? DetectiveIcons.TOOL_WINDOW : BADGE.getErrorIcon(true));
        }
        remember(run);
        for (Listener l : listeners) {
            l.runFinished(run);
        }
        runEnded();
    }

    private void remember(Run run) {
        // ältere Einträge ohne Konsole/Prozess und mit gekürztem Log: 20 große Läufe hielten sonst Hunderte MB
        List<Run> older = new ArrayList<>(history);
        history.clear();
        history.addFirst(run);
        for (Run r : older) {
            if (history.size() >= HISTORY_SIZE) {
                break;
            }
            history.addLast(r.slim());
        }
        for (Listener l : listeners) {
            l.historyChanged(run);
        }
        // Banner „Der letzte Build scheiterte an dieser Datei“ in offenen Editoren nachziehen
        EditorNotifications.getInstance(project).updateAllNotifications();
    }

    /** Banner zum Lauf mit diesem Zeitpunkt ausgeblendet. */
    long getBannerDismissed() {
        return bannerDismissed;
    }

    void dismissBanner(long runAt) {
        bannerDismissed = runAt;
        EditorNotifications.getInstance(project).updateAllNotifications();
    }

    /** Prüfung, die der gerade beendete Lauf trägt ({@code null}: keine, etwa ein Build neben dem Neubau). EDT. */
    private @Nullable FixCheck takeCheck(@Nullable ExecutionEnvironment env) {
        return runningChecks.remove(env);
    }

    public @Nullable Path projectDir() {
        String base = project.getBasePath();
        return base == null ? null : Paths.get(base);
    }
}
