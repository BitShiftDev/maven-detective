package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.RunManagerListener;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.project.Project;
import com.intellij.util.xmlb.annotations.Attribute;
import com.intellij.util.xmlb.annotations.Tag;
import com.intellij.util.xmlb.annotations.XCollection;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** Legt das {@link GoalMemory} eines Projekts in dessen Workspace ab: für jeden Nutzer seines, nicht in Git. */
@Service(Service.Level.PROJECT)
@State(name = "MavenDetectiveGoals", storages = @Storage(StoragePathMacros.WORKSPACE_FILE))
final class ProjectGoals implements PersistentStateComponent<ProjectGoals.Stored> {

    /** Öffentliche Felder, damit die Plattform sie als XML ablegt. */
    public static final class Stored {
        @XCollection(style = XCollection.Style.v2)
        public List<Goal> favourites = new ArrayList<>();
        @XCollection(style = XCollection.Style.v2)
        public List<Goal> recent = new ArrayList<>();
    }

    /** Ein {@link SavedGoal}. */
    @Tag("goal")
    public static final class Goal {
        @Attribute
        public String kind;
        @Attribute
        public String value;
        @Attribute
        public String name;
    }

    private final GoalMemory memory = new GoalMemory();

    static @NotNull GoalMemory of(@NotNull Project project) {
        return project.getService(ProjectGoals.class).memory;
    }

    @Override
    public @NotNull Stored getState() {
        GoalMemory.Lists lists = memory.lists();
        Stored out = new Stored();
        out.favourites = stored(lists.favourites());
        out.recent = stored(lists.recent());
        return out;
    }

    @Override
    public void loadState(@NotNull Stored state) {
        memory.replace(new GoalMemory.Lists(saved(state.favourites), saved(state.recent)));
    }

    private static List<Goal> stored(List<SavedGoal> goals) {
        List<Goal> out = new ArrayList<>();
        for (SavedGoal g : goals) {
            Goal goal = new Goal();
            goal.kind = g.kind().name();
            goal.value = g.value();
            goal.name = g.name();
            out.add(goal);
        }
        return out;
    }

    private static List<SavedGoal> saved(List<Goal> goals) {
        List<SavedGoal> out = new ArrayList<>();
        for (Goal g : goals) {
            SavedGoal.Kind kind = kind(g.kind);
            if (kind != null && g.value != null) {
                out.add(new SavedGoal(kind, g.value, g.name == null ? g.value : g.name));
            }
        }
        return out;
    }

    /** {@code null}: eine Art, die erst eine neuere Version kennt. */
    private static SavedGoal.@Nullable Kind kind(@Nullable String name) {
        for (SavedGoal.Kind k : SavedGoal.Kind.values()) {
            if (k.name().equals(name)) {
                return k;
            }
        }
        return null;
    }

    /** Hält Einträge für Run-Konfigurationen aktuell, auch wenn das Popup nie offen war. */
    public static final class ConfigurationChanges implements RunManagerListener {

        private final Project project;

        public ConfigurationChanges(@NotNull Project project) {
            this.project = project;
        }

        /** Der Name gehört zur Kennung: Nach dem Umbenennen ist es für die IDE eine andere. */
        @Override
        public void runConfigurationChanged(@NotNull RunnerAndConfigurationSettings settings, @Nullable String existingId) {
            if (existingId != null && !existingId.equals(settings.getUniqueID())) {
                of(project).renamed(SavedGoal.configuration(existingId, ""), SavedGoal.configuration(settings.getUniqueID(), settings.getName()));
            }
        }

        /**
         * Eine Konfiguration in einer Datei des Projekts verschwindet auch beim Wechsel des Branches und kommt wieder. Sie
         * bleibt deshalb gemerkt; zu sehen ist sie nur, solange es sie gibt.
         */
        @Override
        public void runConfigurationRemoved(@NotNull RunnerAndConfigurationSettings settings) {
            if (settings.isStoredInLocalWorkspace()) {
                SavedGoal gone = SavedGoal.configuration(settings.getUniqueID(), settings.getName());
                // Beim Neuladen des Workspace meldet die IDE alle als entfernt und legt sie gleich wieder an
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (IdeMaven.savedConfiguration(project, gone.value()) == null) {
                        of(project).forget(gone);
                    }
                }, project.getDisposed());
            }
        }
    }
}
