package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.ProgramRunnerUtil;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.icons.AllIcons;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** Favoriten im Menü „Maven“, unter den Einträgen für das Popup. Ein Klick startet sie mit Run für das gewählte Modul. */
public final class FavouriteGoals extends ActionGroup implements DumbAware {

    private static final int MAX_ENTRIES = 10;
    /** Länger wird kein Eintrag im Menü; die Statusleiste zeigt den ganzen Befehl. */
    private static final int MAX_TEXT_CHARS = 60;

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    /** Ob das gewählte Modul ein Plugin kennt, zeigt sich erst beim Start: Ein Menü soll dafür nichts lesen. */
    @Override
    public AnAction @NotNull [] getChildren(@Nullable AnActionEvent e) {
        Project project = e == null ? null : e.getProject();
        List<AnAction> out = new ArrayList<>();
        if (project != null && IdeMaven.isMavenProject(project)) {
            for (SavedGoal goal : ProjectGoals.of(project).lists().favourites()) {
                boolean gone = goal.kind() == SavedGoal.Kind.CONFIGURATION && IdeMaven.savedConfiguration(project, goal.value()) == null;
                if (!gone && out.size() < MAX_ENTRIES) {
                    out.add(new Start(goal));
                }
            }
        }
        return out.toArray(AnAction.EMPTY_ARRAY);
    }

    private static final class Start extends AnAction implements DumbAware {

        private final SavedGoal goal;

        Start(SavedGoal goal) {
            this.goal = goal;
            getTemplatePresentation().setText(StringUtil.shortenTextWithEllipsis(goal.name(), MAX_TEXT_CHARS, 0, true), false);
            getTemplatePresentation().setDescription(MavenDetectiveBundle.message("goal.favourite.description", goal.name()));
            getTemplatePresentation().setIcon(AllIcons.Nodes.Favorite);
        }

        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            Project project = e.getProject();
            if (project == null) {
                return;
            }
            if (goal.kind() == SavedGoal.Kind.CONFIGURATION) {
                RunnerAndConfigurationSettings settings = IdeMaven.savedConfiguration(project, goal.value());
                if (settings != null) {
                    ProgramRunnerUtil.executeConfiguration(settings, DefaultRunExecutor.getRunExecutorInstance());
                }
                return;
            }
            List<VirtualFile> selection = RunGoalAction.selection(project, e.getDataContext());
            MavenLauncher.Caret caret = RunGoalAction.caret(project, e.getDataContext());
            new Task.Backgroundable(project, MavenDetectiveBundle.message("goal.favourite.task", goal.name()), true) {
                @Override
                public void run(@NotNull ProgressIndicator indicator) {
                    String reason = start(project, selection, caret, goal, indicator);
                    if (reason != null) {
                        FixRunner.notify(project, MavenDetectiveBundle.message("goal.favourite.not.started", goal.name(), reason),
                                NotificationType.WARNING);
                    }
                }
            }.queue();
        }
    }

    /** @return warum es nicht geht; {@code null}: gestartet, oder der Nutzer hat schon eine Meldung bekommen */
    private static @Nls @Nullable String start(Project project, List<VirtualFile> selection, MavenLauncher.@Nullable Caret caret,
                                                 SavedGoal goal, ProgressIndicator indicator) {
        GoalSelection loaded = GoalSelection.load(project, selection, indicator::checkCanceled);
        GoalTargets targets = new GoalTargets(LaunchTarget.MODULE);
        targets.load(loaded.targets());
        if (targets.needsChoice()) {
            return MavenDetectiveBundle.message("goal.favourite.choose");
        }
        GoalTarget target = targets.current();
        GoalEntries entries = new GoalEntries(loaded.available(target), GoalMemory.Lists.EMPTY);
        // Mehrere sind es nur, wenn die gewählten Module verschiedene Versionen verwenden: Dann gilt die des ersten
        GoalEntry entry = entries.current(goal).get(0);
        if (target != null && entry instanceof GoalEntry.Unavailable unavailable) {
            return unavailable.reason();
        }
        LaunchPlan plan = MavenLauncher.plan(project, LaunchRequest.of(entry, target, entries.plugins()), caret);
        if (plan instanceof LaunchPlan.Ready ready) {
            // Einen Favoriten mit Geheimnis gibt es nicht, der Eintrag lässt sich also merken
            GoalRun run = new GoalRun(goal, ProjectGoals.paths(project).scope(target, loaded.ide()));
            MavenLauncher.start(project, ready, DefaultRunExecutor.getRunExecutorInstance(), run);
            return null;
        }
        return ((LaunchPlan.Blocked) plan).reason();
    }
}
