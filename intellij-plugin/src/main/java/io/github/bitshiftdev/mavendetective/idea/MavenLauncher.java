package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.Executor;
import com.intellij.execution.ExecutorRegistry;
import com.intellij.execution.ProgramRunnerUtil;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Startet Goals aus Maven Detective: erst {@link #plan}, dann {@link #start} mit genau diesem Plan. Was der Plan anzeigt,
 * ist deshalb, was läuft. Den letzten Start merkt sich das Projekt für {@link #repeat}.
 */
final class MavenLauncher {

    /** Offene Datei und Einfügemarke darin. */
    record Caret(@NotNull VirtualFile file, int offset) {
    }

    private MavenLauncher() {
    }

    /**
     * Startplan auf dem jetzigen Stand der IDE. Liest Modell und, wenn der Befehl sie braucht, die offene Datei – nicht
     * auf dem EDT aufrufen.
     *
     * @param caret {@code null}: keine Datei offen
     */
    static @NotNull LaunchPlan plan(@NotNull Project project, @NotNull LaunchRequest request, @Nullable Caret caret) {
        EditorClass editor = caret != null && LaunchPlaceholders.needEditor(request.command())
                ? EditorClasses.read(project, caret.file(), caret.offset()) : null;
        return LaunchPlanner.plan(request, IdeMaven.launchContext(project, editor));
    }

    /**
     * Startet den Plan über eine vorübergehende Run-Konfiguration. Aufruf von jedem Thread aus.
     *
     * @param executor „Run“ oder „Debug“
     * @param goal     dafür zählt das Ergebnis; {@code null}: Es wird nicht gemerkt
     * @return {@code false}: nicht gestartet, der Nutzer hat eine Meldung bekommen. Scheitert erst der Prozess, meldet
     *         das die Plattform wie bei jeder Run-Konfiguration
     */
    static boolean start(@NotNull Project project, @NotNull LaunchPlan.Ready plan, @NotNull Executor executor, @Nullable GoalRun goal) {
        boolean started = IdeMaven.start(project, plan, executor, goal);
        if (started) {
            ProjectGoals.launched(project, new LastLaunch(plan.name(), executor.getId(), goal, plan));
        }
        return started;
    }

    /** Startet eine gespeicherte Run-Konfiguration wie die IDE: eigener Ordner, eigene Einstellungen, „Before launch“. EDT. */
    static void start(@NotNull Project project, @NotNull RunnerAndConfigurationSettings settings, @NotNull Executor executor) {
        ProjectGoals.launched(project, LastLaunch.configuration(
                SavedGoal.configuration(settings.getUniqueID(), settings.getName()), executor.getId()));
        ProgramRunnerUtil.executeConfiguration(settings, executor);
    }

    /** „Run“ oder „Debug“ wie beim letzten Start; fehlt das Plugin dafür inzwischen, „Run“. */
    static @NotNull Executor executor(@NotNull LastLaunch last) {
        Executor known = ExecutorRegistry.getInstance().getExecutorById(last.executor());
        return known == null ? DefaultRunExecutor.getRunExecutorInstance() : known;
    }

    /** Startet dasselbe noch einmal. Geht es nicht, sagt eine Meldung, warum. EDT. */
    static void repeat(@NotNull Project project, @NotNull LastLaunch last) {
        LaunchPlan.Ready plan = last.plan();
        if (plan == null) {
            String id = last.configurationId();
            RunnerAndConfigurationSettings settings = id == null ? null : IdeMaven.savedConfiguration(project, id);
            if (settings == null) {
                notStarted(project, last.name(), MavenDetectiveBundle.message("goal.reason.gone"));
            } else {
                start(project, settings, executor(last));
            }
            return;
        }
        new Task.Backgroundable(project, MavenDetectiveBundle.message("goal.starting", last.name()), true) {
            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                String reason = LaunchPlanner.whyNotAgain(plan, IdeMaven.launchContext(project, null));
                if (reason == null) {
                    start(project, plan, executor(last), last.run());
                } else {
                    notStarted(project, last.name(), reason);
                }
            }
        }.queue();
    }

    static void notStarted(@NotNull Project project, @NotNull String name, @Nls @NotNull String reason) {
        FixRunner.notify(project, MavenDetectiveBundle.message("goal.not.started", name, reason), NotificationType.WARNING);
    }
}
