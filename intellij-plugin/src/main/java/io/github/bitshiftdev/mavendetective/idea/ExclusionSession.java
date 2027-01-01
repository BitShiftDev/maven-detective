package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.project.Project;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.ChangeEffect;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ExclusionPlanner;
import io.github.bitshiftdev.mavendetective.core.deps.PomSimulation;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Ein Artefakt aus einem Modul ausschließen, ohne Swing: die Wege, auf denen es kommt, und die Wirkung einer Auswahl
 * davon auf alle Module. Nur im Hintergrund und von einem Thread zur Zeit benutzen.
 */
final class ExclusionSession {

    private final Project project;
    private final List<PomFile> poms;
    private final PomFile module;
    private final PomLocator locator;
    private final ExclusionPlanner.Plan plan;
    /** Der laufende Aufruf; die POM-Zugriffe behalten ihren Abbruchpunkt länger als einen davon. */
    private final Current current;
    /** Entsteht mit der ersten Auswahl: Alle Module aufzulösen dauert länger, als die Wege zu finden. */
    private @Nullable PomSimulation simulation;

    /** Leitet an den Abbruchpunkt des laufenden Aufrufs weiter. */
    private static final class Current implements Cancellation {
        private volatile Cancellation call = Cancellation.NONE;

        @Override
        public void check() {
            call.check();
        }
    }

    private ExclusionSession(Project project, PomLocator locator, PomFile module, String ga, Current current) {
        this.project = project;
        this.locator = locator;
        this.module = module;
        this.current = current;
        poms = UpgradeSimulatorPanel.poms(project, locator, IdeMaven.reactorRoot(project));
        plan = new ExclusionPlanner(locator, poms, current).plan(module, ga);
    }

    /**
     * Sucht die Wege; geht nie ins Netz.
     *
     * @param pom POM des Moduls
     * @param ga  auszuschließendes Artefakt als {@code groupId:artifactId}
     * @return {@code null}, wenn die POM des Moduls nicht lesbar ist
     */
    static @Nullable ExclusionSession open(@NotNull Project project, @NotNull Path pom, @NotNull String ga,
                                           @NotNull Cancellation cancellation) {
        Current current = new Current();
        current.call = cancellation;
        PomLocator locator = DependenciesPanel.locator(project, IdeMaven.reactorRoot(project), null, current);
        PomFile module = locator.load(pom);
        return module == null ? null : new ExclusionSession(project, locator, module, ga, current);
    }

    @NotNull PomFile module() {
        return module;
    }

    @NotNull ExclusionPlanner.Plan plan() {
        return plan;
    }

    /**
     * Welche Wege anfangs gewählt sind: der über {@code direct}, sonst alle, an denen sich etwas ändern lässt.
     *
     * @param direct direkte Dependency, unter der die gewählte Zeile steht; {@code null}, wenn die Zeile das Artefakt
     *               als Ganzes meint
     */
    @NotNull List<ExclusionPlanner.Way> preselected(@Nullable DepNode direct) {
        List<ExclusionPlanner.Way> all = new ArrayList<>();
        for (ExclusionPlanner.Way way : plan.getWays()) {
            if (way.getFix() == null) {
                continue;
            }
            if (direct != null && way.startsAt(direct)) {
                return List.of(way);
            }
            all.add(way);
        }
        return all;
    }

    /** Wirkung, wenn das Artefakt auf {@code ways} ausgeschlossen wird; Wege ohne Änderung zählen nicht. */
    @NotNull SimulatedChange simulate(@NotNull List<ExclusionPlanner.Way> ways, @NotNull Cancellation cancellation) {
        current.call = cancellation;
        if (simulation == null) {
            simulation = new PomSimulation(locator, poms, IdeMaven.dependencyTrees(project), current);
        }
        List<FixAction> fixes = new ArrayList<>();
        for (ExclusionPlanner.Way way : ways) {
            if (way.getFix() != null) {
                fixes.add(way.getFix());
            }
        }
        PomSimulation.Result result = simulation.apply(fixes);
        return SimulatedChange.of(fixes, result, ChangeEffect.of(result, module, plan.getArtifact()));
    }
}
