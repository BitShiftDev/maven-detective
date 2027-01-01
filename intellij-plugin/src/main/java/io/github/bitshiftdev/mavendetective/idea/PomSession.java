package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.project.Project;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.ChangeEffect;
import io.github.bitshiftdev.mavendetective.core.deps.PomSimulation;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Die POMs des Projekts, wie sie beim Öffnen eines Dialogs auf der Platte stehen, und was eine Änderung daran bewirkt.
 * Ohne Swing; nur im Hintergrund und von einem Thread zur Zeit benutzen.
 */
final class PomSession {

    private final Project project;
    private final PomLocator locator;
    private final List<PomFile> poms;
    private final PomFile module;
    private final Current current;
    private @Nullable PomSimulation simulation;

    /** Leitet an den Abbruchpunkt des laufenden Aufrufs weiter; die POM-Zugriffe behalten ihren länger als einen davon. */
    private static final class Current implements Cancellation {
        private volatile Cancellation call = Cancellation.NONE;

        @Override
        public void check() {
            call.check();
        }
    }

    private PomSession(Project project, PomLocator locator, PomFile module, Current current) {
        this.project = project;
        this.locator = locator;
        this.module = module;
        this.current = current;
        poms = UpgradeSimulatorPanel.poms(project, locator, IdeMaven.reactorRoot(project));
    }

    /**
     * Liest die POMs; geht nie ins Netz.
     *
     * @param pom POM des Moduls
     * @return {@code null}, wenn sie nicht lesbar ist
     */
    static @Nullable PomSession open(@NotNull Project project, @NotNull Path pom, @NotNull Cancellation cancellation) {
        Current current = new Current();
        current.call = cancellation;
        PomLocator locator = DependenciesPanel.locator(project, IdeMaven.reactorRoot(project), null, current);
        PomFile module = locator.load(pom);
        return module == null ? null : new PomSession(project, locator, module, current);
    }

    @NotNull PomFile module() {
        return module;
    }

    @NotNull PomLocator locator() {
        return locator;
    }

    @NotNull List<PomFile> poms() {
        return poms;
    }

    /** Dateien, die geändert werden dürfen. */
    @NotNull Set<Path> files() {
        Set<Path> out = new HashSet<>();
        for (PomFile p : poms) {
            out.add(p.getFile());
        }
        return out;
    }

    /** Die Bäume aller Module von heute; entstehen beim ersten Aufruf, weil das bei vielen Modulen dauert. */
    @NotNull PomSimulation simulation(@NotNull Cancellation cancellation) {
        current.call = cancellation;
        if (simulation == null) {
            simulation = new PomSimulation(locator, poms, IdeMaven.dependencyTrees(project), current);
        }
        return simulation;
    }

    /** Ergebnis einer Simulation mit ihrer Wirkung auf {@code ga}. */
    @NotNull SimulatedChange change(@NotNull PomSimulation.Result result, @NotNull String ga) {
        return SimulatedChange.of(result, ChangeEffect.of(result, module, ga));
    }
}
