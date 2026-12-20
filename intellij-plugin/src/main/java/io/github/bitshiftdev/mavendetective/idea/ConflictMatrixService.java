package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.ControlFlowException;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.check.ProjectPoms;
import io.github.bitshiftdev.mavendetective.core.deps.ConflictMatrix;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.PomFile;
import io.github.bitshiftdev.mavendetective.core.deps.PomLocator;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Konflikt-Matrix (A2) eines Projekts, geteilt von allen Ansichten – Seite im Tool-Window und Editor-Tab.
 * Gerechnet wird einmal je Anlass (Öffnen, Klick, Maven-Import), nicht einmal je Ansicht; alle Ansichten
 * zeigen denselben Stand. Zustand und Listener nur auf dem EDT.
 */
@Service(Service.Level.PROJECT)
public final class ConflictMatrixService implements Disposable {

    private static final Logger LOG = Logger.getInstance(ConflictMatrixService.class);

    /** Ansicht der Matrix; alle Aufrufe auf dem EDT. */
    public interface Listener {
        /** Eine Rechnung beginnt ({@code true}) oder endet, auch durch Abbruch oder Fehler ({@code false}). */
        void loading(boolean running);

        /** Neue Matrix; {@link #matrix()} liefert sie schon. */
        void matrixChanged();

        /** Rechnung mit Ausnahme beendet; die bisherige Matrix bleibt (schon protokolliert). */
        void failed(@NotNull Throwable error);
    }

    private final Project project;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private @Nullable ConflictMatrix matrix;
    /** Mindestens eine Rechnung kam durch; danach rechnet eine neue Ansicht nicht von selbst. */
    private boolean loaded;
    private boolean running;
    /** Zählt Läufe; ein neuerer Lauf oder {@link #cancel()} verwirft ältere Ergebnisse. */
    private volatile int generation;
    private volatile boolean disposed;

    public ConflictMatrixService(@NotNull Project project) {
        this.project = project;
        AnalysisResults.getInstance(project).addListener(new AnalysisResults.Listener() {
            @Override
            public void changed(@NotNull AnalysisResults.Analysis analysis, @NotNull AnalysisResults.Summary summary) {
            }

            /** Günstig: nach jedem Import von selbst neu rechnen – aber nur, wenn jemand die Matrix zeigt. */
            @Override
            public void mavenImported() {
                if (!listeners.isEmpty()) {
                    reload(false);
                }
            }
        }, this);
    }

    public static @NotNull ConflictMatrixService getInstance(@NotNull Project project) {
        return project.getService(ConflictMatrixService.class);
    }

    /** Meldet {@code l} ab, sobald {@code parent} entsorgt wird. */
    public void addListener(@NotNull Listener l, @NotNull Disposable parent) {
        listeners.add(l);
        Disposer.register(parent, () -> listeners.remove(l));
    }

    /** Letzte Matrix; {@code null} vor der ersten Rechnung und ohne Maven-Projekt. */
    public @Nullable ConflictMatrix matrix() {
        return matrix;
    }

    public boolean isRunning() {
        return running;
    }

    /** Für eine neue Ansicht: rechnen, wenn es noch keinen Stand gibt und keiner kommt. */
    public void ensureLoaded() {
        if (!loaded && !running) {
            reload(false);
        }
    }

    /**
     * Neu rechnen (im Hintergrund); ein laufender älterer Lauf wird verworfen.
     *
     * @param save ungespeicherte POMs vorher speichern – nur auf Klick des Nutzers; beim automatischen Lauf (Öffnen,
     *             nach einem Import) würde eine halb getippte {@code pom.xml} sonst ungefragt gespeichert
     */
    public void reload(boolean save) {
        if (disposed || project.isDisposed()) {
            return;
        }
        if (save) {
            DependenciesPanel.saveUnsavedPoms();
        }
        int gen = ++generation;
        AnalysisResults.getInstance(project).running(AnalysisResults.Analysis.CONFLICTS);
        setRunning(true);
        Cancellation check = () -> {
            if (disposed || project.isDisposed() || gen != generation) {
                throw new ProcessCanceledException();
            }
        };
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            ConflictMatrix result = null;
            Throwable error = null;
            try {
                result = compute(project, check);
            } catch (Throwable e) {
                if (!(e instanceof ControlFlowException)) {
                    error = e;
                }
            } finally {
                ConflictMatrix r = result;
                Throwable err = error;
                // immer zurückmelden, sonst stünden Ladeanzeige und „läuft“ für immer
                ApplicationManager.getApplication().invokeLater(() -> finish(gen, r, err),
                        ModalityState.defaultModalityState(), o -> disposed || project.isDisposed());
            }
            if (error instanceof Error) {
                throw (Error) error;   // nach der Rückmeldung an die Plattform weiterreichen
            }
        });
    }

    /** Laufende Rechnung verwerfen; Ansichten und Übersicht kehren sofort zum Stand davor zurück. */
    public void cancel() {
        if (!running) {
            return;
        }
        generation++;
        AnalysisResults.getInstance(project).aborted(AnalysisResults.Analysis.CONFLICTS);
        setRunning(false);
    }

    /**
     * Ende eines Laufs (EDT). Ohne Ergebnis und ohne Fehler wurde er abgebrochen (Plattform oder Abbruchpunkt).
     * Gehört der Lauf nicht zur aktuellen Generation, kommt noch ein neuerer oder er wurde schon verworfen.
     */
    private void finish(int gen, @Nullable ConflictMatrix result, @Nullable Throwable error) {
        if (gen != generation) {
            return;
        }
        AnalysisResults results = AnalysisResults.getInstance(project);
        setRunning(false);
        if (error != null) {
            LOG.warn("Maven Detective: Konflikt-Matrix fehlgeschlagen", error);
            results.aborted(AnalysisResults.Analysis.CONFLICTS);
            for (Listener l : listeners) {
                l.failed(error);
            }
            return;
        }
        matrix = result;
        loaded = true;
        results.set(AnalysisResults.Analysis.CONFLICTS, summary(result));
        PomInsights.getInstance(project).setConflicts(result);
        for (Listener l : listeners) {
            l.matrixChanged();
        }
    }

    private void setRunning(boolean value) {
        if (running == value) {
            return;
        }
        running = value;
        for (Listener l : listeners) {
            l.loading(value);
        }
    }

    private static AnalysisResults.Summary summary(@Nullable ConflictMatrix m) {
        if (m == null) {
            return AnalysisResults.Summary.NOT_CHECKED;
        }
        int n = m.divergent().size();
        return AnalysisResults.Summary.done(n, MavenDetectiveBundle.message(m.isPartial() ? "summary.conflicts.partial" : "summary.conflicts",
                n, m.getModules().size()));
    }

    /** Matrix aus dem IDE-Modell berechnen (Hintergrund-Thread; liest nur Dateien). */
    static @Nullable ConflictMatrix compute(@NotNull Project project) {
        return compute(project, Cancellation.NONE);
    }

    /** Wie oben; {@code cancel} bricht beim nächsten Modul bzw. der nächsten POM ab. */
    static @Nullable ConflictMatrix compute(@NotNull Project project, @NotNull Cancellation cancel) {
        AnalysisTiming timing = new AnalysisTiming("Konflikt-Matrix");
        Path root = IdeMaven.reactorRoot(project);
        PomLocator locator = DependenciesPanel.locator(project, root, IdeCaches.POMS, cancel);
        List<PomFile> poms = new ArrayList<>();
        for (IdeMaven.ModuleRef ref : IdeMaven.modules(project)) {
            PomFile p = locator.load(ref.pom());
            if (p != null) {
                poms.add(p);
            }
        }
        if (poms.isEmpty() && root != null) {
            // Kein Maven-Import: wenigstens die POMs auf der Platte auswerten
            for (ProjectPoms.Pom p : new ProjectPoms(root).all()) {
                PomFile f = locator.load(p.file);
                if (f != null) {
                    poms.add(f);
                }
            }
        }
        if (poms.isEmpty()) {
            return null;
        }
        timing.step("POMs");
        Map<String, DepNode> trees = IdeMaven.dependencyTrees(project);
        timing.step("Bäume");
        ConflictMatrix result = ConflictMatrix.build(locator, root, poms, trees, cancel);
        timing.step("Matrix");
        timing.done(poms.size());
        return result;
    }

    @Override
    public void dispose() {
        disposed = true;   // laufende Rechnung verwirft ihr Ergebnis
        listeners.clear();
    }
}
