package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.actionSystem.ActionPromoter;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys;
import com.intellij.openapi.actionSystem.PlatformDataKeys;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowId;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * „Goal ausführen…“: öffnet das Popup mit dem Ziel „Modul“, {@link InRoot} dasselbe mit dem Ziel „Root“. Das zuletzt
 * gewählte Ziel merkt es sich nicht, damit dieselbe Taste immer dasselbe tut.
 */
public class RunGoalAction extends AnAction implements DumbAware, ActionPromoter {

    /** „Goal im Root ausführen…“. */
    public static final class InRoot extends RunGoalAction {

        public InRoot() {
            super(LaunchTarget.ROOT);
        }
    }

    private final LaunchTarget start;

    public RunGoalAction() {
        this(LaunchTarget.MODULE);
    }

    private RunGoalAction(@NotNull LaunchTarget start) {
        this.start = start;
        // Ein Popup ist für die IDE ein modaler Kontext. Nur diese Aktionen sollen darin gelten, nicht alle Kürzel der IDE
        setEnabledInModalContext(true);
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        MavenDetectiveBundle.localize(this, e.getPresentation());
        Project project = e.getProject();
        boolean dialog = Boolean.TRUE.equals(e.getData(PlatformCoreDataKeys.IS_MODAL_CONTEXT)) && e.getData(GoalPanel.KEY) == null;
        e.getPresentation().setEnabledAndVisible(project != null && !dialog && IdeMaven.isMavenProject(project));
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        GoalPanel open = e.getData(GoalPanel.KEY);
        if (open != null) {
            open.restart(start);
        } else if (project != null) {
            show(project, selection(project, e.getDataContext()), caret(project, e.getDataContext()));
        }
    }

    private void show(Project project, List<VirtualFile> selection, MavenLauncher.@Nullable Caret caret) {
        JBPopup[] self = {null};
        GoalPanel panel = new GoalPanel(project, selection, caret, start, () -> self[0].cancel());
        self[0] = JBPopupFactory.getInstance().createComponentPopupBuilder(panel, panel.search)
                .setProject(project)
                .setRequestFocus(true)
                .setResizable(true)
                .setCancelOnClickOutside(true)
                .setCancelKeyEnabled(false)   // Esc bricht zuerst einen Download ab, das entscheidet das Panel
                .createPopup();
        Disposer.register(self[0], panel);
        self[0].showCenteredInCurrentWindow(project);
    }

    /**
     * Was das Modul bestimmt: in der Projektansicht und im Maven-Fenster die Auswahl, sonst die offene Datei. Leer, wenn
     * es beides nicht gibt.
     */
    static @NotNull List<VirtualFile> selection(@NotNull Project project, @NotNull DataContext context) {
        ToolWindow window = context.getData(PlatformDataKeys.TOOL_WINDOW);
        if (window != null && (ToolWindowId.PROJECT_VIEW.equals(window.getId()) || IdeMaven.TOOL_WINDOW_ID.equals(window.getId()))) {
            VirtualFile[] files = context.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY);
            if (files != null && files.length > 0) {
                return List.of(files);
            }
            // Im Maven-Fenster hat nur ein Modul selbst Dateien, nicht die Phasen und Plugins darunter
            VirtualFile file = context.getData(CommonDataKeys.VIRTUAL_FILE);
            if (file != null) {
                return List.of(file);
            }
        }
        VirtualFile edited = context.getData(CommonDataKeys.EDITOR) == null ? null : context.getData(CommonDataKeys.VIRTUAL_FILE);
        if (edited != null) {
            return List.of(edited);
        }
        VirtualFile[] shown = FileEditorManager.getInstance(project).getSelectedFiles();
        return shown.length == 0 ? List.of() : List.of(shown[0]);
    }

    /**
     * Offene Datei und Einfügemarke für Platzhalter wie {@code $class$}, auch wenn der Fokus woanders ist; {@code null}: keine
     * Datei offen.
     */
    static MavenLauncher.@Nullable Caret caret(@NotNull Project project, @NotNull DataContext context) {
        Editor focused = context.getData(CommonDataKeys.EDITOR);
        for (Editor editor : new Editor[] {focused, FileEditorManager.getInstance(project).getSelectedTextEditor()}) {
            // Die Konsole ist auch ein Editor, hat aber keine Datei
            VirtualFile file = editor == null ? null : FileDocumentManager.getInstance().getFile(editor.getDocument());
            if (file != null) {
                return new MavenLauncher.Caret(file, editor.getCaretModel().getOffset());
            }
        }
        return null;
    }

    /** Die eigenen Aktionen dieser Klasse, die auf einer Taste mit Maven Helper zurückstehen. */
    @Override
    public @Nullable List<AnAction> suppress(@NotNull List<? extends AnAction> actions, @NotNull DataContext context) {
        return GoalShortcuts.giveWay(this, actions) ? List.of(this) : null;
    }

    @Override
    public @Nullable List<AnAction> promote(@NotNull List<? extends AnAction> actions, @NotNull DataContext context) {
        return GoalShortcuts.comesFirst(this, actions) ? List.of(this) : null;
    }
}
