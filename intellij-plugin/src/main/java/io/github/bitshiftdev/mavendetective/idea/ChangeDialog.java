package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.Disposer;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JButton;
import javax.swing.JComponent;
import java.util.function.Function;

/** Dialog um ein {@link ChangePanel}: Wirkung sehen, dann Vorschau mit Diff und schreiben. */
final class ChangeDialog extends DialogWrapper {

    /**
     * Texte einer Aktion.
     *
     * @param apply   Knopf, wenn keine Vorschau folgt
     * @param command Name des Undo-Schritts
     */
    private record Labels(@Nls @NotNull String title, @Nls @NotNull String apply, @Nls @NotNull String command) {
    }

    private final ChangePanel<?> panel;
    private final Labels labels;
    /** Stelle, die statt der Änderung geöffnet werden soll. */
    private @Nullable String location;

    private ChangeDialog(@NotNull Project project, @NotNull Labels labels, @NotNull Function<ChangePanel.Host, ChangePanel<?>> content) {
        super(project, true);
        this.labels = labels;
        panel = content.apply(new ChangePanel.Host() {
            @Override
            public void open(@NotNull String place) {
                location = place;
                close(CANCEL_EXIT_CODE);
            }

            @Override
            public void changed() {
                ChangeDialog.this.changed();
            }

            @Override
            public @Nullable JComponent button() {
                JButton ok = getButton(getOKAction());
                return ok != null && ok.isEnabled() ? ok : getButton(getCancelAction());
            }
        });
        Disposer.register(getDisposable(), panel);
        setTitle(labels.title());
        init();
        changed();
    }

    /**
     * @param direct direkte Dependency, unter der die gewählte Zeile steht; {@code null}, wenn sie das Artefakt als
     *               Ganzes meint
     */
    static void exclude(@NotNull Project project, @NotNull ChangePanel.Target target, @Nullable DepNode direct,
                        @NotNull FixRunner.Then then) {
        open(project, then, new Labels(MavenDetectiveBundle.message("exclude.title", target.ga()),
                MavenDetectiveBundle.message("exclude.apply"),
                MavenDetectiveBundle.message("command.add.exclusion")), host -> new ExcludePanel(project, target, direct, host));
    }

    /** @param dependency direkte Dependency des Moduls */
    static void remove(@NotNull Project project, @NotNull ChangePanel.Target target, @NotNull DepNode dependency,
                       @NotNull FixRunner.Then then) {
        open(project, then, new Labels(MavenDetectiveBundle.message("remove.title", target.ga()),
                MavenDetectiveBundle.message("remove.apply"),
                MavenDetectiveBundle.message("command.remove.dependency")), host -> new RemovePanel(project, target, dependency, host));
    }

    static void setVersion(@NotNull Project project, @NotNull ChangePanel.Target target, @NotNull FixRunner.Then then) {
        open(project, then, new Labels(MavenDetectiveBundle.message("version.title", target.ga()),
                MavenDetectiveBundle.message("version.apply"),
                MavenDetectiveBundle.message("command.pin.version")), host -> new VersionPanel(project, target, host));
    }

    /** Dialog zeigen und die Änderung schreiben (EDT, modal). */
    private static void open(Project project, FixRunner.Then then, Labels labels,
                             Function<ChangePanel.Host, ChangePanel<?>> content) {
        // Ungespeicherte Änderungen an POMs sollen in die Wirkung eingehen
        DependenciesPanel.saveUnsavedPoms();
        ChangeDialog dialog = new ChangeDialog(project, labels, content);
        dialog.show();
        SimulatedChange change = dialog.panel.change();
        if (dialog.location != null) {
            FixRunner.openLocation(project, dialog.location);
        } else if (dialog.isOK() && change != null) {
            FixRunner.editPoms(project, change, labels.command(), then);
        }
    }

    private void changed() {
        if (panel == null) {
            return;   // der Inhalt meldet sich schon, während er entsteht
        }
        SimulatedChange change = panel.change();
        boolean preview = PomChanges.isPreviewEnabled() || change != null && change.needsPreview();
        setOKButtonText(preview ? MavenDetectiveBundle.message("change.preview") : labels.apply());
        setOKActionEnabled(change != null);
    }

    @NotNull ChangePanel<?> panel() {
        return panel;
    }

    @Override
    protected @NotNull JComponent createCenterPanel() {
        return panel.component();
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return panel.initialFocus();
    }

    @Override
    protected @NotNull String getDimensionServiceKey() {
        return "MavenDetective." + panel.getClass().getSimpleName();
    }
}
