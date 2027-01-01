package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Alle Einträge des Popups „Goal ausführen“ und die Suche darin.
 *
 * @param commonPhases   stehen ohne Suchtext da
 * @param phases         alle Phasen in der Reihenfolge des Lebenszyklus
 * @param configurations in der Reihenfolge der IDE
 */
record GoalEntries(@NotNull List<String> commonPhases, @NotNull List<String> phases,
                   @NotNull List<GoalEntry.Configuration> configurations) {

    /** Ein Eintrag mit den Stellen, die der Suchtext trifft. */
    record Hit(@NotNull GoalEntry entry, @NotNull List<NameMatch.Range> ranges) {
    }

    /**
     * Ohne Suchtext die üblichen Phasen. Mit Suchtext entscheidet, wie gut der Name passt; passen zwei gleich gut, stehen
     * Run-Konfigurationen vor den üblichen Phasen und diese vor den übrigen.
     */
    @NotNull List<Hit> find(@NotNull String text) {
        List<Hit> out = new ArrayList<>();
        if (text.isBlank()) {
            for (String phase : commonPhases) {
                out.add(new Hit(new GoalEntry.Phase(phase), List.of()));
            }
            return out;
        }
        Map<NameMatch.Quality, List<Hit>> hits = new EnumMap<>(NameMatch.Quality.class);
        for (GoalEntry entry : inOrder()) {
            NameMatch match = NameMatch.of(text, entry.name());
            if (match != null) {
                hits.computeIfAbsent(match.quality(), q -> new ArrayList<>()).add(new Hit(entry, match.ranges()));
            }
        }
        hits.values().forEach(out::addAll);
        return out;
    }

    private List<GoalEntry> inOrder() {
        List<GoalEntry> out = new ArrayList<>(configurations);
        Set<String> names = new LinkedHashSet<>(commonPhases);
        names.addAll(phases);
        for (String name : names) {
            out.add(new GoalEntry.Phase(name));
        }
        return out;
    }
}
