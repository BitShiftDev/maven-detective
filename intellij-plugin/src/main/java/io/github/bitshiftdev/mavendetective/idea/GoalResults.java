package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** Wie die Goals eines Projekts zuletzt ausgingen. Von jedem Thread aus nutzbar. */
final class GoalResults {

    static final int MAX = 200;

    /** @param millis Dauer */
    record Result(@NotNull GoalRun run, boolean green, long millis) {
    }

    /** Das neueste zuerst, jeder Lauf nur einmal. */
    private List<Result> results = List.of();

    synchronized @NotNull List<Result> all() {
        return results;
    }

    synchronized void replace(@NotNull List<Result> saved) {
        results = List.of();
        for (int i = saved.size() - 1; i >= 0; i--) {
            finished(saved.get(i));
        }
    }

    /** Ein Lauf ist zu Ende; das vorige Ergebnis desselben Laufs gilt nicht mehr. */
    synchronized void finished(@NotNull Result result) {
        List<Result> out = new ArrayList<>();
        out.add(result);
        for (Result r : results) {
            if (out.size() < MAX && !r.run().sameAs(result.run())) {
                out.add(r);
            }
        }
        results = List.copyOf(out);
    }

    /** {@code null}: Dafür gibt es keines. */
    synchronized @Nullable Result of(@NotNull GoalRun run) {
        for (Result r : results) {
            if (r.run().sameAs(run)) {
                return r;
            }
        }
        return null;
    }

    /** Der Eintrag heißt jetzt anders. */
    synchronized void renamed(@NotNull SavedGoal before, @NotNull SavedGoal after) {
        List<Result> out = new ArrayList<>();
        for (Result r : results) {
            out.add(new Result(r.run().renamed(before, after), r.green(), r.millis()));
        }
        replace(out);
    }

    /** Den Eintrag gibt es nicht mehr. */
    synchronized void forget(@NotNull SavedGoal goal) {
        List<Result> out = new ArrayList<>(results);
        out.removeIf(r -> r.run().goal().sameAs(goal));
        results = List.copyOf(out);
    }
}
