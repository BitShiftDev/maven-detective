package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorPolicy;
import com.intellij.openapi.fileEditor.FileEditorProvider;
import com.intellij.openapi.fileEditor.FileEditorState;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.UserDataHolderBase;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent;
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import java.beans.PropertyChangeListener;
import java.util.List;

/**
 * Tab „Dependencies“ neben dem Text einer POM: die Seite {@link DependenciesPanel}, fest auf das Modul dieser Datei.
 * Der Text bleibt der erste Tab; die Seite lädt erst, wenn sie zu sehen ist.
 */
public final class DependenciesEditor extends UserDataHolderBase implements FileEditor {

    static final String TYPE_ID = "MavenDetective.Dependencies";

    /** Bietet den Tab für POMs an, wenn die Einstellung ihn zeigt ({@link DetectiveSettings#isDependenciesTab()}). */
    public static final class Provider implements FileEditorProvider, DumbAware {

        /**
         * Läuft beim Öffnen jeder Datei und liest deshalb nichts. Eine {@code pom.xml} zählt immer: Beim Öffnen vor dem
         * Import kennt die IDE noch kein Modul. POMs im lokalen Repository heißen anders und sind keine Module.
         */
        @Override
        public boolean accept(@NotNull Project project, @NotNull VirtualFile file) {
            return file.isInLocalFileSystem() && !file.isDirectory()
                    && DetectiveSettings.getInstance().isDependenciesTab()
                    && ("pom.xml".equals(file.getName()) || IdeMaven.isModule(project, file));
        }

        @Override
        public @NotNull FileEditor createEditor(@NotNull Project project, @NotNull VirtualFile file) {
            return new DependenciesEditor(project, file);
        }

        @Override
        public @NotNull String getEditorTypeId() {
            return TYPE_ID;
        }

        @Override
        public @NotNull FileEditorPolicy getPolicy() {
            return FileEditorPolicy.PLACE_AFTER_DEFAULT_EDITOR;
        }
    }

    private final VirtualFile file;
    private final DependenciesPanel panel;

    DependenciesEditor(@NotNull Project project, @NotNull VirtualFile file) {
        this.file = file;
        panel = new DependenciesPanel(project, file);
        Disposer.register(this, panel);
        project.getMessageBus().connect(this).subscribe(VirtualFileManager.VFS_CHANGES, new BulkFileListener() {
            @Override
            public void after(@NotNull List<? extends @NotNull VFileEvent> events) {
                for (VFileEvent event : events) {
                    if (changesPath(event)) {
                        panel.outdate();   // das Modul gehört zum alten Pfad
                        return;
                    }
                }
            }
        });
    }

    /** Wurde die Datei oder ein Ordner darüber umbenannt oder verschoben? */
    private boolean changesPath(VFileEvent event) {
        boolean moved = event instanceof VFileMoveEvent
                || event instanceof VFilePropertyChangeEvent change && VirtualFile.PROP_NAME.equals(change.getPropertyName());
        VirtualFile changed = moved ? event.getFile() : null;
        return changed != null && VfsUtilCore.isAncestor(changed, file, false);
    }

    @NotNull DependenciesPanel panel() {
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
        return MavenDetectiveBundle.message("dependencies.editor.title");
    }

    @Override
    public @NotNull VirtualFile getFile() {
        return file;
    }

    @Override
    public void selectNotify() {
        panel.setSelected(true);
    }

    @Override
    public void deselectNotify() {
        panel.setSelected(false);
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
        return file.isValid();
    }

    @Override
    public void addPropertyChangeListener(@NotNull PropertyChangeListener listener) {
    }

    @Override
    public void removePropertyChangeListener(@NotNull PropertyChangeListener listener) {
    }

    @Override
    public void dispose() {
        // die Seite hängt per Disposer an diesem Editor
    }
}
