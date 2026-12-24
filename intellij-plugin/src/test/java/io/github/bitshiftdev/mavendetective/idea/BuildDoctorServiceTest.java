package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.Executor;
import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.configurations.RunProfile;
import com.intellij.execution.configurations.RunnerSettings;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessOutputTypes;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.execution.runners.ProgramRunner;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.notification.Notifications;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.xmlb.XmlSerializerUtil;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.preflight.Preflight;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.idea.maven.execution.MavenRunConfiguration;
import org.jetbrains.idea.maven.execution.MavenRunConfigurationType;

import javax.swing.JComponent;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * {@link BuildDoctorService} samt {@link MavenRunListener}: vom Maven-Lauf der IDE (Konsole, Exit-Code) über die
 * Diagnose bis zu Verlauf, letztem Lauf, Badge-Ereignissen, Sprechblase und Editor-Banner; dazu die
 * Fix-und-Prüf-Schleife („Behoben ✓“ bzw. neue Diagnose) und der Abbruch durch den Nutzer.
 */
public class BuildDoctorServiceTest extends PomFixtureTestCase {

    /** Kaputte POM: Regel {@code invalid-pom} mit Beleg auf {@code pom.xml}, Zeile 6. */
    private static final String MALFORMED_LOG = """
            [INFO] Scanning for projects...
            [ERROR] [ERROR] Some problems were encountered while processing the POMs:
            [ERROR] Malformed POM %1$s: Unrecognised tag: 'versoin' (position: START_TAG seen ...</artifactId><versoin>... @6:72)  @ %1$s, line 6, column 72
            [ERROR] The build could not read 1 project -> [Help 1]
            [ERROR]  \s
            [ERROR]   The project fixture:malformed:1.0 (%1$s) has 1 error
            [ERROR]     Malformed POM %1$s: Unrecognised tag: 'versoin' (position: START_TAG seen ...</artifactId><versoin>... @6:72)  @ %1$s, line 6, column 72 -> [Help 2]
            [ERROR]\s
            [ERROR] Re-run Maven using the -X switch to enable full debug logging.
            [INFO] Total time:  1.234 s
            """;

    private static final String POM = """
            <project>
              <modelVersion>4.0.0</modelVersion>
              <groupId>fixture</groupId>
              <artifactId>malformed</artifactId>
              <version>1.0</version>
            </project>
            """;

    private final List<Notification> notes = Collections.synchronizedList(new ArrayList<>());
    private final Events events = new Events();
    private DetectiveSettings.State settingsBefore;
    private BuildDoctorService service;

    /** Was ein Panel vom Service hört. */
    private static final class Events implements BuildDoctorService.Listener {
        final List<BuildDoctorService.Result> results = new ArrayList<>();
        final List<BuildDoctorService.Run> finished = new ArrayList<>();
        final List<BuildDoctorService.Run> history = new ArrayList<>();
        final List<Preflight.Report> preflights = new ArrayList<>();
        int running;

        @Override
        public void resultChanged(BuildDoctorService.Result result) {
            results.add(result);
        }

        @Override
        public void runFinished(@NotNull BuildDoctorService.Run run) {
            finished.add(run);
        }

        @Override
        public void historyChanged(@NotNull BuildDoctorService.Run added) {
            history.add(added);
        }

        @Override
        public void runningChanged() {
            running++;
        }

        @Override
        public void preflightChanged(@NotNull Preflight.Report report) {
            preflights.add(report);
        }
    }

    /** Prozess, dessen Ausgabe und Ende der Test bestimmt. */
    private static final class FakeProcess extends ProcessHandler {
        private int stopCode = 143;

        void print(String text) {
            notifyTextAvailable(text, ProcessOutputTypes.STDOUT);
        }

        void exit(int code) {
            notifyProcessTerminated(code);
        }

        /** Stopp-Knopf: Maven endet mit einem Signal. */
        void stop(int code) {
            stopCode = code;
            destroyProcess();
        }

        @Override
        protected void destroyProcessImpl() {
            notifyProcessTerminated(stopCode);
        }

        @Override
        protected void detachProcessImpl() {
            notifyProcessDetached();
        }

        @Override
        public boolean detachIsDefault() {
            return false;
        }

        @Override
        public OutputStream getProcessInput() {
            return null;
        }
    }

    /** Läuft nie etwas – die Umgebung braucht nur einen Runner. */
    private static final class NoRunner implements ProgramRunner<RunnerSettings> {
        @Override
        public @NotNull String getRunnerId() {
            return "MavenDetectiveTestRunner";
        }

        @Override
        public boolean canRun(@NotNull String executorId, @NotNull RunProfile profile) {
            return true;
        }

        @Override
        public void execute(@NotNull ExecutionEnvironment environment) {
        }
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        DetectiveSettings settings = DetectiveSettings.getInstance();
        settingsBefore = XmlSerializerUtil.createCopy(settings.getState());
        settings.setSnapshots(false);   // keine Schnappschüsse im echten Home
        settings.setNotifyRedBuild(true);
        service = BuildDoctorService.getInstance(getProject());
        service.addListener(events, getTestRootDisposable());
        getProject().getMessageBus().connect(getTestRootDisposable()).subscribe(Notifications.TOPIC, new Notifications() {
            @Override
            public void notify(@NotNull Notification notification) {
                notes.add(notification);
            }
        });
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            DetectiveSettings.getInstance().loadState(settingsBefore);
            MavenDetectiveBundle.useForTests(null);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    private String malformedLog() {
        return MALFORMED_LOG.formatted(root.resolve("pom.xml"));
    }

    private ExecutionEnvironment mavenEnvironment(String name, String... goals) {
        RunnerAndConfigurationSettings settings = RunManager.getInstance(getProject())
                .createConfiguration(name, MavenRunConfigurationType.class);
        MavenRunConfiguration cfg = (MavenRunConfiguration) settings.getConfiguration();
        cfg.getRunnerParameters().setWorkingDirPath(root.toString());
        cfg.getRunnerParameters().setGoals(List.of(goals));
        return environment(cfg);
    }

    /** Woran der Neubau einer Konfiguration mit diesen Goals zu erkennen ist. */
    private IdeMaven.RunKey key(String... goals) {
        return IdeMaven.runKey(IdeMaven.mavenConfiguration(mavenEnvironment("app", goals)));
    }

    private ExecutionEnvironment environment(RunProfile profile) {
        Executor executor = DefaultRunExecutor.getRunExecutorInstance();
        return new ExecutionEnvironmentBuilder(getProject(), executor).runProfile(profile).runner(new NoRunner()).build();
    }

    /** Ein Maven-Lauf aus der IDE: Start, Konsolenausgabe, Ende mit {@code exitCode}. */
    private FakeProcess run(MavenRunListener listener, ExecutionEnvironment env, String output, int exitCode) {
        FakeProcess process = new FakeProcess();
        listener.processStarting(DefaultRunExecutor.EXECUTOR_ID, env, process);
        process.startNotify();
        process.print(output);
        process.exit(exitCode);
        return process;
    }

    private void waitFor(String what, BooleanSupplier condition) {
        PlatformTestUtil.waitWithEventsDispatching(what, condition::getAsBoolean, 60);
    }

    private boolean noted(NotificationType type) {
        synchronized (notes) {
            return notes.stream().anyMatch(n -> n.getType() == type);
        }
    }

    // --- Log aus der Zwischenablage ---

    public void testLogAusDerZwischenablageLandetImVerlaufAberIstKeinLauf() {
        service.analyzeLog(malformedLog(), null, false);
        waitFor("Analyse", () -> !events.results.isEmpty());

        BuildDoctorService.Result result = service.getLast();
        assertSame(events.results.get(0), result);
        assertFalse(result.fromRun());
        assertEquals("invalid-pom", result.diagnoses().get(0).getRuleId());
        assertEquals(1, service.getHistory().size());
        assertTrue(service.getHistory().get(0).fromClipboard());
        assertEquals("aus Total time:", 1234, service.getHistory().get(0).duration());
        assertNull("kein Lauf der IDE: Badge und Banner bleiben", service.getLastRun());
        assertTrue(events.finished.isEmpty());
        assertFalse(service.isRunning());
        assertFalse("ohne notify keine Sprechblase", noted(NotificationType.WARNING));
    }

    public void testLogOhneErkanntenFehlerZeigtDasErgebnisOhneVerlaufseintrag() {
        service.analyzeLog("[INFO] BUILD SUCCESS\n", null, true);
        waitFor("Analyse", () -> !events.results.isEmpty());

        assertNotNull(service.getLast());
        assertTrue(service.getLast().diagnoses().isEmpty());
        assertTrue(service.getHistory().isEmpty());
        assertFalse(noted(NotificationType.WARNING));
    }

    public void testVerlaufHaeltZwanzigEintraegeNeuesteZuerst() {
        for (int i = 0; i < BuildDoctorService.HISTORY_SIZE + 3; i++) {
            int before = events.history.size();
            service.analyzeLog(malformedLog() + "[INFO] Lauf " + i + "\n", null, false);
            waitFor("Analyse " + i, () -> events.history.size() > before);
        }
        List<BuildDoctorService.Run> history = service.getHistory();
        assertEquals(BuildDoctorService.HISTORY_SIZE, history.size());
        assertTrue(history.get(0).result().rawLog().contains("Lauf " + (BuildDoctorService.HISTORY_SIZE + 2)));
        assertTrue(history.get(history.size() - 1).result().rawLog().contains("Lauf 3"));
    }

    // --- Maven-Lauf aus der IDE ---

    public void testRoterLaufWirdDiagnostiziertUndAlsLetzterLaufGemerkt() {
        MavenRunListener listener = new MavenRunListener(getProject());
        ExecutionEnvironment env = mavenEnvironment("app [verify]", "verify");

        run(listener, env, malformedLog(), 1);
        waitFor("Analyse des Laufs", () -> !events.finished.isEmpty());

        BuildDoctorService.Run run = service.getLastRun();
        assertNotNull(run);
        assertSame(events.finished.get(0), run);
        assertFalse(run.green());
        assertFalse(run.fromClipboard());
        assertEquals("app [verify]", run.name());
        assertEquals("invalid-pom", run.ruleId());
        assertNotNull(run.command());
        assertTrue(run.command(), run.command().startsWith("mvn") && run.command().contains("verify"));
        assertTrue("gemessene Dauer", run.duration() >= 0);
        assertSame(env, run.result().environment());
        assertTrue(run.result().fromRun());
        assertEquals(List.of(run), service.getHistory());
        assertFalse("Lauf und Analyse sind fertig", service.isRunning());
        assertTrue("Tool-Window nicht sichtbar: Sprechblase", noted(NotificationType.WARNING));
    }

    public void testSprechblaseLaesstSichAbschalten() {
        DetectiveSettings.getInstance().setNotifyRedBuild(false);
        run(new MavenRunListener(getProject()), mavenEnvironment("app", "verify"), malformedLog(), 1);
        waitFor("Analyse des Laufs", () -> !events.finished.isEmpty());
        assertFalse(noted(NotificationType.WARNING));
    }

    public void testGruenerLaufIstGruenOhneDiagnose() {
        run(new MavenRunListener(getProject()), mavenEnvironment("app [install]", "install"), "[INFO] BUILD SUCCESS\n", 0);
        waitFor("grüner Lauf", () -> !events.finished.isEmpty());

        BuildDoctorService.Run run = service.getLastRun();
        assertTrue(run.green());
        assertNull(run.result());
        assertEquals("app [install]", run.name());
        assertTrue(run.command(), run.command().contains("install"));
        assertNull("grün setzt kein neues Ergebnis", service.getLast());
        assertFalse(service.isRunning());
    }

    /** Konsole (ProcessListener) und Topic (ExecutionListener) melden das Ende: ausgewertet wird es einmal. */
    public void testEndeUeberBeideWegeZaehltEinmal() {
        MavenRunListener listener = new MavenRunListener(getProject());
        ExecutionEnvironment env = mavenEnvironment("app", "verify");
        FakeProcess process = run(listener, env, malformedLog(), 1);
        listener.processTerminated(DefaultRunExecutor.EXECUTOR_ID, env, process, 1);
        waitFor("Analyse des Laufs", () -> !events.finished.isEmpty());
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

        assertEquals(1, events.finished.size());
        assertEquals(1, service.getHistory().size());
    }

    public void testAndereRunKonfigurationenWerdenIgnoriert() {
        RunProfile other = RunManager.getInstance(getProject())
                .createConfiguration("App", com.intellij.execution.application.ApplicationConfigurationType.class).getConfiguration();
        MavenRunListener listener = new MavenRunListener(getProject());
        ExecutionEnvironment env = environment(other);
        FakeProcess process = new FakeProcess();
        listener.processStarting(DefaultRunExecutor.EXECUTOR_ID, env, process);
        process.startNotify();
        process.print(malformedLog());
        process.exit(1);
        listener.processTerminated(DefaultRunExecutor.EXECUTOR_ID, env, process, 1);
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

        assertEquals(0, events.running);
        assertNull(service.getLastRun());
        assertTrue(service.getHistory().isEmpty());
    }

    public void testLaufZaehltAlsLaufendBisZurFertigenAnalyse() {
        MavenRunListener listener = new MavenRunListener(getProject());
        FakeProcess process = new FakeProcess();
        listener.processStarting(DefaultRunExecutor.EXECUTOR_ID, mavenEnvironment("app", "verify"), process);
        process.startNotify();
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
        assertTrue(service.isRunning());
        assertEquals(1, events.running);

        process.print(malformedLog());
        process.exit(1);
        waitFor("Analyse", () -> !events.finished.isEmpty());
        assertFalse(service.isRunning());
        assertEquals("Start und Ende", 2, events.running);
    }

    // --- Fix-und-Prüf-Schleife ---

    public void testGruenerLaufNachDemFixMeldetBehoben() {
        MavenRunListener listener = new MavenRunListener(getProject());
        run(listener, mavenEnvironment("app", "verify"), malformedLog(), 1);
        waitFor("roter Lauf", () -> events.finished.size() == 1);
        BuildDoctorService.Result before = service.getLast();

        service.expectCheck("Tag korrigieren", before, key("verify"));
        assertEquals(new BuildDoctorService.FixCheck("Tag korrigieren", "invalid-pom"), service.getPendingCheck());

        run(listener, mavenEnvironment("app", "verify"), "[INFO] BUILD SUCCESS\n", 0);
        waitFor("grüner Lauf", () -> events.finished.size() == 2);

        BuildDoctorService.Run after = service.getLastRun();
        assertTrue(after.green());
        assertEquals(new BuildDoctorService.FixCheck("Tag korrigieren", "invalid-pom"), after.check());
        assertNull("die Prüfung gehört genau einem Lauf", service.getPendingCheck());
        assertNull("der rote Lauf davor trägt keine Prüfung", service.getHistory().get(1).check());
    }

    public void testRoterLaufNachDemFixTraegtDiePruefungUndDieNeueDiagnose() {
        MavenRunListener listener = new MavenRunListener(getProject());
        service.expectCheck("Neu bauen mit -U", null, key("verify"));
        assertNull("ohne Diagnose davor keine Regel", service.getPendingCheck().previousRule());

        run(listener, mavenEnvironment("app", "verify"), malformedLog(), 1);
        waitFor("roter Lauf", () -> !events.finished.isEmpty());

        BuildDoctorService.Run run = service.getLastRun();
        assertFalse(run.green());
        assertEquals("Neu bauen mit -U", run.check().fix());
        assertEquals("invalid-pom", run.ruleId());
        assertNull(service.getPendingCheck());
    }

    public void testStoppDurchDenNutzerVerwirftDiePruefung() {
        MavenRunListener listener = new MavenRunListener(getProject());
        service.expectCheck("Neu bauen mit -U", null, key("verify"));
        FakeProcess process = new FakeProcess();
        listener.processStarting(DefaultRunExecutor.EXECUTOR_ID, mavenEnvironment("app", "verify"), process);
        process.startNotify();
        process.print("[INFO] Building app\n");
        process.stop(130);
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

        assertNull(service.getPendingCheck());
        assertFalse(service.isRunning());
        assertNull("ein Abbruch ist weder grün noch rot", service.getLastRun());
        assertTrue(service.getHistory().isEmpty());

        run(listener, mavenEnvironment("app", "verify"), "[INFO] BUILD SUCCESS\n", 0);
        waitFor("nächster Lauf", () -> !events.finished.isEmpty());
        assertNull("der nächste Lauf ist keine Prüfung mehr", service.getLastRun().check());
    }

    /** Prüfbericht: Ein Build, der neben dem Neubau läuft, bekam das „Behoben“. */
    public void testFremderLaufBekommtDiePruefungNicht() {
        MavenRunListener listener = new MavenRunListener(getProject());
        service.expectCheck("Tag korrigieren", null, key("verify"));

        run(listener, mavenEnvironment("anderer", "clean"), "[INFO] BUILD SUCCESS\n", 0);
        waitFor("fremder Lauf", () -> events.finished.size() == 1);
        assertNull(service.getLastRun().check());
        assertNotNull("der Neubau steht noch aus", service.getPendingCheck());

        FakeProcess rebuild = new FakeProcess();
        listener.processStarting(DefaultRunExecutor.EXECUTOR_ID, mavenEnvironment("app", "verify"), rebuild);
        rebuild.startNotify();
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
        assertEquals("Tag korrigieren", service.getRunningCheck().fix());

        run(listener, mavenEnvironment("anderer", "clean"), "[INFO] BUILD SUCCESS\n", 0);
        waitFor("zweiter fremder Lauf", () -> events.finished.size() == 2);
        assertNull(service.getLastRun().check());

        rebuild.exit(0);
        waitFor("Neubau", () -> events.finished.size() == 3);
        assertEquals("Tag korrigieren", service.getLastRun().check().fix());
        assertNull(service.getRunningCheck());
    }

    public void testNichtGestarteterNeubauVerwirftDiePruefung() {
        MavenRunListener listener = new MavenRunListener(getProject());
        service.expectCheck("Tag korrigieren", null, key("verify"));
        listener.processNotStarted(DefaultRunExecutor.EXECUTOR_ID, mavenEnvironment("anderer", "clean"));
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
        assertNotNull("ein anderer Lauf startete nicht", service.getPendingCheck());

        listener.processNotStarted(DefaultRunExecutor.EXECUTOR_ID, mavenEnvironment("app", "verify"));
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
        assertNull(service.getPendingCheck());
    }

    // --- ältere Einträge, Abmelden, Preflight ---

    /** Nur der neueste Eintrag hält Konsole und Prozess ({@link ExecutionEnvironment}); ältere werden schlank. */
    public void testAeltereLaeufeGebenIhreAusfuehrungsumgebungFrei() {
        MavenRunListener listener = new MavenRunListener(getProject());
        run(listener, mavenEnvironment("erster", "verify"), malformedLog(), 1);
        waitFor("erster Lauf", () -> events.finished.size() == 1);
        run(listener, mavenEnvironment("zweiter", "verify"), malformedLog(), 1);
        waitFor("zweiter Lauf", () -> events.finished.size() == 2);

        List<BuildDoctorService.Run> history = service.getHistory();
        assertEquals("zweiter", history.get(0).name());
        assertNotNull(history.get(0).result().environment());
        assertEquals("erster", history.get(1).name());
        assertNull(history.get(1).result().environment());
        assertNotNull("neu bauen geht weiter über die Run-Konfiguration", history.get(1).result().configuration());
        assertTrue("bleibt ein Lauf der IDE", history.get(1).result().fromRun());
    }

    public void testListenerMeldetSichMitSeinemParentAb() {
        Disposable parent = Disposer.newDisposable();
        Events late = new Events();
        service.addListener(late, parent);
        Disposer.dispose(parent);

        service.analyzeLog(malformedLog(), null, false);
        waitFor("Analyse", () -> !events.results.isEmpty());
        assertTrue(late.results.isEmpty());
        assertTrue(late.history.isEmpty());
    }

    public void testPreflightPrueftDasProjektDerIdeUndWirdGemeldet() {
        Preflight.Report report = service.preflight(false, Cancellation.NONE);
        assertEquals(root, report.getProject());
        assertFalse(report.isNetworkChecked());
        assertFalse(report.getItems().isEmpty());
        assertNull(service.getLastPreflight());

        service.preflightDone(report);
        assertSame(report, service.getLastPreflight());
        assertEquals(List.of(report), events.preflights);
    }

    // --- Editor-Banner am Ort des Fehlers ---

    public void testBannerErscheintAnDerDateiDesLetztenRotenLaufsBisZumWegklicken() throws Exception {
        MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.GERMAN);
        VirtualFile pom = writePom(POM);
        VirtualFile other = write(root.resolve("other.xml"), "<x/>");
        LastBuildNotificationProvider provider = new LastBuildNotificationProvider();
        assertNull("ohne Lauf kein Banner", provider.collectNotificationData(getProject(), pom));

        service.analyzeLog(malformedLog(), null, false);
        waitFor("Analyse", () -> !events.results.isEmpty());
        assertNull("Zwischenablage: kein Banner", provider.collectNotificationData(getProject(), pom));

        run(new MavenRunListener(getProject()), mavenEnvironment("app", "verify"), malformedLog(), 1);
        waitFor("roter Lauf", () -> !events.finished.isEmpty());

        Function<? super FileEditor, ? extends JComponent> banner = provider.collectNotificationData(getProject(), pom);
        assertNotNull(banner);
        FileEditor editor = FileEditorManager.getInstance(getProject()).openFile(pom, false)[0];
        JComponent panel = banner.apply(editor);
        assertNotNull(panel);
        assertNull("andere Datei", provider.collectNotificationData(getProject(), other));

        service.dismissBanner(service.getLastRun().at());
        assertNull("weggeklickt", provider.collectNotificationData(getProject(), pom));
    }

    public void testGruenerLaufNimmtDasBanner() throws Exception {
        VirtualFile pom = writePom(POM);
        MavenRunListener listener = new MavenRunListener(getProject());
        run(listener, mavenEnvironment("app", "verify"), malformedLog(), 1);
        waitFor("roter Lauf", () -> events.finished.size() == 1);
        assertNotNull(new LastBuildNotificationProvider().collectNotificationData(getProject(), pom));

        run(listener, mavenEnvironment("app", "verify"), "[INFO] BUILD SUCCESS\n", 0);
        waitFor("grüner Lauf", () -> events.finished.size() == 2);
        assertNull(new LastBuildNotificationProvider().collectNotificationData(getProject(), pom));
    }
}
