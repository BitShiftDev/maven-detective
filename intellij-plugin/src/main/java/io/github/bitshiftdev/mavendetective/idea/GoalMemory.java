package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** Favoriten und zuletzt benutzte Goals eines Projekts. Von jedem Thread aus nutzbar. */
final class GoalMemory {

    static final int MAX_RECENT = 20;

    /**
     * Stand zu einem Zeitpunkt.
     *
     * @param favourites in der Reihenfolge, in der sie dazukamen
     * @param recent     das neueste zuerst
     */
    record Lists(@NotNull List<SavedGoal> favourites, @NotNull List<SavedGoal> recent) {

        static final Lists EMPTY = new Lists(List.of(), List.of());

        /** Jeder Eintrag steht in jeder Liste nur einmal. */
        Lists {
            favourites = once(favourites);
            List<SavedGoal> newest = once(recent);
            recent = List.copyOf(newest.subList(0, Math.min(newest.size(), MAX_RECENT)));
        }

        private static List<SavedGoal> once(List<SavedGoal> goals) {
            List<SavedGoal> out = new ArrayList<>();
            for (SavedGoal g : goals) {
                if (indexOf(out, g) < 0) {
                    out.add(g);
                }
            }
            return List.copyOf(out);
        }
    }

    private Lists lists = Lists.EMPTY;

    synchronized @NotNull Lists lists() {
        return lists;
    }

    synchronized void replace(@NotNull Lists saved) {
        lists = saved;
    }

    /** Macht einen Eintrag zum Favoriten oder nimmt ihn wieder heraus. */
    synchronized void toggleFavourite(@NotNull SavedGoal goal) {
        List<SavedGoal> favourites = new ArrayList<>(lists.favourites());
        int known = indexOf(favourites, goal);
        if (known < 0) {
            favourites.add(goal);
        } else {
            favourites.remove(known);
        }
        lists = new Lists(favourites, lists.recent());
    }

    /** Der Eintrag ist eben gestartet worden. */
    synchronized void used(@NotNull SavedGoal goal) {
        List<SavedGoal> recent = new ArrayList<>(lists.recent());
        recent.add(0, goal);
        lists = new Lists(lists.favourites(), recent);
    }

    /** Der Eintrag heißt jetzt anders und bleibt an seinem Platz. */
    synchronized void renamed(@NotNull SavedGoal before, @NotNull SavedGoal after) {
        lists = new Lists(renamed(lists.favourites(), before, after), renamed(lists.recent(), before, after));
    }

    private static List<SavedGoal> renamed(List<SavedGoal> goals, SavedGoal before, SavedGoal after) {
        List<SavedGoal> out = new ArrayList<>();
        for (SavedGoal g : goals) {
            out.add(g.sameAs(before) ? after : g);
        }
        return out;
    }

    /** Den Eintrag gibt es nicht mehr. */
    synchronized void forget(@NotNull SavedGoal goal) {
        lists = new Lists(without(lists.favourites(), goal), without(lists.recent(), goal));
    }

    private static List<SavedGoal> without(List<SavedGoal> goals, SavedGoal goal) {
        List<SavedGoal> out = new ArrayList<>(goals);
        out.removeIf(g -> g.sameAs(goal));
        return out;
    }

    private static int indexOf(List<SavedGoal> goals, SavedGoal goal) {
        for (int i = 0; i < goals.size(); i++) {
            if (goals.get(i).sameAs(goal)) {
                return i;
            }
        }
        return -1;
    }
}
