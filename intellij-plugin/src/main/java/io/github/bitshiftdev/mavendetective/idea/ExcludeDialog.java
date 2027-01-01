package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.Disposer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;

/** „Ausschließen“: Wege wählen, Wirkung sehen, dann Vorschau mit Diff und schreiben. */
final class ExcludeDialog extends DialogWrapper {

    private final ExcludePanel panel;
    /** Stelle, die statt der Änderung geöffnet werden soll. */
    private @Nullable String location;

    private ExcludeDialog(@NotNull Project project, @NotNull ExcludePanel.Request request) {
        super(project, true);
        panel = new ExcludePanel(project, request, this::leaveFor, this::changed);
        Disposer.register(getDisposable(), panel);
        setTitle(MavenDetectiveBundle.message("exclude.title", request.ga()));
        init();
        changed();
    }

    /** Dialog zeigen und die gewählten Exclusions schreiben (EDT, modal). */
    static void open(@NotNull Project project, @NotNull ExcludePanel.Request request) {
        // Ungespeicherte Änderungen an POMs sollen in die Wirkung eingehen
        DependenciesPanel.saveUnsavedPoms();
        ExcludeDialog dialog = new ExcludeDialog(project, request);
        dialog.show();
        SimulatedChange change = dialog.panel.change();
        if (dialog.location != null) {
            FixRunner.openLocation(project, dialog.location);
        } else if (dialog.isOK() && change != null) {
            FixRunner.editPoms(project, change, MavenDetectiveBundle.message("command.add.exclusion"));
        }
    }

    private void leaveFor(@NotNull String place) {
        location = place;
        close(CANCEL_EXIT_CODE);
    }

    private void changed() {
        SimulatedChange change = panel.change();
        boolean preview = PomChanges.isPreviewEnabled() || change != null && change.needsPreview();
        setOKButtonText(MavenDetectiveBundle.message(preview ? "exclude.preview" : "exclude.apply"));
        setOKActionEnabled(change != null);
    }

    @Override
    protected @NotNull JComponent createCenterPanel() {
        return panel.component();
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return panel.preferredFocus();
    }

    @Override
    protected @NotNull String getDimensionServiceKey() {
        return "MavenDetective.Exclude";
    }
}
