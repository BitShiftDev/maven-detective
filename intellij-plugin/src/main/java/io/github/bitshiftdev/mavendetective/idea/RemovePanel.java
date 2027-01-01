package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.project.Project;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.DeclaredPlace;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;

/** „Entfernen“: wo die direkte Dependency steht und was ohne sie gilt. Zu wählen gibt es nichts. */
final class RemovePanel extends ChangePanel<RemovePanel.Found> {

    /** @param place {@code null}, wenn in den POMs keine solche Dependency steht */
    record Found(@Nullable DeclaredPlace place) {
    }

    private final DepNode dependency;

    /** @param dependency direkte Dependency aus dem Baum des Moduls */
    RemovePanel(@NotNull Project project, @NotNull Target target, @NotNull DepNode dependency, @NotNull Host host) {
        super(project, target, host, FIT_CONTENT, MavenDetectiveBundle.message("remove.usage.hint"));
        this.dependency = dependency;
        start(MavenDetectiveBundle.message("remove.searching", target.ga()));
    }

    @Override
    protected @NotNull Found plan(@NotNull PomSession session, @NotNull Cancellation cancellation) {
        return new Found(DeclaredPlace.removal(session.locator().model(session.module()), dependency, session.files()));
    }

    @Override
    protected void show(@NotNull Found found, @NotNull PomSession session) {
        DeclaredPlace place = found.place();
        if (place == null) {
            choice(text(MavenDetectiveBundle.message("remove.not.found", target.ga(), session.module().getArtifactId())));
            nothing(MavenDetectiveBundle.message("remove.impossible"));
            return;
        }
        String file = PomDiffView.label(place.getPom().getFile());
        choice(text(MavenDetectiveBundle.message("remove.place", place.getLabel(), file, String.valueOf(place.getLine()))));
        if (place.getBlocked() != null) {
            blocked(place.getBlocked(), place.getOpen());
            nothing(MavenDetectiveBundle.message("remove.impossible"));
            return;
        }
        if (place.isManaged()) {
            note(text(MavenDetectiveBundle.message("remove.managed")));
        }
        simulate(simulation -> simulation.apply(place.getFixes()));
    }

    @Override
    @Nullable JComponent preferredFocus() {
        return null;
    }
}
