package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.Executor;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import org.jetbrains.annotations.NotNull;

/** „Letztes Goal wiederholen“: startet noch einmal, was zuletzt aus dem Popup, dem Menü oder hierüber lief, ohne Popup. */
public final class RepeatGoalAction extends AnAction implements DumbAware {

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    /** Ob es Modul oder Run-Konfiguration noch gibt, zeigt sich erst beim Start; dann sagt eine Meldung, was fehlt. */
    @Override
    public void update(@NotNull AnActionEvent e) {
        MavenDetectiveBundle.localize(this, e.getPresentation());
        Project project = e.getProject();
        boolean maven = project != null && IdeMaven.isMavenProject(project);
        LastLaunch last = maven ? ProjectGoals.last(project) : null;
        e.getPresentation().setVisible(maven);
        e.getPresentation().setEnabled(last != null);
        if (last == null) {
            return;
        }
        String name = StringUtil.shortenTextWithEllipsis(last.name(), FavouriteGoals.MAX_TEXT_CHARS, 0, true);
        e.getPresentation().setText(MavenDetectiveBundle.message("goal.repeat", name), false);
        Executor executor = MavenLauncher.executor(last);
        e.getPresentation().setDescription(MavenDetectiveBundle.message("goal.repeat.description",
                last.plan() == null ? last.name() : last.plan().command(), executor.getActionName()));
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        LastLaunch last = project == null ? null : ProjectGoals.last(project);
        if (last != null) {
            MavenLauncher.repeat(project, last);
        }
    }
}
