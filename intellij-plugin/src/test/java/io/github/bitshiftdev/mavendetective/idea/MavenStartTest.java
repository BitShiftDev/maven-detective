package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.process.OSProcessHandler;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.util.registry.Registry;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.xmlb.XmlSerializerUtil;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.snapshot.Change;
import io.github.bitshiftdev.mavendetective.core.snapshot.SnapshotDiff;
import org.jetbrains.idea.maven.execution.MavenExecutionOptions;
import org.jetbrains.idea.maven.execution.MavenRunConfiguration;
import org.jetbrains.idea.maven.execution.MavenRunConfigurationType;
import org.jetbrains.idea.maven.execution.MavenRunnerParameters;
import org.jetbrains.idea.maven.execution.MavenRunnerSettings;
import org.jetbrains.idea.maven.project.MavenGeneralSettings;
import org.jetbrains.idea.maven.project.MavenInSpecificPath;
import org.jetbrains.idea.maven.project.MavenProjectsManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

/**
 * Was bei Maven ankommt: IntelliJ startet hier wirklich einen Prozess, nur ist {@code bin/mvn} ein Skript, das seine
 * Argumente aufschreibt und mit dem gewünschten Exit-Code endet. Geprüft werden die Neubauten nach Quick-Fixes und der
 * Befehl im Verlauf, für den Start über das Skript und für den alten über Java (Registry {@code maven.use.scripts}).
 */
public class MavenStartTest extends PomFixtureTestCase {

    private static final String USE_SCRIPTS = "maven.use.scripts";

    private Path maven;
    private DetectiveSettings.State settingsBefore;
    private MavenGeneralSettings generalBefore;
    private BuildDoctorService service;
    private int runs;

    /** Das falsche Maven ist ein Shell-Skript. */
    @Override
    protected boolean shouldRunTest() {
        return !SystemInfo.isWindows && super.shouldRunTest();
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        DetectiveSettings settings = DetectiveSettings.getInstance();
        settingsBefore = XmlSerializerUtil.createCopy(settings.getState());
        settings.setSnapshots(false);   // keine Schnappschüsse im echten Home
        settings.setNotifyRedBuild(false);
        maven = root.resolve("maven");
        Files.createDirectories(maven.resolve("bin"));
        Files.writeString(maven.resolve("bin/m2.conf"), "");
        Files.createDirectories(maven.resolve("lib"));
        Files.writeString(maven.resolve("lib/maven-core-3.9.11.jar"), "");   // daran liest der alte Startweg die Version
        exitCode(1);
        Path mvn = maven.resolve("bin/mvn");
        Files.writeString(mvn, """
                #!/bin/sh
                cd '%s'
                printf '%%s\\n' "$@" > args
                printf '%%s' "$MAVEN_BASEDIR" > basedir
                echo '[ERROR] Failed to execute goal'
                exit $(cat exit)
                """.formatted(maven));
        assertTrue(mvn.toFile().setExecutable(true));
        MavenGeneralSettings general = MavenProjectsManager.getInstance(getProject()).getGeneralSettings();
        generalBefore = general.clone();
        general.setMavenHomeType(new MavenInSpecificPath(maven.toString()));
        service = BuildDoctorService.getInstance(getProject());
        writePom("<project/>");
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            DetectiveSettings.getInstance().loadState(settingsBefore);
            XmlSerializerUtil.copyBean(generalBefore, MavenProjectsManager.getInstance(getProject()).getGeneralSettings());
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    private void exitCode(int code) throws IOException {
        Files.writeString(maven.resolve("exit"), String.valueOf(code));
    }

    private MavenGeneralSettings general() {
        return MavenProjectsManager.getInstance(getProject()).getGeneralSettings();
    }

    private RunnerAndConfigurationSettings configuration(String... goals) {
        RunnerAndConfigurationSettings settings = RunManager.getInstance(getProject())
                .createConfiguration("app", MavenRunConfigurationType.class);
        MavenRunConfiguration cfg = (MavenRunConfiguration) settings.getConfiguration();
        cfg.getRunnerParameters().setWorkingDirPath(root.toString());
        cfg.getRunnerParameters().setGoals(List.of(goals));
        MavenRunnerSettings runner = new MavenRunnerSettings();
        runner.setJreName(MavenRunnerSettings.USE_INTERNAL_JAVA);
        cfg.setRunnerSettings(runner);
        return settings;
    }

    private static MavenRunnerParameters parameters(RunnerAndConfigurationSettings settings) {
        return ((MavenRunConfiguration) settings.getConfiguration()).getRunnerParameters();
    }

    private BuildDoctorService.Run start(RunnerAndConfigurationSettings settings) throws Exception {
        var environment = ExecutionEnvironmentBuilder.create(DefaultRunExecutor.getRunExecutorInstance(), settings).build();
        environment.getRunner().execute(environment);
        return nextRun();
    }

    private BuildDoctorService.Run fix(String label, String... params) {
        FixRunner.run(getProject(), FixAction.of(FixAction.REBUILD, label, params), service.getLast());
        return nextRun();
    }

    private BuildDoctorService.Run nextRun() {
        int expected = ++runs;
        PlatformTestUtil.waitWithEventsDispatching("Lauf " + expected,
                () -> service.getHistory().size() == expected && !service.isRunning(), 60);
        return service.getHistory().get(0);
    }

    /** Argumente des letzten Laufs, wie Maven sie bekam. */
    private List<String> arguments() throws IOException {
        return Files.readAllLines(maven.resolve("args"));
    }

    private static int count(List<String> arguments, String option) {
        return Collections.frequency(arguments, option);
    }

    // --- Neubau nach Quick-Fixes ---

    public void testDritterLaufHatDieOptionenBeiderFixes() throws Exception {
        RunnerAndConfigurationSettings saved = configuration("verify");
        start(saved);
        assertEquals(0, count(arguments(), "-am"));

        fix("Neu bauen mit -am", "args", "-am");
        assertEquals(1, count(arguments(), "-am"));

        BuildDoctorService.Run third = fix("Neu bauen mit -U", "args", "-U");
        assertEquals(arguments().toString(), 1, count(arguments(), "-am"));
        assertEquals(arguments().toString(), 1, count(arguments(), "-U"));
        assertEquals("mvn verify -am -U", third.command());

        fix("Neu bauen mit -am", "args", "-am");
        assertEquals("nicht doppelt", 1, count(arguments(), "-am"));
        assertEquals(1, count(arguments(), "-U"));

        assertEquals("gespeicherte Konfiguration", List.of("verify"), parameters(saved).getGoals());
        assertNull(parameters(saved).getCmdOptions());
    }

    public void testNeubauBehaeltOptionenUndMultimodulVerzeichnisDerKonfiguration() throws Exception {
        RunnerAndConfigurationSettings saved = configuration("verify");
        parameters(saved).setCmdOptions("-DskipITs");
        parameters(saved).setMultimoduleDir(root.toString());
        start(saved);
        fix("Neu bauen mit -am", "args", "-am");
        fix("Neu bauen mit -U", "args", "-U");

        for (String option : new String[] {"-DskipITs", "-am", "-U"}) {
            assertEquals(arguments().toString(), 1, count(arguments(), option));
        }
        assertEquals(root.toString(), Files.readString(maven.resolve("basedir")));
        assertEquals("-DskipITs", parameters(saved).getCmdOptions());
        assertEquals(List.of("verify"), parameters(saved).getGoals());
    }

    public void testFixNimmtEineOptionWegUndBehaeltDieAnderen() throws Exception {
        start(configuration("verify", "-o"));
        fix("Neu bauen mit -U", "args", "-U");
        fix("Ohne Offline-Modus neu bauen", "removeArgs", "-o --offline");

        assertEquals(0, count(arguments(), "-o"));
        assertEquals(1, count(arguments(), "-U"));
    }

    public void testNeubauOhneOptionenStartetDenselbenLaufUndMeldetBehoben() throws Exception {
        BuildDoctorService.Run first = start(configuration("verify", "-Pci"));
        List<String> before = arguments();
        exitCode(0);

        BuildDoctorService.Run second = fix("Neu bauen");
        assertEquals(before, arguments());
        assertEquals(first.command(), second.command());
        assertEquals("app", second.name());
        assertTrue(second.green());
        assertEquals("Neu bauen", second.check().fix());
    }

    public void testBehobenAuchNachDemZweitenFixMitOption() throws Exception {
        start(configuration("verify"));
        fix("Neu bauen mit -am", "args", "-am");
        exitCode(0);
        BuildDoctorService.Run third = fix("Neu bauen mit -U", "args", "-U");
        assertTrue(third.green());
        assertEquals("Neu bauen mit -U", third.check().fix());
    }

    // --- Offline im Schnappschuss ---

    /** Wechselt „Was hat sich geändert?“ den Offline-Modus, wenn erst {@code green} und danach {@code red} läuft? */
    private boolean offlineChanged(RunnerAndConfigurationSettings green, Runnable between, RunnerAndConfigurationSettings red)
            throws Exception {
        Path dir = root.resolve("detective");
        DetectiveSettings.getInstance().setSnapshotDir(dir.toString());
        DetectiveSettings.getInstance().setSnapshots(true);
        exitCode(0);
        start(green);
        PlatformTestUtil.waitWithEventsDispatching("grüner Schnappschuss", () -> service.loadGreen() != null, 60);
        between.run();
        exitCode(1);
        start(red);
        SnapshotDiff changes = service.getLast().changes();
        assertNotNull(changes);
        for (Change c : changes.getChanges()) {
            if (c.getArea() == Change.Area.OFFLINE) {
                return true;
            }
        }
        return false;
    }

    /** Alter Startweg: Er übergibt „Work offline“ in jeder IDE-Version. Ohne echtes Maven endet er immer rot. */
    private void passAllSettings() {
        Registry.get(USE_SCRIPTS).setValue(false, getTestRootDisposable());
    }

    /** Das Skript bekommt „Work offline“ erst ab 2026.3; dann ist der Wechsel echt. */
    public void testWorkOfflineOhneUebergabeIstKeinWechsel() throws Exception {
        Registry.get(USE_SCRIPTS).setValue(true, getTestRootDisposable());
        boolean changed = offlineChanged(configuration("verify"), () -> general().setWorkOffline(true), configuration("verify"));
        assertEquals(arguments().contains("--offline"), changed);
    }

    public void testWorkOfflineMitUebergabeIstEinWechsel() throws Exception {
        assertTrue(offlineChanged(configuration("verify"), () -> {
            general().setWorkOffline(true);
            passAllSettings();
        }, configuration("verify")));
    }

    public void testOfflineNurInDenGoalsIstEinWechsel() throws Exception {
        assertTrue(offlineChanged(configuration("verify"), () -> { }, configuration("verify", "-o")));
    }

    public void testEigeneMavenEinstellungenDerKonfigurationZaehlen() throws Exception {
        RunnerAndConfigurationSettings own = configuration("verify");
        MavenGeneralSettings offline = general().clone();
        offline.setWorkOffline(true);
        ((MavenRunConfiguration) own.getConfiguration()).setGeneralSettings(offline);
        assertTrue(offlineChanged(configuration("verify"), this::passAllSettings, own));
    }

    public void testOfflineOhneLesbareKommandozeileNurAusDenGoals() throws Exception {
        general().setWorkOffline(true);
        assertNull(offline(null, "verify"));
        assertEquals(Boolean.TRUE, offline(null, "verify", "--offline"));
        assertEquals(Boolean.FALSE, offline(process("/bin/sh /opt/maven/bin/mvn verify"), "verify"));
        assertEquals(Boolean.TRUE, offline(process("/bin/sh /opt/maven/bin/mvn --offline verify"), "verify"));
    }

    private Boolean offline(ProcessHandler process, String... goals) {
        return IdeMaven.started(getProject(), configuration(goals).getConfiguration(), process).offline();
    }

    // --- Befehl im Verlauf ---

    /** Alle Schalter der Maven-Einstellungen an, dazu Modulauswahl und eine anders benannte POM. */
    private RunnerAndConfigurationSettings everything() throws IOException {
        write(root.resolve("other.xml"), "<project/>");
        MavenGeneralSettings general = general();
        general.setWorkOffline(true);
        general.setAlwaysUpdateSnapshots(true);
        general.setNonRecursive(true);
        general.setPrintErrorStackTraces(true);
        general.setThreads("2");
        general.setFailureBehavior(MavenExecutionOptions.FailureMode.AT_END);
        general.setChecksumPolicy(MavenExecutionOptions.ChecksumPolicy.FAIL);
        RunnerAndConfigurationSettings settings = configuration("verify");
        parameters(settings).setProjectsCmdOptionValues(List.of(":app", ":core"));
        parameters(settings).setPomFileName("other.xml");
        return settings;
    }

    public void testBefehlNenntModuleUndPomUndNurUebergebeneSchalter() throws Exception {
        Registry.get(USE_SCRIPTS).setValue(true, getTestRootDisposable());
        String command = start(everything()).command();

        // „Work offline“ übergibt das Skript erst ab 2026.3
        boolean offline = arguments().contains("--offline");
        assertEquals("mvn verify --projects=:app,:core -f other.xml" + (offline ? " -o" : "") + " -U -N -e -T 2", command);
        assertTrue(arguments().containsAll(List.of("--projects=:app,:core", "-f", "other.xml", "--update-snapshots")));
        assertFalse(arguments().contains("--fail-at-end"));
    }

    public void testBefehlBeimAltenStartwegNenntAlleSchalter() throws Exception {
        Registry.get(USE_SCRIPTS).setValue(false, getTestRootDisposable());
        assertEquals("mvn verify --projects=:app,:core -f other.xml -o -U -N -e -T 2 --fail-at-end --strict-checksums",
                start(everything()).command());
    }

    public void testUeblichePomStehtNichtImBefehl() throws Exception {
        RunnerAndConfigurationSettings settings = configuration("verify");
        parameters(settings).setPomFileName("pom.xml");
        assertEquals("mvn verify", start(settings).command());
    }

    /** IDE ab 2026.3: Das Skript bekommt {@code --offline}. Ohne lesbare Kommandozeile gilt es als nicht übergeben. */
    public void testWorkOfflineStehtNurMitUebergabeImBefehl() throws Exception {
        general().setWorkOffline(true);
        MavenRunConfiguration cfg = (MavenRunConfiguration) configuration("verify").getConfiguration();
        assertEquals("mvn verify -o", IdeMaven.command(getProject(), cfg, process("/bin/sh /opt/maven/bin/mvn --offline verify")));
        assertEquals("mvn verify", IdeMaven.command(getProject(), cfg, process("/bin/sh /opt/maven/bin/mvn verify")));
        assertEquals("mvn verify", IdeMaven.command(getProject(), cfg, null));
    }

    /** Beendeter Prozess, als dessen Kommandozeile die IDE {@code line} nennt. */
    private static ProcessHandler process(String line) throws IOException {
        ProcessHandler handler = new OSProcessHandler(new ProcessBuilder("true").start(), line);
        handler.startNotify();
        assertTrue(handler.waitFor(10_000));
        return handler;
    }
}
