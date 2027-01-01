package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.util.xmlb.XmlSerializerUtil;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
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
 * IntelliJ startet hier wirklich einen Prozess, nur ist {@code bin/mvn} ein Skript, das seine Argumente aufschreibt und
 * mit dem gewünschten Exit-Code endet.
 */
abstract class FakeMavenTestCase extends PomFixtureTestCase {

    /** Registry: an = Start über das {@code mvn}-Skript, aus = alter Weg über Java. */
    static final String USE_SCRIPTS = "maven.use.scripts";

    Path maven;
    private DetectiveSettings.State settingsBefore;
    private MavenGeneralSettings generalBefore;
    BuildDoctorService service;
    private BuildDoctorService.Run previous;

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
                dir=$(pwd)
                cd '%s'
                printf '%%s\\n' "$@" > args
                printf '%%s' "$MAVEN_BASEDIR" > basedir
                printf '%%s' "$dir" > directory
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

    void exitCode(int code) throws IOException {
        Files.writeString(maven.resolve("exit"), String.valueOf(code));
    }

    MavenGeneralSettings general() {
        return MavenProjectsManager.getInstance(getProject()).getGeneralSettings();
    }

    RunnerAndConfigurationSettings configuration(String... goals) {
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

    static MavenRunnerParameters parameters(RunnerAndConfigurationSettings settings) {
        return ((MavenRunConfiguration) settings.getConfiguration()).getRunnerParameters();
    }

    BuildDoctorService.Run start(RunnerAndConfigurationSettings settings) throws Exception {
        var environment = ExecutionEnvironmentBuilder.create(DefaultRunExecutor.getRunExecutorInstance(), settings).build();
        environment.getRunner().execute(environment);
        return nextRun();
    }

    BuildDoctorService.Run fix(String label, String... params) {
        FixRunner.run(getProject(), FixAction.of(FixAction.REBUILD, label, params), service.getLast());
        return nextRun();
    }

    /** Wartet auf das Ende des eben gestarteten Laufs. Nicht über die Länge des Verlaufs, die ist begrenzt. */
    BuildDoctorService.Run nextRun() {
        PlatformTestUtil.waitWithEventsDispatching("Ende des Laufs",
                () -> !service.getHistory().isEmpty() && service.getHistory().get(0) != previous && !service.isRunning(), 60);
        previous = service.getHistory().get(0);
        return previous;
    }

    /** Argumente des letzten Laufs, wie Maven sie bekam. */
    List<String> arguments() throws IOException {
        return Files.readAllLines(maven.resolve("args"));
    }

    /** Ordner, in dem der letzte Lauf gestartet ist. */
    String directory() throws IOException {
        return Files.readString(maven.resolve("directory"));
    }

    static int count(List<String> arguments, String option) {
        return Collections.frequency(arguments, option);
    }
}
