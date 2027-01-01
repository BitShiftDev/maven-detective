package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Wie gut ein Suchtext zu einem Namen passt, ohne Groß- und Kleinschreibung. Abkürzungen gehen wie überall in der IDE:
 * Jedes Zeichen folgt direkt auf das vorige oder beginnt ein Wort, {@code ptr} trifft {@code process-test-resources}.
 *
 * @param ranges getroffene Stellen, von links nach rechts
 */
record NameMatch(@NotNull Quality quality, @NotNull List<Range> ranges) {

    /** Der bessere Treffer zuerst. */
    enum Quality {
        /** Der ganze Name. */
        EXACT,
        /** Der Name beginnt so. */
        START,
        /** Anfänge von Wörtern. */
        ABBREVIATION,
        /** Mitten in einem Wort. */
        INSIDE
    }

    /** {@code end} gehört nicht mehr dazu. */
    record Range(int start, int end) {
    }

    /** {@code null}: passt nicht. */
    static @Nullable NameMatch of(@NotNull String text, @NotNull String name) {
        String wanted = text.trim();
        int length = wanted.length();
        if (length == 0) {
            return null;
        }
        if (name.regionMatches(true, 0, wanted, 0, length)) {
            return new NameMatch(name.length() == length ? Quality.EXACT : Quality.START, List.of(new Range(0, length)));
        }
        int[] places = new Abbreviation(wanted, name).places();
        if (places != null) {
            return new NameMatch(Quality.ABBREVIATION, ranges(places));
        }
        for (int i = 1; i + length <= name.length(); i++) {
            if (name.regionMatches(true, i, wanted, 0, length)) {
                return new NameMatch(Quality.INSIDE, List.of(new Range(i, i + length)));
            }
        }
        return null;
    }

    private static List<Range> ranges(int[] places) {
        List<Range> out = new ArrayList<>();
        int start = places[0];
        for (int i = 1; i <= places.length; i++) {
            if (i == places.length || places[i] != places[i - 1] + 1) {
                out.add(new Range(start, places[i - 1] + 1));
                start = i == places.length ? start : places[i];
            }
        }
        return out;
    }

    /** Sucht für jedes Zeichen der Abkürzung eine Stelle im Namen. */
    private static final class Abbreviation {

        private final String wanted;
        /** Vor diesem Zeichen stand ein Leerzeichen: Es beginnt ein neues Wort. */
        private final boolean[] newWord;
        private final String name;
        private final int[] places;
        /** Von hier aus geht es nicht weiter; sonst probierte die Suche dieselben Wege immer wieder. */
        private final boolean[][] dead;

        Abbreviation(String text, String name) {
            StringBuilder letters = new StringBuilder();
            boolean[] starts = new boolean[text.length()];
            for (int i = 0; i < text.length(); i++) {
                if (Character.isWhitespace(text.charAt(i))) {
                    starts[letters.length()] = true;
                } else {
                    letters.append(text.charAt(i));
                }
            }
            this.wanted = letters.toString();
            this.newWord = starts;
            this.name = name;
            this.places = new int[wanted.length()];
            this.dead = new boolean[wanted.length()][name.length() + 1];
        }

        /** {@code null}: passt nicht. */
        int @Nullable [] places() {
            return place(0, 0) ? Arrays.copyOf(places, places.length) : null;
        }

        /** Setzt das Zeichen {@code index} an {@code next}, direkt hinter dem vorigen, oder an einen späteren Wortanfang. */
        private boolean place(int index, int next) {
            if (index == wanted.length()) {
                return true;
            }
            if (dead[index][next]) {
                return false;
            }
            if (index > 0 && !newWord[index] && next < name.length() && same(index, next) && put(index, next)) {
                return true;
            }
            for (int i = next; i < name.length(); i++) {
                if (same(index, i) && canStart(i) && put(index, i)) {
                    return true;
                }
            }
            dead[index][next] = true;
            return false;
        }

        private boolean put(int index, int at) {
            places[index] = at;
            return place(index + 1, at + 1);
        }

        private boolean same(int index, int at) {
            return wanted.regionMatches(true, index, name, at, 1);
        }

        /** Wortanfang oder ein Trennzeichen, das der Suchtext selbst nennt. */
        private boolean canStart(int at) {
            char c = name.charAt(at);
            if (!Character.isLetterOrDigit(c) || at == 0) {
                return true;
            }
            char before = name.charAt(at - 1);
            return !Character.isLetterOrDigit(before)
                    || Character.isDigit(c) != Character.isDigit(before)
                    || Character.isUpperCase(c) && (!Character.isUpperCase(before)
                            || at + 1 < name.length() && Character.isLowerCase(name.charAt(at + 1)));
        }
    }
}
