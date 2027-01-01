package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Welches {@link GoalTarget} im Popup gerade gilt. Umgeschaltet werden kann schon, bevor die Ziele bekannt sind: Die
 * Schritte zählen, sobald sie da sind.
 */
final class GoalTargets {

    private static final int NONE = -1;

    private LaunchTarget start;
    private List<GoalTarget> options = List.of();
    private int position = NONE;
    private boolean loaded;
    /** Schritte, bevor die Ziele bekannt waren; negativ: zurück. */
    private int early;

    /** @param start damit beginnt die Auswahl, wenn es dieses Ziel gibt */
    GoalTargets(@NotNull LaunchTarget start) {
        this.start = start;
    }

    /** Übernimmt die Ziele; eine Auswahl bleibt, wenn es sie noch gibt. */
    void load(@NotNull List<GoalTarget> fresh) {
        GoalTarget before = current();
        options = List.copyOf(fresh);
        position = first();
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).sameAs(before)) {
                position = i;
            }
        }
        if (!loaded) {
            loaded = true;
            move(early);
        }
    }

    /** Beginnt wieder bei diesem Ziel, als wäre das Popup neu. */
    void restart(@NotNull LaunchTarget target) {
        start = target;
        position = first();
        early = 0;
    }

    /** {@link #NONE}, wenn mehrere Builds zur Wahl stehen: Welcher gemeint ist, weiß nur der Nutzer. */
    private int first() {
        if (options.size() <= 1) {
            return options.size() - 1;
        }
        int found = NONE;
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).target() == start) {
                if (found != NONE) {
                    return NONE;
                }
                found = i;
            }
        }
        return found;
    }

    void next() {
        move(1);
    }

    void previous() {
        move(-1);
    }

    private void move(int steps) {
        if (!loaded) {
            early += steps;
            return;
        }
        if (options.isEmpty() || steps == 0) {
            return;
        }
        // Ohne Auswahl führt der erste Schritt zum ersten Ziel, rückwärts zum letzten
        int from = position == NONE && steps < 0 ? 0 : position;
        position = Math.floorMod(from + steps, options.size());
    }

    void select(@NotNull GoalTarget target) {
        position = options.indexOf(target);
    }

    /** {@code null}: nicht geladen oder {@link #needsChoice()}. */
    @Nullable GoalTarget current() {
        return position == NONE ? null : options.get(position);
    }

    @NotNull List<GoalTarget> options() {
        return options;
    }

    /** Mehrere Builds, und der Nutzer hat noch keinen gewählt. */
    boolean needsChoice() {
        return position == NONE && !options.isEmpty();
    }
}
