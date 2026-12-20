package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorLocation;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorPolicy;
import com.intellij.openapi.fileEditor.FileEditorProvider;
import com.intellij.openapi.fileEditor.FileEditorState;
import com.intellij.openapi.fileTypes.PlainTextFileType;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.UserDataHolderBase;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.LightVirtualFile;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectivePanel;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import java.beans.PropertyChangeListener;
import java.util.function.Consumer;

/**
 * Konflikt-Matrix als Editor-Tab: Bei vielen Modulen und Versionen braucht sie Breite und Höhe, die das untere
 * Tool-Window nicht hat. Der Tab trägt eine eigene Seite {@link ConflictMatrixPanel} (Toolbar, Filter, Pin,
 * Kontextmenü wie im Tool-Window) mit eigenem Filterstand; die Matrix selbst teilt er über
 * {@link ConflictMatrixService} mit dem Tool-Window. Je Projekt gibt es höchstens einen solchen Tab.
 */
public final class ConflictMatrixEditor extends UserDataHolderBase implements FileEditor {

    /** Datei des Tabs; trägt nur den Titel. */
    static final class MatrixFile extends LightVirtualFile {
        MatrixFile() {
            super(MavenDetectiveBundle.message("matrix.editor.title"), PlainTextFileType.INSTANCE, "");
            setWritable(false);
        }
    }

    /** Öffnet {@link MatrixFile} mit diesem Editor statt als Text. */
    public static final class Provider implements FileEditorProvider, DumbAware {
        @Override
        public boolean accept(@NotNull Project project, @NotNull VirtualFile file) {
            return file instanceof MatrixFile;
        }

        @Override
        public @NotNull FileEditor createEditor(@NotNull Project project, @NotNull VirtualFile file) {
            return new ConflictMatrixEditor(project, (MatrixFile) file);
        }

        @Override
        public @NotNull String getEditorTypeId() {
            return "MavenDetective.ConflictMatrix";
        }

        @Override
        public @NotNull FileEditorPolicy getPolicy() {
            return FileEditorPolicy.HIDE_DEFAULT_EDITOR;
        }
    }

    /** Toolbar der Seite im Tool-Window: dieselbe Matrix im Editor-Tab öffnen, gewählte Zeile mitnehmen. */
    public static final class OpenAction extends DumbAwareAction {
        @Override
        public void update(@NotNull AnActionEvent e) {
            MavenDetectiveBundle.localize(this, e.getPresentation());
            ConflictMatrixPanel page = page(e);
            // Im Tab selbst sinnlos; ohne Seite (Find Action woanders) ausgegraut sichtbar
            e.getPresentation().setVisible(page == null || !page.isInEditor());
            e.getPresentation().setEnabled(page != null && !page.isInEditor());
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            ConflictMatrixPanel page = page(e);
            if (page == null || e.getProject() == null) {
                return;
            }
            String ga = page.selectedGa();
            open(e.getProject(), ga == null ? null : p -> p.select(ga));
        }

        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.EDT;
        }

        private static @Nullable ConflictMatrixPanel page(@NotNull AnActionEvent e) {
            return e.getData(DetectivePanel.KEY) instanceof ConflictMatrixPanel p ? p : null;
        }
    }

    private final MatrixFile file;
    private final ConflictMatrixPanel panel;

    ConflictMatrixEditor(@NotNull Project project, @NotNull MatrixFile file) {
        this.file = file;
        panel = new ConflictMatrixPanel(project, ConflictMatrixPanel.Place.EDITOR);
        Disposer.register(this, panel);
    }

    /** Tab öffnen (oder den offenen nach vorn holen) und die Seite darin an {@code then} geben (EDT). */
    static void open(@NotNull Project project, @Nullable Consumer<ConflictMatrixPanel> then) {
        MatrixFile f = openFile(project);
        FileEditor[] editors = FileEditorManager.getInstance(project).openFile(f != null ? f : new MatrixFile(), true, true);
        for (FileEditor ed : editors) {
            if (ed instanceof ConflictMatrixEditor m && then != null) {
                then.accept(m.panel);
            }
        }
    }

    /**
     * Sprung zur Matrix (Editor, Übersicht): in den offenen Tab, sonst ins Tool-Window – wer den Tab geöffnet hat,
     * will dort weiterarbeiten.
     */
    static void show(@NotNull Project project, @Nullable Consumer<ConflictMatrixPanel> then) {
        if (openFile(project) != null) {
            open(project, then);
        } else {
            Navigator.open(project, ConflictMatrixPanel.class, then);
        }
    }

    /** Die Datei des offenen Tabs; {@code null}, wenn keiner offen ist. */
    static @Nullable MatrixFile openFile(@NotNull Project project) {
        for (VirtualFile f : FileEditorManager.getInstance(project).getOpenFiles()) {
            if (f instanceof MatrixFile m) {
                return m;
            }
        }
        return null;
    }

    ConflictMatrixPanel panel() {
        return panel;
    }

    // ---- FileEditor ---------------------------------------------------------------------------

    @Override
    public @NotNull JComponent getComponent() {
        return panel;
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return panel.focusTarget();
    }

    @Override
    public @Nls @NotNull String getName() {
        return MavenDetectiveBundle.message("matrix.editor.title");
    }

    @Override
    public @NotNull VirtualFile getFile() {
        return file;
    }

    @Override
    public void setState(@NotNull FileEditorState state) {
    }

    @Override
    public boolean isModified() {
        return false;
    }

    @Override
    public boolean isValid() {
        return true;
    }

    @Override
    public void addPropertyChangeListener(@NotNull PropertyChangeListener listener) {
    }

    @Override
    public void removePropertyChangeListener(@NotNull PropertyChangeListener listener) {
    }

    @Override
    public @Nullable FileEditorLocation getCurrentLocation() {
        return null;
    }

    @Override
    public void dispose() {
        // die Seite hängt per Disposer an diesem Editor
    }
}
