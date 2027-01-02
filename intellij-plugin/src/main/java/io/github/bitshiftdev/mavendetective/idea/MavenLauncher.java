package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.Executor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Startet Goals aus Maven Detective: erst {@link #plan}, dann {@link #start} mit genau diesem Plan. Was der Plan anzeigt,
 * ist deshalb, was läuft.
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
        return IdeMaven.start(project, plan, executor, goal);
    }
}
