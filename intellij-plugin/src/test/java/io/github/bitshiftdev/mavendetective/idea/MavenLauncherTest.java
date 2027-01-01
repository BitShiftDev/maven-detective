package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.ExecutionListener;
import com.intellij.execution.ExecutionManager;
import com.intellij.execution.Executor;
import com.intellij.execution.RunManager;
import com.intellij.execution.executors.DefaultDebugExecutor;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.process.BaseProcessHandler;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.projectRoots.JavaSdk;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.util.registry.Registry;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import io.github.bitshiftdev.mavendetective.idea.LaunchSwitches.State;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.idea.maven.buildtool.MavenSyncSpec;
import org.jetbrains.idea.maven.execution.MavenExecutionOptions;
import org.jetbrains.idea.maven.execution.MavenRunConfiguration;
import org.jetbrains.idea.maven.execution.MavenRunner;
import org.jetbrains.idea.maven.execution.MavenRunnerSettings;
import org.jetbrains.idea.maven.model.MavenExplicitProfiles;
import org.jetbrains.idea.maven.project.BundledMaven3;
import org.jetbrains.idea.maven.project.MavenGeneralSettings;
import org.jetbrains.idea.maven.project.MavenProjectsManager;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Vom Befehl bis zum Prozess, auf einem importierten Projekt: {@code root} mit {@code core}, {@code group} ({@code g1},
 * {@code g2}), {@code app} und im Profil {@code extra} dem Modul {@code tools}; {@code outside} ist ein eigener Build.
 */
public class MavenLauncherTest extends FakeMavenTestCase {

    /** Kommandozeile jedes gestarteten Prozesses, die jüngste zuletzt. */
    private final List<String> lines = new ArrayList<>();
    private MavenRunnerSettings runnerBefore;
    private Executor run;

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
        sync(7);
    }

    /** Importiert bis zum Ende: Unterwegs fehlen Module aus Profilen zeitweise wieder. */
    private void sync(int modules) {
        MavenProjectsManager manager = MavenProjectsManager.getInstance(getProject());
        AtomicBoolean ended = new AtomicBoolean();
        IdeMaven.onLoading(getProject(), getTestRootDisposable(), loading -> ended.set(!loading));
        manager.scheduleUpdateAllMavenProjects(MavenSyncSpec.full("Test"));
        PlatformTestUtil.waitWithEventsDispatching("Import", ended::get, 90);
        assertEquals(modules, manager.getProjects().size());
    }

    private VirtualFile module(String directory, String artifactId, String packaging, String... modules) throws IOException {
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

    private Path pom(String directory) {
        return root.resolve(directory).resolve("pom.xml");
    }

    private LaunchRequest request(String command, LaunchTarget target, LaunchSwitches switches, String... directories) {
        List<Path> poms = new ArrayList<>();
        for (String d : directories) {
            poms.add(pom(d));
        }
        return new LaunchRequest(MavenLauncher.split(command), target, poms, switches, Map.of(), Map.of());
    }

    private LaunchPlan plan(LaunchRequest request) throws Exception {
        return ApplicationManager.getApplication().executeOnPooledThread(() -> MavenLauncher.plan(getProject(), request, null))
                .get(60, TimeUnit.SECONDS);
    }

    private LaunchPlan.Ready ready(LaunchRequest request) throws Exception {
        return assertInstanceOf(plan(request), LaunchPlan.Ready.class);
    }

    /** Startet und prüft: Der Plan zeigt, was im Verlauf steht, was die Run-Konfiguration hat und was Maven bekommt. */
    private BuildDoctorService.Run startAsShown(LaunchPlan.Ready plan, Executor executor) throws Exception {
        assertTrue(MavenLauncher.start(getProject(), plan, executor));
        BuildDoctorService.Run finished = nextRun();
        assertEquals(plan.command(), finished.command());
        assertEquals(plan.name(), finished.name());
        List<String> arguments = arguments();
        int from = arguments.indexOf(plan.goals().get(0));
        assertEquals(plan.goals(), arguments.subList(from, from + plan.goals().size()));
        return finished;
    }

    // --- Angezeigt ist gestartet ---

    public void testJedesZielStartetWasDerPlanZeigt() throws Exception {
        for (LaunchTarget target : LaunchTarget.values()) {
            for (String[] modules : new String[][] {{"core"}, {"group"}, {"group/g1"}, {"core", "app"}, {""}, {"outside"}}) {
                LaunchPlan.Ready plan = ready(request("install", target, LaunchSwitches.CONFIGURED, modules));
                startAsShown(plan, run);
                assertEquals(root.resolve(modules[0].equals("outside") ? "outside" : "").toString(), directory());
            }
        }
        assertEquals("keine gespeicherte Run-Konfiguration", List.of(), RunManager.getInstance(getProject()).getAllSettings());
    }

    public void testJederSchalterStartetWasDerPlanZeigtUndLaesstDieEinstellungen() throws Exception {
        MavenRunnerSettings runner = MavenRunner.getInstance(getProject()).getSettings();
        for (boolean configured : new boolean[] {true, false}) {
            general().setWorkOffline(configured);
            general().setAlwaysUpdateSnapshots(configured);
            runner.setSkipTests(configured);
            MavenGeneralSettings generalBefore = general().clone();
            MavenRunnerSettings before = runner.clone();
            for (State state : State.values()) {
                for (LaunchSwitches switches : List.of(new LaunchSwitches(state, State.OFF, State.OFF),
                        new LaunchSwitches(State.OFF, state, State.OFF), new LaunchSwitches(State.OFF, State.OFF, state))) {
                    LaunchRequest request = request("verify", LaunchTarget.MODULE, switches, "app");
                    startAsShown(ready(request), run);
                    boolean on = state == State.ON || state == State.CONFIGURED && configured;
                    List<String> arguments = arguments();
                    assertEquals(on && switches.skipTests() == state ? 1 : 0, startingWith(arguments, "-DskipTests"));
                    assertEquals(on && switches.offline() == state ? 1 : 0, count(arguments, "-o") + count(arguments, "--offline"));
                    assertEquals(on && switches.updateSnapshots() == state ? 1 : 0, count(arguments, "-U") + count(arguments, "--update-snapshots"));
                    assertEquals(List.of("verify"), request.command());
                }
            }
            assertEquals(generalBefore, general());
            assertEquals(before, runner);
        }
    }

    private static int startingWith(List<String> arguments, String prefix) {
        int n = 0;
        for (String a : arguments) {
            n += a.startsWith(prefix) ? 1 : 0;
        }
        return n;
    }

    public void testFehlerverhaltenUndPruefsummenAufBeidenStartwegen() throws Exception {
        for (boolean script : new boolean[] {true, false}) {
            Registry.get(USE_SCRIPTS).setValue(script, getTestRootDisposable());
            for (String own : new String[] {"", "-ff", "-fae", "-fn", "--fail-fast", "--fail-at-end", "--fail-never"}) {
                for (MavenExecutionOptions.FailureMode mode : MavenExecutionOptions.FailureMode.values()) {
                    if (own.isEmpty() || mode == other(own)) {
                        general().setFailureBehavior(mode);
                        onlyOne(own, mode.getCommandLineOption(), "-ff", "-fae", "-fn", "--fail-fast", "--fail-at-end", "--fail-never");
                        assertEquals(mode, general().getFailureBehavior());
                    }
                }
            }
            general().setFailureBehavior(MavenExecutionOptions.FailureMode.NOT_SET);
            for (String own : new String[] {"", "-C", "-c", "--strict-checksums", "--lax-checksums"}) {
                for (MavenExecutionOptions.ChecksumPolicy policy : MavenExecutionOptions.ChecksumPolicy.values()) {
                    boolean strict = own.equals("-C") || own.equals("--strict-checksums");
                    if (own.isEmpty() || policy == (strict ? MavenExecutionOptions.ChecksumPolicy.WARN : MavenExecutionOptions.ChecksumPolicy.FAIL)) {
                        general().setChecksumPolicy(policy);
                        onlyOne(own, policy.getCommandLineOption(), "-C", "-c", "--strict-checksums", "--lax-checksums");
                        assertEquals(policy, general().getChecksumPolicy());
                    }
                }
            }
            general().setChecksumPolicy(MavenExecutionOptions.ChecksumPolicy.NOT_SET);
        }
    }

    /** Eine Einstellung, die etwas anderes sagt als der Schalter im Befehl. */
    private static MavenExecutionOptions.FailureMode other(String own) {
        return own.equals("-ff") || own.equals("--fail-fast") ? MavenExecutionOptions.FailureMode.NEVER : MavenExecutionOptions.FailureMode.FAST;
    }

    /** Von den Schaltern {@code all} kommt genau der aus dem Befehl an, ohne einen im Befehl der eingestellte. */
    private void onlyOne(String own, String configured, String... all) throws Exception {
        LaunchPlan.Ready plan = ready(request(("verify " + own).trim(), LaunchTarget.ROOT, LaunchSwitches.CONFIGURED, ""));
        assertTrue(MavenLauncher.start(getProject(), plan, run));
        BuildDoctorService.Run finished = nextRun();
        String expected = own.isEmpty() ? configured : own;
        assertEquals(("mvn verify " + expected).trim(), plan.command());
        assertEquals(plan.command(), finished.command());
        List<String> passed = new ArrayList<>();
        for (String word : lines.get(lines.size() - 1).split(" ")) {
            if (List.of(all).contains(word)) {
                passed.add(word);
            }
        }
        assertEquals(expected.isEmpty() ? List.of() : List.of(expected), passed);
    }

    // --- Build Doctor, Run und Debug, Neubau ---

    /** Ohne JDK des Projekts verbindet IntelliJ den Debugger nicht. */
    private void projectJdk() {
        Sdk jdk = JavaSdk.getInstance().createJdk("test", System.getProperty("java.home"), false);
        WriteAction.run(() -> {
            ProjectJdkTable.getInstance().addJdk(jdk, getTestRootDisposable());
            ProjectRootManager.getInstance(getProject()).setProjectSdk(jdk);
        });
    }

    public void testRoteUndGrueneLaeufeMitRunUndDebug() throws Exception {
        projectJdk();
        LaunchPlan.Ready plan = ready(request("verify", LaunchTarget.MODULE, LaunchSwitches.CONFIGURED, "app"));
        for (Executor executor : new Executor[] {run, DefaultDebugExecutor.getDebugExecutorInstance()}) {
            exitCode(1);
            assertFalse(startAsShown(plan, executor).green());
            exitCode(0);
            assertTrue(startAsShown(plan, executor).green());
        }
        assertEquals(4, service.getHistory().size());
        assertEquals(List.of(), RunManager.getInstance(getProject()).getAllSettings());
    }

    public void testNeubauBehaeltModulProfileSchalterUndNamen() throws Exception {
        general().setFailureBehavior(MavenExecutionOptions.FailureMode.AT_END);
        LaunchSwitches switches = new LaunchSwitches(State.ON, State.ON, State.CONFIGURED);
        LaunchPlan.Ready plan = ready(request("verify -Pci", LaunchTarget.MODULE, switches, "app"));
        startAsShown(plan, run);
        assertEquals("app: verify -Pci", plan.name());

        BuildDoctorService.Run second = fix("Neu bauen mit -am", "args", "-am");
        assertEquals("app: verify -Pci", second.name());
        assertEquals("mvn verify -pl :app -DskipTests -o --fail-at-end -am -Pci", second.command());
        for (String option : new String[] {"-pl", ":app", "-am", "-DskipTests", "-o", "--fail-at-end"}) {
            assertEquals(option, 1, count(arguments(), option));
        }
        BuildDoctorService.Run third = fix("Neu bauen mit -U", "args", "-U");
        assertEquals("app: verify -Pci", third.name());
        assertEquals(1, count(arguments(), "-am"));

        BuildDoctorService.Run online = fix("Ohne Offline-Modus neu bauen", "removeArgs", "-o --offline");
        assertEquals("app: verify -Pci", online.name());
        assertEquals(0, count(arguments(), "-o"));

        BuildDoctorService.Run same = fix("Neu bauen");
        assertEquals("app: verify -Pci", same.name());
        assertEquals(online.command(), same.command());
        assertEquals(List.of(), RunManager.getInstance(getProject()).getAllSettings());
    }

    // --- Stand der IDE ---

    /**
     * Mit dem mitgelieferten Maven: Module aus Profilen liest erst der zweite Schritt des Imports, und der startet eins.
     * {@code validate} ohne Plugins braucht kein Netz.
     */
    public void testModulAusEinemImportProfil() throws Exception {
        general().setMavenHomeType(BundledMaven3.INSTANCE);
        general().setWorkOffline(true);
        MavenProjectsManager manager = MavenProjectsManager.getInstance(getProject());
        manager.setExplicitProfiles(new MavenExplicitProfiles(List.of("extra")));
        sync(8);

        LaunchPlan.Ready plan = ready(request("validate", LaunchTarget.MODULE, LaunchSwitches.CONFIGURED, "tools"));
        assertEquals("mvn validate -pl :tools -o -Pextra", plan.command());
        assertTrue(MavenLauncher.start(getProject(), plan, run));
        BuildDoctorService.Run finished = nextRun();
        assertTrue(lines.toString(), finished.green());
        assertEquals(plan.command(), finished.command());
    }

    public void testModulZuEinerDatei() throws Exception {
        VirtualFile source = write(root.resolve("group/g1/src/main/java/A.java"), "class A { }");
        VirtualFile inRoot = write(root.resolve("notes.txt"), "");
        assertEquals(pom("group/g1"), pomOf(source));
        assertEquals(pom("group/g1"), pomOf(source.getParent().getParent().getParent().getParent()));
        assertEquals(pom("app"), pomOf(write(pom("app"), "<project/>")));
        assertEquals(pom(""), pomOf(inRoot));
        assertNull(pomOf(write(root.getParent().resolve(root.getFileName() + "-elsewhere/x.txt"), "")));
    }

    private Path pomOf(VirtualFile file) throws Exception {
        return ApplicationManager.getApplication().executeOnPooledThread(() -> IdeMaven.pomOf(getProject(), file)).get(60, TimeUnit.SECONDS);
    }

    public void testKlasseAusDerOffenenDatei() throws Exception {
        VirtualFile file = write(root.resolve("core/src/test/java/ATest.java"), "class ATest { void works() { } }");
        LaunchRequest request = request("test -Dtest=$fullClassWithMethod$", LaunchTarget.MODULE, LaunchSwitches.CONFIGURED, "core");
        LaunchPlan plan = ApplicationManager.getApplication().executeOnPooledThread(
                () -> MavenLauncher.plan(getProject(), request, new MavenLauncher.Caret(file, 25))).get(60, TimeUnit.SECONDS);
        startAsShown(assertInstanceOf(plan, LaunchPlan.Ready.class), run);
        assertTrue(arguments().contains("-Dtest=ATest#works"));
        assertInstanceOf(plan(request), LaunchPlan.Blocked.class);
    }

    // --- Vertrauen und Speichern ---

    public void testNachfrageBeiNichtVertrautemProjekt() throws Exception {
        LaunchPlan.Ready plan = ready(request("install", LaunchTarget.ROOT, LaunchSwitches.CONFIGURED, ""));
        AtomicInteger asked = new AtomicInteger();
        TrustedProjects.setProjectTrusted(getProject(), false);
        try {
            TestDialogManager.setTestDialog(message -> {
                asked.incrementAndGet();
                return Messages.NO;
            }, getTestRootDisposable());
            assertFalse(MavenLauncher.start(getProject(), plan, run));
            assertEquals(1, asked.get());
            assertEquals(List.of(), lines);

            TestDialogManager.setTestDialog(message -> Messages.YES, getTestRootDisposable());
            startAsShown(plan, run);
        } finally {
            TrustedProjects.setProjectTrusted(getProject(), true);
        }
    }

    public void testUngespeicherteAenderungenSindVorherGespeichert() throws Exception {
        VirtualFile file = write(root.resolve("core/src/main/java/A.java"), "class A { }");
        Document document = FileDocumentManager.getInstance().getDocument(file);
        WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText("class B { }"));
        assertEquals(1, FileDocumentManager.getInstance().getUnsavedDocuments().length);
        projectJdk();
        for (Executor executor : new Executor[] {run, DefaultDebugExecutor.getDebugExecutorInstance()}) {
            WriteCommandAction.runWriteCommandAction(getProject(), () -> document.insertString(0, " "));
            startAsShown(ready(request("install", LaunchTarget.ROOT, LaunchSwitches.CONFIGURED, "")), executor);
            assertEquals(0, FileDocumentManager.getInstance().getUnsavedDocuments().length);
        }
    }
}
