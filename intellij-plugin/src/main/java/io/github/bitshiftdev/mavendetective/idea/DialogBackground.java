package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.ControlFlowException;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.util.concurrency.AppExecutorUtil;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Rechnet für einen modalen Dialog im Hintergrund. Eine neue Aufgabe verwirft die vorige, und es läuft immer nur eine:
 * Aufeinanderfolgende Aufgaben dürfen sich deshalb Daten teilen, die nicht thread-sicher sind. Ergebnisse kommen auf
 * dem EDT an, auch solange der Dialog offen ist; sie dürfen nur Swing ändern, nichts schreiben.
 */
final class DialogBackground implements Disposable {

    private final Executor executor = AppExecutorUtil.createBoundedApplicationPoolExecutor("Maven Detective Dialog", 1);
    private volatile int generation;
    private volatile boolean disposed;
    private boolean running;

    /** Startet {@code work} (EDT); genau einer der beiden Empfänger meldet sich, außer die Aufgabe wird verworfen. */
    <T> void run(@NotNull Function<Cancellation, T> work, @NotNull Consumer<T> done, @NotNull Consumer<Throwable> failed) {
        int mine = ++generation;
        running = true;
        Cancellation check = () -> {
            if (disposed || mine != generation) {
                throw new ProcessCanceledException();
            }
        };
        executor.execute(() -> {
            try {
                check.check();
                T result = work.apply(check);
                report(mine, () -> done.accept(result));
            } catch (Throwable e) {
                if (e instanceof ControlFlowException && mine != generation) {
                    return;   // verworfen; die neue Aufgabe meldet sich
                }
                report(mine, () -> failed.accept(e));
                if (e instanceof Error error) {
                    throw error;
                }
            }
        });
    }

    private void report(int mine, Runnable receiver) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (mine == generation) {
                running = false;
                receiver.run();
            }
        }, ModalityState.any(), o -> disposed);
    }

    /** Verwirft die laufende Aufgabe (EDT). */
    void cancel() {
        generation++;
        running = false;
    }

    /** Steht noch ein Ergebnis aus? (EDT) */
    boolean isRunning() {
        return running;
    }

    @Override
    public void dispose() {
        disposed = true;
    }
}
