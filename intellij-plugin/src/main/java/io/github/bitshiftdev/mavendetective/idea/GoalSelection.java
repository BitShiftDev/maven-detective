package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Was sich für gewählte Dateien starten lässt und wofür.
 *
 * @param ide      Stand, auf dem die Pläne entstehen; die offene Datei fehlt darin
 * @param runs     was die Run-Konfigurationen starten, Schlüssel ist ihre Kennung
 * @param profiles Profile, die die IDE kennt, auch je Modul
 * @param plugins  Plugins der gewählten Module, ohne Modul die der Root-Builds; Schlüssel ist die POM
 */
record GoalSelection(@NotNull LaunchContext ide, @NotNull List<GoalTarget> targets,
                     @NotNull List<GoalEntry.Configuration> configurations, @NotNull Map<String, ShownRun> runs,
                     @NotNull KnownProfiles profiles, @NotNull Map<Path, List<GoalPlugin>> plugins) {

    /** Liest Modell, Run-Konfigurationen und Beschreibungen der Plugins, nichts davon aus dem Netz. Nicht auf dem EDT aufrufen. */
    static @NotNull GoalSelection load(@NotNull Project project, @NotNull List<VirtualFile> files, @NotNull Cancellation check) {
        List<Path> poms = IdeMaven.pomsOf(project, files);
        check.check();
        LaunchContext ide = IdeMaven.launchContext(project, null);
        List<Path> modules = new ArrayList<>(poms);
        if (poms.isEmpty()) {
            for (ReactorModule root : ide.roots()) {
                modules.add(root.pom());
            }
        }
        return new GoalSelection(ide, GoalTarget.of(poms, ide), IdeMaven.goalConfigurations(project),
                IdeMaven.shownConfigurations(project), IdeMaven.profiles(project),
                IdeMaven.goalPlugins(project, modules, check));
    }

    /** Was es für dieses Ziel gibt; ohne Modul wählt es den Build, und damit dessen Plugins. */
    @NotNull GoalEntries.Available available(@Nullable GoalTarget target) {
        return IdeMaven.goals(configurations, plugins(target), profiles.all());
    }

    /**
     * Was für einen Befehl mit dieser Wahl gilt.
     *
     * @param target {@code null}: Der Nutzer hat noch keines gewählt; {@code .mvn/maven.config} zählt dann nicht mit
     */
    @NotNull LaunchState state(@NotNull List<String> command, @Nullable GoalTarget target, @NotNull LaunchChoice choice) {
        ReactorModule root = target == null || target.poms().isEmpty() ? null
                : LaunchPlanner.rootOf(target.poms().get(0), ide.roots());
        return EffectiveCommand.state(command, ide, root == null ? List.of() : ide.mavenConfig(root), choice);
    }

    /**
     * Profile, die es im Projekt gibt, aber in keinem Modul, das dieser Lauf baut. Leer auch dann, wenn nicht sicher ist, was
     * er baut: Ein falscher Hinweis wäre schlimmer als ein fehlender.
     */
    @NotNull List<String> missingProfiles(@NotNull LaunchPlan.Ready plan) {
        if (plan.profiles().isEmpty()) {
            return List.of();
        }
        Set<ReactorModule> built = BuiltModules.of(plan, ide, profiles);
        return built == null ? List.of() : profiles.missingIn(built, plan.profiles().keySet());
    }

    /**
     * Plugins, deren Goals zu diesem Ziel passen.
     *
     * @param target {@code null}: Der Nutzer hat noch keines gewählt, es gelten alle
     */
    @NotNull List<GoalPlugin> plugins(@Nullable GoalTarget target) {
        List<GoalPlugin> out = new ArrayList<>();
        for (Path pom : target == null ? plugins.keySet() : target.poms()) {
            out.addAll(plugins.getOrDefault(pom, List.of()));
        }
        return out;
    }
}
