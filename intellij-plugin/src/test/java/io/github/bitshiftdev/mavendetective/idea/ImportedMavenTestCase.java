package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.ExecutionListener;
import com.intellij.execution.ExecutionManager;
import com.intellij.execution.Executor;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.process.BaseProcessHandler;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.projectRoots.JavaSdk;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.idea.maven.buildtool.MavenSyncSpec;
import org.jetbrains.idea.maven.execution.MavenRunner;
import org.jetbrains.idea.maven.execution.MavenRunnerSettings;
import org.jetbrains.idea.maven.project.MavenProjectsManager;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Ein importiertes Projekt: {@code root} mit {@code core}, {@code group} ({@code g1}, {@code g2}), {@code app} und im
 * Profil {@code extra} dem Modul {@code tools}; {@code outside} ist ein eigener Build.
 */
abstract class ImportedMavenTestCase extends FakeMavenTestCase {

    /** Kommandozeile jedes gestarteten Prozesses, die jüngste zuletzt. */
    final List<String> lines = new ArrayList<>();
    /** Womit jeder davon gestartet ist: {@code Run} oder {@code Debug}. */
    final List<String> executors = new ArrayList<>();
    final List<ProcessHandler> handlers = new ArrayList<>();
    private MavenRunnerSettings runnerBefore;
    Executor run;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        run = DefaultRunExecutor.getRunExecutorInstance();
        MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.ENGLISH);
        MavenRunnerSettings runner = MavenRunner.getInstance(getProject()).getSettings();
        runnerBefore = runner.clone();
        runner.setJreName(MavenRunnerSettings.USE_INTERNAL_JAVA);
        importSample();
        getProject().getMessageBus().connect(getTestRootDisposable()).subscribe(ExecutionManager.EXECUTION_TOPIC, new ExecutionListener() {
            @Override
            public void processStarting(@NotNull String executorId, @NotNull ExecutionEnvironment env, @NotNull ProcessHandler handler) {
                executors.add(executorId);
                handlers.add(handler);
                lines.add(((BaseProcessHandler<?>) handler).getCommandLine());
            }
        });
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            MavenDetectiveBundle.useForTests(null);
            MavenRunner.getInstance(getProject()).loadState(runnerBefore);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    /** {@code false}: Die IDE kennt die POMs, hat sie aber noch nicht geladen; das macht der Test mit {@link #sync}. */
    boolean importsOnSetUp() {
        return true;
    }

    private void importSample() throws IOException {
        VirtualFile rootPom = module("", "root", "pom", "core", "group", "app");
        module("core", "core", "jar");
        module("group", "group", "pom", "g1", "g2");
        module("group/g1", "g1", "jar");
        module("group/g2", "g2", "jar");
        module("app", "app", "jar");
        module("tools", "tools", "jar");
        VirtualFile outside = module("outside", "outside", "jar");
        MavenProjectsManager manager = MavenProjectsManager.getInstance(getProject());
        manager.initForTests();
        manager.addManagedFilesOrUnignoreNoUpdate(List.of(rootPom, outside));
        if (importsOnSetUp()) {
            sync(7);
        }
    }

    /** Importiert bis zum Ende: Unterwegs fehlen Module aus Profilen zeitweise wieder. */
    void sync(int modules) {
        MavenProjectsManager manager = MavenProjectsManager.getInstance(getProject());
        AtomicBoolean ended = new AtomicBoolean();
        IdeMaven.onLoading(getProject(), getTestRootDisposable(), loading -> ended.set(!loading));
        manager.scheduleUpdateAllMavenProjects(MavenSyncSpec.full("Test"));
        PlatformTestUtil.waitWithEventsDispatching("Import", ended::get, 90);
        assertEquals(modules, manager.getProjects().size());
    }

    VirtualFile module(String directory, String artifactId, String packaging, String... modules) throws IOException {
        StringBuilder pom = new StringBuilder("<project><modelVersion>4.0.0</modelVersion>");
        if (directory.isEmpty()) {
            pom.append("<groupId>test</groupId><version>1.0</version>");
        } else {
            pom.append("<parent><groupId>test</groupId><artifactId>").append(directory.startsWith("group/") ? "group" : "root")
                    .append("</artifactId><version>1.0</version></parent>");
        }
        pom.append("<artifactId>").append(artifactId).append("</artifactId><packaging>").append(packaging).append("</packaging>");
        if (modules.length > 0) {
            pom.append("<modules>");
            for (String m : modules) {
                pom.append("<module>").append(m).append("</module>");
            }
            pom.append("</modules>");
        }
        if (directory.isEmpty()) {
            pom.append("<profiles><profile><id>extra</id><modules><module>tools</module></modules></profile></profiles>");
        }
        return write(root.resolve(directory).resolve("pom.xml"), pom.append("</project>").toString());
    }

    Path pom(String directory) {
        return root.resolve(directory).resolve("pom.xml");
    }

    /** Ohne JDK des Projekts verbindet IntelliJ den Debugger nicht. */
    void projectJdk() {
        Sdk jdk = JavaSdk.getInstance().createJdk("test", System.getProperty("java.home"), false);
        WriteAction.run(() -> {
            ProjectJdkTable.getInstance().addJdk(jdk, getTestRootDisposable());
            ProjectRootManager.getInstance(getProject()).setProjectSdk(jdk);
        });
    }
}
