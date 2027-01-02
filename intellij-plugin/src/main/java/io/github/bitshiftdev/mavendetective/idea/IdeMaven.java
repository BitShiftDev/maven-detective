package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.Executor;
import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.process.BaseProcessHandler;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.ide.projectView.impl.nodes.NamedLibraryElement;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.externalSystem.service.project.trusted.ExternalSystemTrustedProjectDialog;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.util.Computable;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VirtualFile;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.base.MavenVersion;
import io.github.bitshiftdev.mavendetective.core.deps.PomFetcher;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.env.BuildSetup;
import io.github.bitshiftdev.mavendetective.core.env.RunArguments;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.snapshot.BuildSnapshot;
import io.github.bitshiftdev.mavendetective.core.snapshot.DeclaredVersions;
import io.github.bitshiftdev.mavendetective.core.snapshot.SnapshotStore;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;
import org.jetbrains.idea.maven.execution.MavenExecutionOptions;
import org.jetbrains.idea.maven.execution.MavenExternalParameters;
import org.jetbrains.idea.maven.execution.MavenRunConfiguration;
import org.jetbrains.idea.maven.execution.MavenRunConfigurationType;
import org.jetbrains.idea.maven.execution.MavenRunner;
import org.jetbrains.idea.maven.execution.MavenRunnerParameters;
import org.jetbrains.idea.maven.execution.MavenRunnerSettings;
import org.jetbrains.idea.maven.model.MavenArtifact;
import org.jetbrains.idea.maven.model.MavenArtifactNode;
import org.jetbrains.idea.maven.model.MavenArtifactState;
import org.jetbrains.idea.maven.model.MavenConstants;
import org.jetbrains.idea.maven.model.MavenId;
import org.jetbrains.idea.maven.model.MavenPlugin;
import org.jetbrains.idea.maven.model.MavenRemoteRepository;
import org.jetbrains.idea.maven.navigator.MavenProjectsNavigator;
import org.jetbrains.idea.maven.project.MavenGeneralSettings;
import org.jetbrains.idea.maven.project.MavenHomeType;
import org.jetbrains.idea.maven.project.MavenImportListener;
import org.jetbrains.idea.maven.project.MavenProject;
import org.jetbrains.idea.maven.project.MavenProjectsManager;
import org.jetbrains.idea.maven.project.MavenSyncListener;
import org.jetbrains.idea.maven.project.MavenWrapper;
import org.jetbrains.idea.maven.project.StaticResolvedMavenHomeType;
import org.jetbrains.idea.maven.utils.MavenArtifactUtil;
import org.jetbrains.idea.maven.utils.MavenDataKeys;
import org.jetbrains.idea.maven.utils.MavenPluginInfo;
import org.jetbrains.idea.maven.utils.MavenUtil;
import org.jetbrains.idea.maven.utils.actions.MavenActionUtil;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Adapter-Schicht zu IntelliJs Maven-Plugin. Alles, was dessen (teils interne) API anfasst, steht
 * hier – ändert sich die API mit einer IDE-Version, ist nur diese Klasse betroffen. Jede Methode
 * fängt Fehler ab und liefert dann weniger statt gar nichts.
 */
final class IdeMaven {

    private static final Logger LOG = Logger.getInstance(IdeMaven.class);

    /** Tool-Window „Maven“ der IDE. */
    static final String TOOL_WINDOW_ID = MavenProjectsNavigator.TOOL_WINDOW_ID;

    /**
     * Nur für Plattform-Tests: Maven-Modell ohne echten Import. Ein Test-Projekt kennt kein Maven-Projekt
     * (ein Import bräuchte Netz und einen Maven-Server); gesetzt, liefern {@link #pom}, {@link #reactorRoot}
     * und {@link #localRepository} diese Werte, und {@link #reimport} merkt sich die Dateien, statt zu importieren.
     *
     * @param pom        POM jedes Moduls
     * @param reimported hier landen die Dateien jedes angestoßenen Imports
     */
    record TestModel(@NotNull Path root, @NotNull Path localRepository, @NotNull Path pom, @NotNull List<VirtualFile> reimported) {
    }

    private static volatile @Nullable TestModel testModel;

    private IdeMaven() {
    }

    /** Ersetzt das Maven-Modell, bis {@code parent} entsorgt wird. */
    @TestOnly
    static void useForTests(@NotNull TestModel model, @NotNull Disposable parent) {
        testModel = model;
        Disposer.register(parent, () -> testModel = null);
    }

    /** Nur für Plattform-Tests: Module und ihre Bäume; {@code trees} läuft auf dem Hintergrund-Thread und darf warten. */
    record TestTrees(@NotNull List<ModuleRef> modules, @NotNull Function<Path, @Nullable DepNode> trees) {
    }

    private static volatile @Nullable TestTrees testTrees;

    @TestOnly
    static void useTreesForTests(@NotNull TestTrees model, @NotNull Disposable parent) {
        testTrees = model;
        Disposer.register(parent, () -> testTrees = null);
    }

    /**
     * Lesezugriff auf das Modell. {@code ReadAction.compute} ist ab 2026.2 veraltet, der Ersatz
     * {@code ReadAction.computeBlocking} fehlt aber in 2025.3 (since-build 253);
     * {@code Application.runReadAction} gibt es in beiden und ist nicht veraltet.
     */
    static <T> T read(@NotNull Supplier<T> action) {
        return ApplicationManager.getApplication().runReadAction((Computable<T>) action::get);
    }

    // ------------------------------------------------------------------ Läufe

    private static @Nullable MavenRunConfiguration maven(@Nullable RunConfiguration run) {
        return run instanceof MavenRunConfiguration m ? m : null;
    }

    /** Ist das ein Maven-Lauf (Run-Konfiguration des Maven-Plugins)? */
    static boolean isMavenRun(@Nullable ExecutionEnvironment env) {
        return env != null && env.getRunProfile() instanceof MavenRunConfiguration;
    }

    /** Run-Konfiguration eines Maven-Laufs, sonst {@code null}. */
    static @Nullable RunConfiguration mavenConfiguration(@Nullable ExecutionEnvironment env) {
        return env != null && env.getRunProfile() instanceof MavenRunConfiguration m ? m : null;
    }

    /**
     * Was beim Start eines Maven-Laufs feststand und sich später nicht mehr ablesen lässt.
     *
     * @param command Befehl, wie ihn der Verlauf zeigt; {@code null}: nicht bekannt
     * @param offline hat Maven {@code -o} bzw. {@code --offline} bekommen? {@code null}: nicht bekannt
     */
    record StartedRun(@Nullable String command, @Nullable Boolean offline) {

        static final StartedRun UNKNOWN = new StartedRun(null, null);
    }

    /** Liest Befehl und Offline-Schalter am gestarteten Prozess ab. */
    static @NotNull StartedRun started(@NotNull Project project, @Nullable RunConfiguration run, @Nullable ProcessHandler process) {
        MavenRunConfiguration cfg = maven(run);
        return cfg == null ? StartedRun.UNKNOWN
                : new StartedRun(command(project, cfg, process), offline(cfg.getRunnerParameters().getGoals(), process));
    }

    /** Ist die Kommandozeile nicht lesbar, belegt nur ein Schalter in den Goals den Offline-Modus; jeder Startweg übergibt sie. */
    private static @Nullable Boolean offline(@NotNull List<String> goals, @Nullable ProcessHandler process) {
        StartLine start = new StartLine(line(process), goals);
        if (start.passes("-o") || start.passes("--offline") || goals.contains("-o") || goals.contains("--offline")) {
            return true;
        }
        return start.omits("-o") ? false : null;
    }

    private static @Nullable String line(@Nullable ProcessHandler process) {
        return process instanceof BaseProcessHandler<?> p ? p.getCommandLine() : null;
    }

    /**
     * Befehl eines Maven-Laufs, wie ihn der Verlauf zeigt: {@code mvn} bzw. {@code mvnw}, Goals, Modulauswahl, Optionen
     * und abweichende POM-Datei der Run-Konfiguration, Profile, {@code -D} und „Skip tests“ des Runners sowie die
     * Schalter der Maven-Einstellungen ({@code -o}, {@code -U}, {@code -T}, …), soweit IntelliJ sie beim Start übergeben
     * hat. Ohne die Pfade zu settings.xml und lokalem Repository und ohne die Optionen, mit denen die IDE ihren eigenen
     * Listener einhängt. {@code null}: kein Maven-Lauf oder nicht lesbar.
     *
     * @param process gestarteter Prozess; ist seine Kommandozeile nicht lesbar, fehlen die Schalter, die nicht jeder
     *                Startweg übergibt
     */
    static @Nullable String command(@NotNull Project project, @Nullable RunConfiguration run, @Nullable ProcessHandler process) {
        MavenRunConfiguration cfg = maven(run);
        if (cfg == null) {
            return null;
        }
        try {
            MavenRunnerParameters params = cfg.getRunnerParameters();
            MavenGeneralSettings general = cfg.getGeneralSettings() != null ? cfg.getGeneralSettings()
                    : MavenProjectsManager.getInstance(project).getGeneralSettings();
            MavenRunnerSettings runner = cfg.getRunnerSettings() != null ? cfg.getRunnerSettings()
                    : MavenRunner.getInstance(project).getSettings();
            StartLine start = new StartLine(line(process), params.getGoals());
            // --projects=… und das Optionen-Feld, je ein Argument; der Start auf einem Target lässt beides weg
            List<String> options = new ArrayList<>();
            for (String option : params.getOptions()) {
                if (!start.omits(option)) {
                    options.add(option);
                }
            }
            String pom = params.getPomFileName();
            boolean otherPom = pom != null && !pom.isBlank() && !FileUtil.namesEqual(MavenConstants.POM_XML, pom);
            return RunCommand.of(executable(general), params.getGoals(), options, otherPom ? pom : null, params.getProfilesMap(),
                    passed(options(general, runner), start)).toString();
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Befehl der Run-Konfiguration nicht lesbar", e);
            return null;
        }
    }

    private static @NotNull String executable(@NotNull MavenGeneralSettings general) {
        return general.getMavenHomeType() instanceof MavenWrapper ? "mvnw" : "mvn";
    }

    private static @NotNull MavenOptions options(@NotNull MavenGeneralSettings general, @NotNull MavenRunnerSettings runner) {
        Map<String, String> properties = runner.getMavenProperties();
        return new MavenOptions(runner.isSkipTests(), properties == null ? Map.of() : new LinkedHashMap<>(properties),
                general.isWorkOffline(), general.isAlwaysUpdateSnapshots(), general.isNonRecursive(), general.isPrintErrorStackTraces(),
                general.getOutputLevel() == MavenExecutionOptions.LoggingLevel.DEBUG, general.getThreads(),
                general.getFailureBehavior().getCommandLineOption(), general.getChecksumPolicy().getCommandLineOption());
    }

    /** Nur die Schalter der Maven-Einstellungen, die beim Start dabei waren. */
    private static @NotNull MavenOptions passed(@NotNull MavenOptions o, @NotNull StartLine start) {
        // „Work offline“, Fehlerverhalten und Prüfsummen übergibt das mvn-Skript nicht oder nicht in jeder IDE-Version
        return new MavenOptions(o.skipTests(), o.properties(), o.offline() && start.passes("--offline"),
                o.updateSnapshots() && !start.omits("--update-snapshots"), o.nonRecursive() && !start.omits("--non-recursive"),
                o.errors() && !start.omits("--errors"), o.debug() && !start.omits("--debug"),
                start.omits("-T") ? null : o.threads(), start.passes(o.failure()) ? o.failure() : "",
                start.passes(o.checksums()) ? o.checksums() : "");
    }

    /**
     * Woran ein neu gestarteter Lauf wiederzuerkennen ist. Die Konfiguration selbst taugt nicht: Für geänderte Argumente
     * legt IntelliJ eine temporäre an, die erst beim Start sichtbar wird.
     */
    record RunKey(@NotNull List<String> goals, @NotNull String options, @NotNull String directory,
                  @NotNull Map<String, Boolean> profiles) {
    }

    /** {@code null}: kein Maven-Lauf. */
    static @Nullable RunKey runKey(@Nullable RunConfiguration run) {
        MavenRunConfiguration cfg = maven(run);
        return cfg == null ? null : runKey(cfg.getRunnerParameters());
    }

    private static @NotNull RunKey runKey(@NotNull MavenRunnerParameters params) {
        String options = params.getCmdOptions();
        Map<String, Boolean> profiles = params.getProfilesMap();
        return new RunKey(new ArrayList<>(params.getGoals()), options == null ? "" : options.trim(), params.getWorkingDirPath(),
                profiles == null ? Map.of() : new LinkedHashMap<>(profiles));
    }

    /** Hat die Run-Konfiguration eigene Runner-Einstellungen (eigenes JDK)? */
    static boolean hasOwnRunnerSettings(@Nullable RunConfiguration run) {
        MavenRunConfiguration cfg = maven(run);
        return cfg != null && cfg.getRunnerSettings() != null;
    }

    /**
     * Startet eine temporäre Kopie der Maven-Run-Konfiguration mit zusätzlichen Kommandozeilen-Optionen (z. B.
     * {@code -U}) und ohne die aus {@code remove} (z. B. {@code -o --offline}, dann auch ohne „Work offline“ der
     * Maven-Einstellungen); die gespeicherte Konfiguration bleibt unverändert. {@code false}, wenn es kein Maven-Lauf ist.
     * {@code beforeStart} erfährt unmittelbar vor dem Start, woran der neue Lauf zu erkennen ist.
     *
     * <p>Die neuen Optionen stehen einzeln bei den Goals, nicht im Optionen-Feld: Das übergibt IntelliJ als ein einziges
     * Argument ({@code "-U -am"} kennt Maven nicht), und beim Kopieren der Parameter geht es verloren.
     */
    static boolean runWithChangedArgs(@NotNull Project project, @Nullable RunConfiguration run, @NotNull String args,
                                      @NotNull String remove, @NotNull Consumer<RunKey> beforeStart) {
        MavenRunConfiguration cfg = maven(run);
        if (cfg == null) {
            return false;
        }
        MavenRunnerParameters params = copy(cfg.getRunnerParameters());
        if (!remove.isBlank()) {
            params.setGoals(FixRunner.withoutArgs(params.getGoals(), remove));
            params.setCmdOptions(FixRunner.withoutArgs(params.getCmdOptions(), remove));
        }
        params.setGoals(FixRunner.withArgs(params.getGoals(), params.getCmdOptions(), args));
        MavenGeneralSettings general = cfg.getGeneralSettings();
        if (FixRunner.removesOffline(remove)) {
            MavenGeneralSettings base = general != null ? general : MavenProjectsManager.getInstance(project).getGeneralSettings();
            general = base.clone();
            general.setWorkOffline(false);
        }
        beforeStart.accept(runKey(params));
        boolean ownName = cfg.getCopyableUserData(OWN_NAME) != null;
        String name = ownName ? cfg.getName() : MavenRunConfigurationType.generateName(project, params);
        RunnerAndConfigurationSettings copy = MavenRunConfigurationType.createRunnerAndConfigurationSettings(general,
                cfg.getRunnerSettings(), params, project, name, false);
        mark(copy, ownName, goalRun(project, cfg));
        return start(project, copy, DefaultRunExecutor.getRunExecutorInstance());
    }

    /** Läufe aus einem Startplan: Ihr Name nennt Ziel und Befehl und bleibt beim Neubau. Sonst vergibt IntelliJ einen. */
    private static final Key<Boolean> OWN_NAME = Key.create("MavenDetective.ownRunName");

    /** Zu welchem Goal ein Lauf gehört, auch nach einem Neubau mit anderen Argumenten. */
    private static final Key<GoalRun> GOAL = Key.create("MavenDetective.goalRun");

    /** {@code goal} {@code null}: Das Ergebnis des Laufs merkt sich niemand. */
    private static void mark(@NotNull RunnerAndConfigurationSettings settings, boolean ownName, @Nullable GoalRun goal) {
        if (settings.getConfiguration() instanceof MavenRunConfiguration cfg) {
            cfg.putCopyableUserData(OWN_NAME, ownName ? true : null);
            cfg.putCopyableUserData(GOAL, goal);
        }
    }

    /**
     * Zu welchem Goal dieser Lauf gehört; bei einer gespeicherten Run-Konfiguration ist es immer sie selbst. {@code null}: zu
     * keinem, zum Beispiel ein Doppelklick im Maven-Fenster.
     */
    static @Nullable GoalRun goalRun(@NotNull Project project, @Nullable RunConfiguration run) {
        MavenRunConfiguration cfg = maven(run);
        if (cfg == null) {
            return null;
        }
        for (RunnerAndConfigurationSettings s : savedConfigurations(project)) {
            if (s.getConfiguration() == cfg) {
                return GoalRun.configuration(SavedGoal.configuration(s.getUniqueID(), s.getName()));
            }
        }
        return cfg.getCopyableUserData(GOAL);
    }

    /**
     * Stand der IDE für einen Startplan; ohne lesbares Modell ohne Root-Builds. Nicht auf dem EDT aufrufen.
     *
     * @param editor offene Java- oder Kotlin-Datei, wenn der Befehl sie braucht
     */
    static @NotNull LaunchContext launchContext(@NotNull Project project, @Nullable EditorClass editor) {
        MavenProjectsManager manager = MavenProjectsManager.getInstance(project);
        MavenGeneralSettings general = manager.getGeneralSettings();
        RunArguments imported = importArguments(manager);
        Map<String, Boolean> profiles = new LinkedHashMap<>();
        imported.getActiveProfiles().forEach(p -> profiles.put(p, true));
        imported.getInactiveProfiles().forEach(p -> profiles.put(p, false));
        List<ReactorModule> roots = builds(manager);
        Map<Path, List<String>> mavenConfigs = new HashMap<>();
        for (ReactorModule root : roots) {
            mavenConfigs.put(root.pom(), MavenConfigFile.arguments(root.directory()));
        }
        return new LaunchContext(roots, profiles, options(general, MavenRunner.getInstance(project).getSettings()),
                executable(general), editor, SystemInfo.isWindows && IdeWsl.distribution(project) == null, mavenConfigs);
    }

    /** Root-Builds: je oberstem Aggregator ein Baum. */
    private static @NotNull List<ReactorModule> builds(@NotNull MavenProjectsManager manager) {
        try {
            return read(() -> {
                List<ReactorModule> out = new ArrayList<>();
                for (MavenProject p : manager.getRootProjects()) {
                    out.add(tree(manager, p));
                }
                return out;
            });
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Root-Builds nicht lesbar", e);
            return List.of();
        }
    }

    private static @NotNull ReactorModule tree(@NotNull MavenProjectsManager manager, @NotNull MavenProject p) {
        List<ReactorModule> modules = new ArrayList<>();
        for (MavenProject m : manager.getModules(p)) {
            modules.add(tree(manager, m));
        }
        MavenId id = p.getMavenId();
        return new ReactorModule(Paths.get(p.getPath()), String.valueOf(id.getGroupId()), String.valueOf(id.getArtifactId()),
                id.getVersion(), p.getDefaultGoal() != null && !p.getDefaultGoal().isBlank(), modules);
    }

    /** POM des Maven-Moduls, zu dem eine Datei oder ein Ordner gehört; {@code null}: zu keinem. Nicht auf dem EDT aufrufen. */
    static @Nullable Path pomOf(@NotNull Project project, @NotNull VirtualFile file) {
        try {
            MavenProject p = read(() -> {
                MavenProjectsManager manager = MavenProjectsManager.getInstance(project);
                MavenProject own = manager.findProject(file);
                MavenProject containing = own != null ? own : manager.findContainingProject(file);
                return containing != null ? containing : above(manager, file);
            });
            return p == null ? null : Paths.get(p.getPath());
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Modul zu " + file + " nicht ermittelbar", e);
            return null;
        }
    }

    /**
     * Nächstes Modul in den Ordnern darüber. Die Zuordnung der IDE kennt ausgeschlossene Ordner wie {@code target} nicht
     * und während des ersten Imports noch gar keinen.
     */
    private static @Nullable MavenProject above(@NotNull MavenProjectsManager manager, @NotNull VirtualFile file) {
        Map<VirtualFile, MavenProject> directories = new HashMap<>();
        for (MavenProject p : manager.getProjects()) {
            directories.put(p.getDirectoryFile(), p);
        }
        for (VirtualFile f = file; f != null; f = f.getParent()) {
            MavenProject p = directories.get(f);
            if (p != null) {
                return p;
            }
        }
        return null;
    }

    /** POMs der Module, zu denen die Dateien gehören, jede einmal; Dateien außerhalb fehlen. Nicht auf dem EDT aufrufen. */
    static @NotNull List<Path> pomsOf(@NotNull Project project, @NotNull List<VirtualFile> files) {
        Set<Path> out = new LinkedHashSet<>();
        for (VirtualFile file : files) {
            Path pom = file.isValid() ? pomOf(project, file) : null;
            if (pom != null) {
                out.add(pom);
            }
        }
        return new ArrayList<>(out);
    }

    /** Nutzt das Projekt Maven? Auch schon, bevor es zum ersten Mal geladen ist. */
    static boolean isMavenProject(@NotNull Project project) {
        return MavenProjectsManager.getInstance(project).isMavenizedProject();
    }

    /** Die Phasen stehen fest und sind ohne Warten da; was sonst noch nicht gelesen ist, ist {@code null}. */
    static @NotNull GoalEntries.Available goals(@Nullable List<GoalEntry.Configuration> configurations,
                                                @Nullable List<GoalPlugin> plugins, @NotNull List<String> profiles) {
        return new GoalEntries.Available(MavenConstants.BASIC_PHASES, MavenConstants.PHASES, configurations, plugins, profiles);
    }

    /** Profile aus den POMs, ihren Parents und der {@code settings.xml}, nach dem Namen geordnet. Nicht auf dem EDT aufrufen. */
    static @NotNull KnownProfiles profiles(@NotNull Project project) {
        try {
            MavenProjectsManager manager = MavenProjectsManager.getInstance(project);
            Set<String> all = new TreeSet<>(read(manager::getAvailableProfiles));
            List<KnownProfiles.Source> modules = new ArrayList<>();
            for (MavenProject p : read(manager::getProjects)) {
                KnownProfiles.Source source = p.hasReadingErrors() ? null : profileSource(manager, p);
                if (source != null) {
                    modules.add(source);
                    all.addAll(source.ids());
                }
            }
            return KnownProfiles.of(List.copyOf(all), modules);
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Profile nicht lesbar", e);
            return KnownProfiles.NONE;
        }
    }

    /**
     * {@code null}: Es ist offen, welche Profile das Modul erbt. Die aus einem Parent im lokalen Repository fehlen im Modell der
     * IDE nach dem ersten Import noch, und ohne lauffähiges Maven ganz; deshalb zählt die Datei.
     */
    private static @Nullable KnownProfiles.Source profileSource(@NotNull MavenProjectsManager manager, @NotNull MavenProject p) {
        MavenId id = p.getParentId();
        MavenProject parent = id == null ? null : read(() -> manager.findProject(id));
        Set<String> ids = new HashSet<>(p.getProfilesIds());
        if (id != null && parent == null) {
            Set<String> inherited = KnownProfiles.ofParent(p.getLocalRepositoryPath(), id.getGroupId(), id.getArtifactId(), id.getVersion());
            if (inherited == null) {
                return null;
            }
            ids.addAll(inherited);
        }
        Set<String> artifacts = new HashSet<>();
        for (MavenArtifact a : p.getDependencies()) {
            artifacts.add(a.getArtifactId());
        }
        return new KnownProfiles.Source(Paths.get(p.getPath()), String.valueOf(p.getMavenId().getArtifactId()),
                parent == null ? null : Paths.get(parent.getPath()), ids, artifacts);
    }

    /** Gespeicherte Maven-Run-Konfigurationen; vorübergehende hat der Nutzer nicht gespeichert, sie fehlen. */
    static @NotNull List<GoalEntry.Configuration> goalConfigurations(@NotNull Project project) {
        List<GoalEntry.Configuration> out = new ArrayList<>();
        for (RunnerAndConfigurationSettings s : savedConfigurations(project)) {
            out.add(new GoalEntry.Configuration(s.getUniqueID(), s.getName()));
        }
        return out;
    }

    /** So nennt das Modell ein Plugin ohne Version. */
    private static final Set<String> NO_VERSION = Set.of("null", "RELEASE", "LATEST");

    /**
     * Plugins je Modul, auch die der Lebenszyklus-Phasen. Liest Beschreibungen aus dem lokalen Repository; jede merkt sich
     * die Plattform, solange die IDE läuft. Nicht auf dem EDT aufrufen.
     */
    static @NotNull Map<Path, List<GoalPlugin>> goalPlugins(@NotNull Project project, @NotNull List<Path> poms,
                                                            @NotNull Cancellation check) {
        Map<Path, List<GoalPlugin>> out = new LinkedHashMap<>();
        try {
            Map<Path, MavenProject> modules = new HashMap<>();
            for (MavenProject p : read(() -> MavenProjectsManager.getInstance(project).getProjects())) {
                modules.put(Paths.get(p.getPath()), p);
            }
            Map<MavenId, GoalPlugin> known = new HashMap<>();
            for (Path pom : poms) {
                MavenProject module = modules.get(pom);
                if (module == null) {
                    continue;
                }
                List<GoalPlugin> plugins = new ArrayList<>();
                for (MavenPlugin p : module.getPlugins()) {
                    check.check();
                    plugins.add(known.computeIfAbsent(p.getMavenId(), id -> goalPlugin(module.getLocalRepositoryPath(), id)));
                }
                out.put(pom, plugins);
            }
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Plugins der Module nicht lesbar", e);
        }
        return out;
    }

    /**
     * Nennt die POM keine Version, steht im Modell {@code RELEASE}, wie Maven 3 es dann versteht. Dann gilt die höchste im
     * lokalen Repository.
     */
    private static @NotNull GoalPlugin goalPlugin(@NotNull Path repository, @NotNull MavenId id) {
        String groupId = String.valueOf(id.getGroupId());
        String artifactId = String.valueOf(id.getArtifactId());
        String version = NO_VERSION.contains(String.valueOf(id.getVersion())) ? null : id.getVersion();
        Path versions = repository.resolve(groupId.replace('.', '/')).resolve(artifactId);
        String installed = version != null ? version : highestVersion(versions, artifactId);
        MavenPluginInfo info = installed == null ? null : MavenArtifactUtil.readPluginInfo(jar(versions, artifactId, installed));
        if (version == null && info != null) {
            version = info.getVersion();
        }
        GoalPlugin.Description description = null;
        if (info != null) {
            List<String> goals = new ArrayList<>();
            for (MavenPluginInfo.Mojo mojo : info.getMojos()) {
                goals.add(mojo.getGoal());
            }
            description = new GoalPlugin.Description(info.getGoalPrefix(), goals);
        }
        return new GoalPlugin(new PluginId(groupId, artifactId, version), description);
    }

    /** Plugin-Repositories der Module, die das Plugin verwenden, samt denen aus {@code settings.xml}: ID und URL. */
    static @NotNull Map<String, String> pluginRepositories(@NotNull Project project, @NotNull PluginId plugin) {
        Map<String, String> out = new LinkedHashMap<>();
        for (MavenProject p : read(() -> MavenProjectsManager.getInstance(project).getProjects())) {
            if (p.findPlugin(plugin.groupId(), plugin.artifactId()) != null) {
                for (MavenRemoteRepository r : p.getRemotePluginRepositories()) {
                    out.putIfAbsent(r.getId(), r.getUrl());
                }
            }
        }
        return out;
    }

    /**
     * Maven, wie die IDE es starten würde, für Downloads, die der Nutzer verlangt: mit ihrem JDK und ihrer
     * {@code settings.xml}, für ein Projekt in WSL dort und nicht das Maven von Windows auf einem UNC-Pfad.
     * Nicht auf dem EDT aufrufen.
     */
    static @NotNull PomFetcher.Maven mavenForDownloads(@NotNull Project project) {
        Path root = reactorRoot(project);
        PomFetcher.Launcher wsl = IdeWsl.launcher(project);
        PomFetcher.Launcher launcher = wsl != null ? wsl : PomFetcher.LOCAL;
        String executable = wsl != null ? IdeWsl.mavenCommand(root) : PomFetcher.executable(root, mavenHome(project));
        BuildSetup setup = ideSetup(project, null);
        Map<String, String> environment = setup.getJavaHome() == null ? null
                : Map.of("JAVA_HOME", launcher.pathArgument(Paths.get(setup.getJavaHome())));
        String settings = MavenProjectsManager.getInstance(project).getGeneralSettings().getUserSettingsFile();
        return new PomFetcher.Maven(launcher, executable).directory(root).environment(environment)
                .settings(settings == null || settings.isBlank() ? null : IdeWsl.path(project, settings));
    }

    private static @NotNull Path jar(@NotNull Path versions, @NotNull String artifactId, @NotNull String version) {
        return versions.resolve(version).resolve(artifactId + "-" + version + ".jar");
    }

    /** {@code null}: Es liegt keine da. */
    private static @Nullable String highestVersion(@NotNull Path versions, @NotNull String artifactId) {
        String highest = null;
        try (DirectoryStream<Path> directories = Files.newDirectoryStream(versions)) {
            for (Path directory : directories) {
                String version = directory.getFileName().toString();
                if (Files.isRegularFile(jar(versions, artifactId, version))
                        && (highest == null || MavenVersion.compare(version, highest) > 0)) {
                    highest = version;
                }
            }
        } catch (IOException ignored) {
            // Kein Ordner: nichts geladen
        }
        return highest;
    }

    /**
     * Was eine gespeicherte Run-Konfiguration startet; {@code null}: nicht lesbar. Schalter der Maven-Einstellungen, die je
     * nach Startweg fehlen ({@link #command}), zeigt erst der Verlauf.
     */
    static @Nullable ShownRun shown(@NotNull Project project, @NotNull RunnerAndConfigurationSettings settings) {
        MavenRunConfiguration cfg = maven(settings.getConfiguration());
        String command = command(project, cfg, null);
        if (cfg == null || command == null) {
            return null;
        }
        try {
            return new ShownRun(command, Paths.get(cfg.getRunnerParameters().getWorkingDirPath()));
        } catch (InvalidPathException e) {
            return null;
        }
    }

    /** {@link #shown} für alle gespeicherten; Schlüssel ist die Kennung. */
    static @NotNull Map<String, ShownRun> shownConfigurations(@NotNull Project project) {
        Map<String, ShownRun> out = new HashMap<>();
        for (RunnerAndConfigurationSettings s : savedConfigurations(project)) {
            ShownRun run = shown(project, s);
            if (run != null) {
                out.put(s.getUniqueID(), run);
            }
        }
        return out;
    }

    private static @NotNull List<RunnerAndConfigurationSettings> savedConfigurations(@NotNull Project project) {
        List<RunnerAndConfigurationSettings> out = new ArrayList<>();
        for (RunnerAndConfigurationSettings s : RunManager.getInstance(project).getConfigurationSettingsList(MavenRunConfigurationType.class)) {
            if (!s.isTemporary()) {
                out.add(s);
            }
        }
        return out;
    }

    /** Gespeicherte Run-Konfiguration mit dieser Kennung; {@code null}: Es gibt sie nicht mehr. */
    static @Nullable RunnerAndConfigurationSettings savedConfiguration(@NotNull Project project,
                                                                       @NotNull String id) {
        for (RunnerAndConfigurationSettings s : savedConfigurations(project)) {
            if (s.getUniqueID().equals(id)) {
                return s;
            }
        }
        return null;
    }

    /**
     * Startet einen Plan; {@code false}: nicht gestartet, der Nutzer hat eine Meldung bekommen.
     *
     * @param goal dafür zählt das Ergebnis; {@code null}: Es wird nicht gemerkt
     */
    static boolean start(@NotNull Project project, @NotNull LaunchPlan.Ready plan, @NotNull Executor executor, @Nullable GoalRun goal) {
        MavenRunnerParameters params = new MavenRunnerParameters(FileUtil.toSystemIndependentName(plan.directory().toString()),
                plan.pomFileName(), true, new ArrayList<>(plan.goals()), plan.profiles());
        // Kopien: Der Plan gilt nur für diesen Lauf, die Einstellungen der IDE bleiben, wie sie sind
        MavenOptions options = plan.options();
        MavenGeneralSettings general = MavenProjectsManager.getInstance(project).getGeneralSettings().clone();
        general.setWorkOffline(options.offline());
        general.setAlwaysUpdateSnapshots(options.updateSnapshots());
        general.setNonRecursive(options.nonRecursive());
        general.setPrintErrorStackTraces(options.errors());
        general.setThreads(options.threads());
        if (new MavenArguments(plan.goals()).names(MavenOption.SETTINGS)) {
            general.setUserSettingsFile("");   // Maven nähme sonst die erste, und das ist die der IDE
        }
        general.setFailureBehavior(MavenExecutionOptions.FailureMode.NOT_SET);   // stehen bei den Goals
        general.setChecksumPolicy(MavenExecutionOptions.ChecksumPolicy.NOT_SET);
        MavenRunnerSettings runner = MavenRunner.getInstance(project).getSettings().clone();
        runner.setSkipTests(options.skipTests());
        runner.setMavenProperties(new LinkedHashMap<>(options.properties()));
        // Steht nicht in der Liste des Nutzers
        RunnerAndConfigurationSettings temporary =
                MavenRunConfigurationType.createRunnerAndConfigurationSettings(general, runner, params, project, plan.name(), false);
        mark(temporary, true, goal);
        return start(project, temporary, executor);
    }

    /**
     * Wie {@link MavenRunConfigurationType#runConfiguration}, das weder „Debug“ noch einen eigenen Namen kennt: samt der
     * Nachfrage, wenn der Nutzer dem Projekt noch nicht vertraut.
     */
    private static boolean start(@NotNull Project project, @NotNull RunnerAndConfigurationSettings settings, @NotNull Executor executor) {
        String title = MavenDetectiveBundle.message("launch.failed");
        if (!ExternalSystemTrustedProjectDialog.confirmLoadingUntrustedProject(project, MavenUtil.SYSTEM_ID)) {
            MavenUtil.showError(project, title, MavenDetectiveBundle.message("launch.failed.untrusted"));
            return false;
        }
        AtomicBoolean started = new AtomicBoolean();
        ApplicationManager.getApplication().invokeAndWait(() -> {
            FileDocumentManager.getInstance().saveAllDocuments();
            try {
                ExecutionEnvironment environment = ExecutionEnvironmentBuilder.create(executor, settings).build();
                environment.getRunner().execute(environment);
                started.set(true);
            } catch (ExecutionException e) {
                MavenUtil.showError(project, title, e);
            }
        });
        return started.get();
    }

    /** Kopie samt Optionen-Feld und Multimodul-Verzeichnis, die {@link MavenRunnerParameters#clone()} weglässt. */
    private static @NotNull MavenRunnerParameters copy(@NotNull MavenRunnerParameters params) {
        MavenRunnerParameters out = params.clone();
        out.setCmdOptions(params.getCmdOptions());
        out.setMultimoduleDir(params.getMultimoduleDir());
        return out;
    }

    /**
     * Schnappschuss aus dem Maven-Modell der IDE (Stand des letzten Imports) und den Runner-Einstellungen.
     * Profile und {@code -D} stammen aus der Run-Konfiguration; weil das Modell aus dem Import stammt, stehen dessen
     * Profile als {@code importProfiles} dabei, und je Modul die Versionen, die die POMs unter den Profilen des Laufs
     * direkt deklarieren.
     *
     * @param offline lief Maven offline ({@link StartedRun#offline()})? „Work offline“ der IDE sagt es nicht: Nicht jeder
     *                Startweg übergibt es, und eine Run-Konfiguration kann eigene Maven-Einstellungen haben
     */
    static BuildSnapshot snapshot(@NotNull Project project, @Nullable RunConfiguration configuration, @Nullable Boolean offline) {
        MavenRunConfiguration cfg = maven(configuration);
        BuildSetup setup = ideSetup(project, cfg);
        RunArguments run = runArguments(project, cfg);
        BuildSnapshot s = new BuildSnapshot()
                .setOrigin(BuildSnapshot.ORIGIN_IDE)
                .setCreatedAt(SnapshotStore.now())
                .setProjectDirectory(project.getBasePath())
                .setMavenVersion(setup.getMavenVersion())
                .setJavaVersion(setup.getJavaVersion())
                .setJavaHome(setup.getJavaHome())
                .setUserSettings(setup.getUserSettings())
                .setOffline(offline);
        s.getActiveProfiles().addAll(run.profileList());
        s.setRunProperties(run.getProperties());
        try {
            MavenProjectsManager manager = MavenProjectsManager.getInstance(project);
            s.setImportProfiles(importArguments(manager).profileList());
            List<MavenProject> projects = read(manager::getProjects);
            List<PomFile> poms = new ArrayList<>();
            for (MavenProject p : projects) {
                try {
                    poms.add(PomFile.read(p.getFile().toNioPath()));
                } catch (Exception e) {
                    LOG.info("Maven Detective: POM für den Schnappschuss nicht lesbar: " + p.getFile().getPath() + " – " + e.getMessage());
                }
            }
            Map<String, Map<String, String>> declared = DeclaredVersions.of(poms, run);
            for (MavenProject p : projects) {
                MavenId id = p.getMavenId();
                BuildSnapshot.Module m = s.module(id.getGroupId() + ":" + id.getArtifactId()).setVersion(id.getVersion());
                MavenId parent = p.getParentId();
                if (parent != null) {
                    m.setParent(parent.getGroupId() + ":" + parent.getArtifactId() + ":" + parent.getVersion());
                }
                for (Map.Entry<Object, Object> e : p.getProperties().entrySet()) {
                    m.addPropertyIfVersion(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
                }
                for (MavenPlugin plugin : p.getPlugins()) {
                    if (plugin.getVersion() != null) {
                        m.getPlugins().put(plugin.getGroupId() + ":" + plugin.getArtifactId(), plugin.getVersion());
                    }
                }
                Map<String, String> own = declared.get(id.getGroupId() + ":" + id.getArtifactId());
                if (own != null) {
                    m.getDeclaredDependencies().putAll(own);
                }
                // IntelliJ hält die vollständig (transitiv) aufgelöste Liste – Stand des Imports, nicht des Laufs
                List<MavenArtifact> deps = p.getDependencies();
                m.setDependenciesResolved(!deps.isEmpty());
                for (MavenArtifact a : deps) {
                    String classifier = a.getClassifier();
                    m.getDependencies().put(a.getGroupId() + ":" + a.getArtifactId()
                            + (classifier == null || classifier.isEmpty() ? "" : ":" + classifier), a.getVersion());
                }
            }
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Maven-Modell nicht lesbar", e);
        }
        return s;
    }

    /** Womit die IDE baut: Maven aus den Einstellungen, JDK und VM-Optionen des Runners, Profile. */
    static BuildSetup ideSetup(@NotNull Project project, @Nullable RunConfiguration run) {
        MavenRunConfiguration cfg = maven(run);
        BuildSetup s = new BuildSetup("IDE");
        MavenProjectsManager manager = MavenProjectsManager.getInstance(project);
        MavenGeneralSettings general = cfg != null && cfg.getGeneralSettings() != null ? cfg.getGeneralSettings() : manager.getGeneralSettings();
        MavenRunnerSettings runner = cfg != null && cfg.getRunnerSettings() != null ? cfg.getRunnerSettings()
                : MavenRunner.getInstance(project).getSettings();
        try {
            MavenHomeType home = general.getMavenHomeType();
            s.setMavenVersion(MavenUtil.getMavenVersion(project));
            if (home instanceof MavenWrapper) {
                s.setMavenSource("Wrapper (./mvnw)");
            } else if (home instanceof StaticResolvedMavenHomeType resolved) {
                Path path = MavenUtil.getMavenHomePath(resolved);
                String version = path == null ? null : BuildSetup.mavenVersionOf(path);
                if (version != null) {
                    s.setMavenVersion(version);
                }
                s.setMavenSource(home.getClass().getSimpleName().startsWith("Bundled") ? MavenDetectiveBundle.message("setup.maven.bundled") : String.valueOf(path));
            }
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Maven Detective: Maven-Version der IDE nicht ermittelbar", e);
        }
        try {
            Sdk jdk = MavenExternalParameters.getJdk(project, runner.getJreName(), cfg == null);
            if (jdk != null && jdk.getHomePath() != null) {
                s.setJavaHome(jdk.getHomePath());
                String v = BuildSetup.javaVersionOf(Paths.get(jdk.getHomePath()));
                s.setJavaVersion(v != null ? v : jdk.getVersionString());
            }
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (ExecutionException | RuntimeException e) {
            s.getNotes().add(MavenDetectiveBundle.message("setup.runner.jdk.unresolved", e.getMessage()));
        }
        String settings = general.getUserSettingsFile();
        if (settings != null && !settings.isBlank()) {
            s.setUserSettings(settings.trim());
        } else {
            Path home = IdeWsl.host(project).getUserHome();
            Path def = home == null ? null : home.resolve(".m2").resolve("settings.xml");
            if (def != null && Files.isRegularFile(def)) {
                s.setUserSettings(def.toString());
            }
        }
        // Effektives Repository aus dem letzten Import (öffentliche API); MavenGeneralSettings.getLocalRepository() ist intern
        Path repo = localRepository(project);
        if (repo != null) {
            s.setLocalRepository(repo.toString());
        }
        RunArguments arguments = cfg == null ? importArguments(manager) : runArguments(project, cfg);
        s.getProfiles().addAll(arguments.profileList());
        s.getProperties().putAll(arguments.getProperties());
        // .mvn/maven.config und .mvn/jvm.config liest Maven selbst – in IDE und Terminal gleich
        BuildSetup files = cliSetup(project);
        s.setMavenConfig(files.getMavenConfig());
        s.setJvmConfig(files.getJvmConfig());
        String vm = runner.getVmOptions();
        s.setMavenOpts(vm == null || vm.isBlank() ? null : vm.trim());
        return s;
    }

    /**
     * Maven-Installation, mit der die IDE baut; {@code null} beim Wrapper (dann nimmt der Aufrufer
     * {@code ./mvnw}) oder wenn sie nicht ermittelbar ist.
     */
    static @Nullable Path mavenHome(@NotNull Project project) {
        try {
            MavenHomeType home = MavenProjectsManager.getInstance(project).getGeneralSettings().getMavenHomeType();
            if (home instanceof StaticResolvedMavenHomeType resolved) {
                return MavenUtil.getMavenHomePath(resolved);
            }
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Maven Detective: Maven-Installation der IDE nicht ermittelbar", e);
        }
        return null;
    }

    /**
     * Was {@code ./mvnw} bzw. {@code mvn} im Terminal nähme: Umgebung der IDE als Näherung für die Shell, bei einem
     * Projekt in WSL die Login-Umgebung der Distribution. Nicht auf dem EDT aufrufen.
     */
    static BuildSetup cliSetup(@NotNull Project project) {
        String base = project.getBasePath();
        return BuildSetup.detectCommandLine(base == null ? null : Paths.get(base), IdeWsl.host(project));
    }

    /** Version, mit der Maven ein Plugin aufgelöst hat (Effective POM), oder {@code null}. */
    static @Nullable String resolvedPluginVersion(@NotNull Project project, @NotNull String groupId, @NotNull String artifactId) {
        try {
            for (MavenProject p : MavenProjectsManager.getInstance(project).getProjects()) {
                for (MavenPlugin plugin : p.getPlugins()) {
                    if (artifactId.equals(plugin.getArtifactId()) && groupId.equals(plugin.getGroupId()) && plugin.getVersion() != null) {
                        return plugin.getVersion();
                    }
                }
            }
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Plugin-Version nicht ermittelbar", e);
        }
        return null;
    }

    /** Ein Maven-Modul aus dem IDE-Modell: POM-Datei und Anzeigename. */
    record ModuleRef(@NotNull Path pom, @NotNull String groupId, @NotNull String artifactId, @NotNull String displayName) {
        @Override
        public String toString() {
            return displayName;
        }
    }

    /** Alle Maven-Module, die IntelliJ importiert hat. */
    static List<ModuleRef> modules(@NotNull Project project) {
        TestTrees t = testTrees;
        if (t != null) {
            return t.modules();
        }
        List<ModuleRef> out = new ArrayList<>();
        try {
            for (MavenProject p : read(() -> MavenProjectsManager.getInstance(project).getProjects())) {
                MavenId id = p.getMavenId();
                if (id.getArtifactId() == null) {
                    continue;
                }
                out.add(new ModuleRef(Paths.get(p.getPath()), String.valueOf(id.getGroupId()), id.getArtifactId(),
                        p.getDisplayName() + " (" + id.getGroupId() + ":" + id.getArtifactId() + ")"));
            }
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Module nicht lesbar", e);
        }
        return out;
    }

    /** Ist {@code pom} die POM eines importierten Maven-Moduls? Schlägt nur nach, liest nichts. */
    static boolean isModule(@NotNull Project project, @NotNull VirtualFile pom) {
        TestTrees t = testTrees;
        if (t != null) {
            for (ModuleRef m : t.modules()) {
                if (m.pom().equals(pom.toNioPath())) {
                    return true;
                }
            }
            return false;
        }
        try {
            return read(() -> MavenProjectsManager.getInstance(project).findProject(pom)) != null;
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Modul zu " + pom + " nicht ermittelbar", e);
            return false;
        }
    }

    /** IntelliJ-Modul zu einer Maven-POM; {@code null}, wenn nicht importiert. */
    static @Nullable Module module(@NotNull Project project, @NotNull Path pom) {
        TestModel t = testModel;
        if (t != null) {
            Module[] modules = ModuleManager.getInstance(project).getModules();
            return t.pom().equals(pom) && modules.length > 0 ? modules[0] : null;
        }
        try {
            return read(() -> {
                MavenProjectsManager manager = MavenProjectsManager.getInstance(project);
                for (MavenProject p : manager.getProjects()) {
                    if (Paths.get(p.getPath()).equals(pom)) {
                        return manager.findModule(p);
                    }
                }
                return null;
            });
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Modul zu " + pom + " nicht ermittelbar", e);
            return null;
        }
    }

    /** POM eines IntelliJ-Moduls; {@code null}, wenn es kein Maven-Modul ist. Aufruf in einer Read-Action. */
    static @Nullable Path pom(@NotNull Module module) {
        TestModel t = testModel;
        if (t != null) {
            return t.pom();
        }
        MavenProject p = MavenProjectsManager.getInstance(module.getProject()).findProject(module);
        return p == null ? null : Paths.get(p.getPath());
    }

    /** {@code groupId:artifactId} eines IntelliJ-Moduls; {@code null}, wenn es kein Maven-Modul ist. Aufruf in einer Read-Action. */
    static @Nullable String ga(@NotNull Module module) {
        MavenProject p = MavenProjectsManager.getInstance(module.getProject()).findProject(module);
        return p == null ? null : p.getMavenId().getGroupId() + ":" + p.getMavenId().getArtifactId();
    }

    /** Wurzel des Reactors (Verzeichnis der obersten POM), sonst das Projektverzeichnis. */
    static @Nullable Path reactorRoot(@NotNull Project project) {
        TestModel t = testModel;
        if (t != null) {
            return t.root();
        }
        try {
            List<MavenProject> roots = read(() -> MavenProjectsManager.getInstance(project).getRootProjects());
            if (!roots.isEmpty()) {
                return Paths.get(roots.get(0).getDirectoryFile().getPath());
            }
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Reactor-Wurzel nicht ermittelbar", e);
        }
        return project.getBasePath() == null ? null : Paths.get(project.getBasePath());
    }

    /** Lokales Repository laut IDE-Modell; {@code null}, wenn unbekannt. */
    static @Nullable Path localRepository(@NotNull Project project) {
        TestModel t = testModel;
        if (t != null) {
            return t.localRepository();
        }
        try {
            for (MavenProject p : read(() -> MavenProjectsManager.getInstance(project).getProjects())) {
                Path repo = p.getLocalRepositoryPath();
                if (repo != null) {
                    return repo;
                }
            }
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: lokales Repository nicht ermittelbar", e);
        }
        return null;
    }

    /**
     * Aufgelöster Dependency-Baum eines Moduls aus dem IDE-Modell (Stand des letzten Imports), als
     * Kern-Modell. {@code null}, wenn das Modul unbekannt oder sein Baum nicht aufgelöst ist.
     */
    static @Nullable DepNode dependencyTree(@NotNull Project project, @NotNull Path pom) {
        return dependencyTree(project, pom, Cancellation.NONE);
    }

    /** Wie oben; {@code cancellation} wird je Knoten gefragt. */
    static @Nullable DepNode dependencyTree(@NotNull Project project, @NotNull Path pom, @NotNull Cancellation cancellation) {
        TestTrees t = testTrees;
        if (t != null) {
            return t.trees().apply(pom);
        }
        try {
            for (MavenProject p : read(() -> MavenProjectsManager.getInstance(project).getProjects())) {
                if (!Paths.get(p.getPath()).equals(pom)) {
                    continue;
                }
                List<MavenArtifactNode> nodes = p.getDependencyTree();
                if (nodes.isEmpty() && !p.getDependencies().isEmpty()) {
                    return null;
                }
                // Außerhalb der Read-Action: Ein großer Baum hielte sonst jede Eingabe auf
                MavenId id = p.getMavenId();
                DepNode root = new DepNode(id.getGroupId(), id.getArtifactId(), p.getPackaging(), null, id.getVersion(), null);
                for (MavenArtifactNode n : nodes) {
                    convert(root, n, 0, cancellation);
                }
                return root;
            }
            return null;
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Dependency-Baum nicht lesbar", e);
            return null;
        }
    }

    /** Bäume aller Module (Stand des letzten Imports), je {@code groupId:artifactId} des Moduls. */
    static Map<String, DepNode> dependencyTrees(@NotNull Project project) {
        Map<String, DepNode> out = new LinkedHashMap<>();
        try {
            read(() -> {
                for (MavenProject p : MavenProjectsManager.getInstance(project).getProjects()) {
                    MavenId id = p.getMavenId();
                    List<MavenArtifactNode> nodes = p.getDependencyTree();
                    if (id.getArtifactId() == null || nodes.isEmpty() && !p.getDependencies().isEmpty()) {
                        continue; // nicht aufgelöst: lieber ohne Baum (POM-Fallback) als mit leerem
                    }
                    DepNode root = new DepNode(id.getGroupId(), id.getArtifactId(), p.getPackaging(), null, id.getVersion(), null);
                    for (MavenArtifactNode n : nodes) {
                        convert(root, n, 0, Cancellation.NONE);
                    }
                    out.put(root.ga(), root);
                }
                return null;
            });
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Dependency-Bäume nicht lesbar", e);
        }
        return out;
    }

    /**
     * {@code onFinished} läuft nach jedem fertigen Maven-Import (auch nach einem Quick-Fix), bis
     * {@code parent} entsorgt wird. Der Thread ist nicht festgelegt – der Aufrufer wechselt selbst auf den EDT.
     */
    static void onImport(@NotNull Project project, @NotNull Disposable parent, @NotNull Runnable onFinished) {
        try {
            project.getMessageBus().connect(parent).subscribe(MavenImportListener.TOPIC, new MavenImportListener() {
                @Override
                public void importFinished(@NotNull Collection<MavenProject> importedProjects, @NotNull List<Module> newModules) {
                    onFinished.run();
                }
            });
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Maven Detective: Maven-Import nicht beobachtbar – Ergebnisse veralten still", e);
        }
    }

    /**
     * {@code onChange} erfährt, wann die IDE das Maven-Projekt zu laden beginnt ({@code true}) und wann sie damit
     * aufhört ({@code false}), auch wenn es scheiterte; bis {@code parent} entsorgt wird. Der Thread ist nicht festgelegt.
     */
    static void onLoading(@NotNull Project project, @NotNull Disposable parent, @NotNull Consumer<Boolean> onChange) {
        try {
            project.getMessageBus().connect(parent).subscribe(MavenSyncListener.Companion.getTOPIC(), new MavenSyncListener() {
                @Override
                public void syncStarted(@NotNull Project changed) {
                    onChange.accept(true);
                }

                @Override
                public void syncFinished(@NotNull Project changed) {
                    onChange.accept(false);
                }
            });
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Maven Detective: Laden des Maven-Projekts nicht beobachtbar", e);
        }
    }

    /** Eine Dependency, die im Maven-Tool-Window oder unter <i>External Libraries</i> gewählt ist. */
    record SelectedDependency(@NotNull Path pom, @NotNull String groupId, @NotNull String artifactId, @Nullable String version) {
    }

    /**
     * Gewählte Dependency im Kontext einer Aktion: im Maven-Tool-Window ({@code MAVEN_DEPENDENCIES} +
     * Modul des Knotens) oder unter <i>External Libraries</i> (Bibliothek „Maven: g:a:v“ eines Moduls;
     * ohne Modul das erste, in dessen Baum sie liegt). {@code null}, wenn keine gewählt ist.
     */
    static @Nullable SelectedDependency selectedDependency(@NotNull Project project, @NotNull DataContext context) {
        try {
            Collection<MavenArtifact> artifacts = context.getData(MavenDataKeys.MAVEN_DEPENDENCIES);
            if (artifacts != null && !artifacts.isEmpty()) {
                MavenArtifact a = artifacts.iterator().next();
                MavenProject p = MavenActionUtil.getMavenProject(context);
                if (p != null) {
                    return new SelectedDependency(Paths.get(p.getPath()), a.getGroupId(), a.getArtifactId(), a.getVersion());
                }
            }
            NamedLibraryElement[] libraries = context.getData(NamedLibraryElement.ARRAY_DATA_KEY);
            if (libraries != null && libraries.length == 1) {
                String[] gav = libraryCoordinates(libraries[0].getName());
                if (gav == null) {
                    return null;
                }
                Module module = libraries[0].getModule();
                Path pom = module == null ? null : read(() -> pom(module));
                if (pom == null) {
                    pom = moduleWith(project, gav[0], gav[1]);
                }
                return pom == null ? null : new SelectedDependency(pom, gav[0], gav[1], gav[2]);
            }
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Maven Detective: gewählte Dependency nicht ermittelbar", e);
        }
        return null;
    }

    /**
     * {@code groupId}, {@code artifactId}, {@code version} aus dem Namen einer Maven-Bibliothek
     * („Maven: g:a:v“, „Maven: g:a:type:classifier:v“); {@code null} bei anderen Bibliotheken.
     */
    static String @Nullable [] libraryCoordinates(@Nullable String name) {
        String prefix = "Maven: ";
        if (name == null || !name.startsWith(prefix)) {
            return null;
        }
        String[] parts = name.substring(prefix.length()).trim().split(":");
        if (parts.length < 3 || parts[0].isEmpty() || parts[1].isEmpty()) {
            return null;
        }
        return new String[] {parts[0], parts[1], parts[parts.length - 1]};
    }

    /** POM des ersten Moduls, in dessen Baum {@code g:a} im Classpath liegt. */
    private static @Nullable Path moduleWith(@NotNull Project project, @NotNull String groupId, @NotNull String artifactId) {
        return read(() -> {
            for (MavenProject p : MavenProjectsManager.getInstance(project).getProjects()) {
                for (MavenArtifact a : p.getDependencies()) {
                    if (groupId.equals(a.getGroupId()) && artifactId.equals(a.getArtifactId())) {
                        return Paths.get(p.getPath());
                    }
                }
            }
            return null;
        });
    }

    /** Maven-Projekte neu importieren, z. B. nach einer Änderung an der POM durch einen Quick-Fix. */
    static void reimport(@NotNull Project project) {
        try {
            MavenProjectsManager.getInstance(project).forceUpdateAllProjectsOrFindAllAvailablePomFiles();
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Maven Detective: Maven-Import nicht anstoßbar", e);
        }
    }

    /**
     * Nach einer Änderung an einzelnen POMs nur die betroffenen Maven-Projekte neu lesen: die geänderten und alle,
     * die (auch über mehrere Ebenen) von ihnen erben. Ein voller Import über Hunderte Module dauerte Minuten und
     * ließe danach jede Analyse veralten. Kennt die IDE eine Datei nicht, doch alles.
     */
    static void reimport(@NotNull Project project, @NotNull Collection<VirtualFile> changed) {
        TestModel t = testModel;
        if (t != null) {
            t.reimported().addAll(changed);
            return;
        }
        try {
            MavenProjectsManager manager = MavenProjectsManager.getInstance(project);
            Set<MavenProject> touched = new LinkedHashSet<>();
            for (VirtualFile f : changed) {
                MavenProject mp = manager.findProject(f);
                if (mp == null) {
                    reimport(project);
                    return;
                }
                touched.add(mp);
            }
            List<MavenProject> update = new ArrayList<>(touched);
            for (MavenProject mp : manager.getProjects()) {
                if (touched.contains(mp)) {
                    continue;
                }
                MavenProject p = mp;
                for (int depth = 0; depth < 20 && p != null && p.getParentId() != null; depth++) {
                    p = manager.findProject(p.getParentId());
                    if (p != null && touched.contains(p)) {
                        update.add(mp);
                        break;
                    }
                }
            }
            manager.scheduleForceUpdateMavenProjects(update);
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Maven Detective: gezielter Maven-Import nicht möglich, importiere alles", e);
            reimport(project);
        }
    }

    private static void convert(DepNode parent, MavenArtifactNode n, int depth, Cancellation cancellation) {
        cancellation.check();
        MavenArtifact a = n.getArtifact();
        DepNode node = parent.add(new DepNode(a.getGroupId(), a.getArtifactId(), a.getType(), a.getClassifier(),
                a.getVersion(), a.getScope()));
        node.setPremanagedVersion(n.getPremanagedVersion()).setPremanagedScope(n.getPremanagedScope());
        MavenArtifactState state = n.getState();
        if (state == MavenArtifactState.CONFLICT) {
            node.setState(DepNode.State.CONFLICT);
            if (n.getRelatedArtifact() != null) {
                node.setRelatedVersion(n.getRelatedArtifact().getVersion());
            }
        } else if (state == MavenArtifactState.DUPLICATE) {
            node.setState(DepNode.State.DUPLICATE);
        } else if (state == MavenArtifactState.EXCLUDED) {
            node.setState(DepNode.State.EXCLUDED);
        } else if (state == MavenArtifactState.CYCLE) {
            node.setState(DepNode.State.CYCLE);
        }
        if (depth < 40) {
            for (MavenArtifactNode child : n.getDependencies()) {
                convert(node, child, depth + 1, cancellation);
            }
        }
    }

    /**
     * Profile und {@code -D} eines Laufs: Profil-Liste der Run-Konfiguration, dazu {@code -P}/{@code -D} in den Goals
     * und Kommandozeilen-Optionen (z. B. Goals {@code verify -Pgreen}) und die Properties/„Skip tests“ des Runners.
     * Ohne Run-Konfiguration: Profile des Imports.
     */
    static RunArguments runArguments(@NotNull Project project, @Nullable RunConfiguration run) {
        MavenRunConfiguration cfg = maven(run);
        if (cfg == null) {
            return importArguments(MavenProjectsManager.getInstance(project));
        }
        RunArguments a = new RunArguments();
        try {
            MavenRunnerParameters params = cfg.getRunnerParameters();
            for (Map.Entry<String, Boolean> e : params.getProfilesMap().entrySet()) {
                a.profile(e.getKey(), Boolean.TRUE.equals(e.getValue()));
            }
            a.parse(params.getGoals());
            a.parse(params.getCmdOptions());
            MavenRunnerSettings runner = cfg.getRunnerSettings() != null ? cfg.getRunnerSettings()
                    : MavenRunner.getInstance(project).getSettings();
            Map<String, String> props = runner.getMavenProperties();
            if (props != null) {
                props.forEach(a::property);
            }
            if (runner.isSkipTests()) {
                a.property("skipTests", "true");
            }
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Argumente der Run-Konfiguration nicht lesbar", e);
        }
        return a;
    }

    /** Profile, mit denen die IDE das Projekt importiert hat (Häkchen im Maven-Tool-Window). */
    private static RunArguments importArguments(MavenProjectsManager manager) {
        RunArguments a = new RunArguments();
        try {
            Collection<String> enabled = manager.getExplicitProfiles().getEnabledProfiles();
            Collection<String> disabled = manager.getExplicitProfiles().getDisabledProfiles();
            enabled.forEach(p -> a.profile(p, true));
            disabled.forEach(p -> a.profile(p, false));
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Profile des Imports nicht lesbar", e);
        }
        return a;
    }
}
