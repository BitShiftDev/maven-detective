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
import com.intellij.util.xmlb.annotations.Property;
import com.intellij.util.xmlb.annotations.Tag;
import com.intellij.util.xmlb.annotations.XCollection;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Legt ab, was sich ein Projekt zu seinen Goals merkt, in dessen Workspace: für jeden Nutzer seines, nicht in Git. */
@Service(Service.Level.PROJECT)
@State(name = "MavenDetectiveGoals", storages = @Storage(StoragePathMacros.WORKSPACE_FILE))
final class ProjectGoals implements PersistentStateComponent<ProjectGoals.Stored> {

    /** Öffentliche Felder, damit die Plattform sie als XML ablegt. */
    public static final class Stored {
        @XCollection(style = XCollection.Style.v2)
        public List<Goal> favourites = new ArrayList<>();
        @XCollection(style = XCollection.Style.v2)
        public List<Goal> recent = new ArrayList<>();
        /** Das neueste zuerst. */
        @XCollection(style = XCollection.Style.v2)
        public List<StoredResult> results = new ArrayList<>();
        @Property(surroundWithTag = false)
        public StoredLaunch last;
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

        static @NotNull Goal of(@NotNull SavedGoal goal) {
            Goal out = new Goal();
            out.kind = goal.kind().name();
            out.value = goal.value();
            out.name = goal.name();
            return out;
        }

        /** {@code null}: unvollständig, oder eine Art, die erst eine neuere Version kennt. */
        @Nullable SavedGoal saved() {
            for (SavedGoal.Kind k : SavedGoal.Kind.values()) {
                if (k.name().equals(kind) && value != null) {
                    return new SavedGoal(k, value, name == null ? value : name);
                }
            }
            return null;
        }
    }

    private final GoalMemory memory = new GoalMemory();
    private final GoalResults results = new GoalResults();
    private final ProjectPaths paths;
    private volatile @Nullable LastLaunch last;

    ProjectGoals(@NotNull Project project) {
        String base = project.getBasePath();
        paths = new ProjectPaths(base == null ? null : Path.of(base));
    }

    private static @NotNull ProjectGoals in(@NotNull Project project) {
        return project.getService(ProjectGoals.class);
    }

    /** Favoriten und zuletzt benutzte. */
    static @NotNull GoalMemory of(@NotNull Project project) {
        return in(project).memory;
    }

    static @NotNull GoalResults results(@NotNull Project project) {
        return in(project).results;
    }

    static @NotNull ProjectPaths paths(@NotNull Project project) {
        return in(project).paths;
    }

    /** {@code null}: In diesem Projekt ist noch nichts gestartet. */
    static @Nullable LastLaunch last(@NotNull Project project) {
        return in(project).last;
    }

    static void launched(@NotNull Project project, @NotNull LastLaunch launch) {
        in(project).last = launch;
    }

    @Override
    public @NotNull Stored getState() {
        GoalMemory.Lists lists = memory.lists();
        Stored out = new Stored();
        out.favourites = stored(lists.favourites());
        out.recent = stored(lists.recent());
        for (GoalResults.Result r : results.all()) {
            out.results.add(StoredResult.of(r));
        }
        LastLaunch launch = last;
        out.last = launch == null || !launch.isStorable() ? null : StoredLaunch.of(launch, paths);
        return out;
    }

    @Override
    public void loadState(@NotNull Stored state) {
        memory.replace(new GoalMemory.Lists(saved(state.favourites), saved(state.recent)));
        List<GoalResults.Result> known = new ArrayList<>();
        for (StoredResult r : state.results) {
            GoalResults.Result result = r.result();
            if (result != null) {
                known.add(result);
            }
        }
        results.replace(known);
        last = state.last == null ? null : state.last.launch(paths);
    }

    private static List<Goal> stored(List<SavedGoal> goals) {
        List<Goal> out = new ArrayList<>();
        for (SavedGoal g : goals) {
            out.add(Goal.of(g));
        }
        return out;
    }

    private static List<SavedGoal> saved(List<Goal> goals) {
        List<SavedGoal> out = new ArrayList<>();
        for (Goal g : goals) {
            SavedGoal goal = g.saved();
            if (goal != null) {
                out.add(goal);
            }
        }
        return out;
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
                SavedGoal before = SavedGoal.configuration(existingId, "");
                SavedGoal after = SavedGoal.configuration(settings.getUniqueID(), settings.getName());
                of(project).renamed(before, after);
                results(project).renamed(before, after);
                LastLaunch launch = last(project);
                if (launch != null) {
                    launched(project, launch.renamed(before, after));
                }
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
                        results(project).forget(gone);
                    }
                }, project.getDisposed());
            }
        }
    }
}
