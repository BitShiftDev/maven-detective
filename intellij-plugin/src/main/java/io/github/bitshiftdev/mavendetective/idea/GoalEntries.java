package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Alle Einträge des Popups „Goal ausführen“ in ihrer Reihenfolge und die Suche darin. */
final class GoalEntries {

    /**
     * Was es gibt.
     *
     * @param commonPhases   stehen ohne Suchtext da
     * @param phases         alle Phasen in der Reihenfolge des Lebenszyklus
     * @param configurations in der Reihenfolge der IDE
     * @param plugins        Plugins der gewählten Module; was in mehreren steht, darf sich wiederholen
     */
    record Available(@NotNull List<String> commonPhases, @NotNull List<String> phases,
                     @NotNull List<GoalEntry.Configuration> configurations, @NotNull List<GoalPlugin> plugins) {
    }

    /** Ein Eintrag mit den Stellen, die der Suchtext trifft. */
    record Hit(@NotNull GoalEntry entry, @NotNull List<NameMatch.Range> ranges) {
    }

    private final List<GoalEntry> withoutText = new ArrayList<>();
    private final List<GoalEntry> searched;

    GoalEntries(@NotNull Available available) {
        withoutText.addAll(available.configurations());
        for (String phase : available.commonPhases()) {
            withoutText.add(new GoalEntry.Phase(phase));
        }
        Set<GoalEntry> all = new LinkedHashSet<>(withoutText);
        for (String phase : available.phases()) {
            all.add(new GoalEntry.Phase(phase));
        }
        all.addAll(new Plugins(available.plugins()).goals());
        searched = new ArrayList<>(all);
    }

    /**
     * Ohne Suchtext Run-Konfigurationen und die üblichen Phasen. Mit Suchtext entscheidet, wie gut der Name passt; passen
     * zwei gleich gut, gilt dieselbe Reihenfolge, danach kommen die übrigen Phasen und zuletzt die Goals der Plugins.
     */
    @NotNull List<Hit> find(@NotNull String text) {
        List<Hit> out = new ArrayList<>();
        if (text.isBlank()) {
            for (GoalEntry entry : withoutText) {
                out.add(new Hit(entry, List.of()));
            }
            return out;
        }
        Map<NameMatch.Quality, List<Hit>> hits = new EnumMap<>(NameMatch.Quality.class);
        for (GoalEntry entry : searched) {
            NameMatch match = NameMatch.of(text, entry.name());
            if (match != null) {
                hits.computeIfAbsent(match.quality(), q -> new ArrayList<>()).add(new Hit(entry, match.ranges()));
            }
        }
        hits.values().forEach(out::addAll);
        return out;
    }

    /** Die Plugins der gewählten Module, jedes einmal je Version. */
    private static final class Plugins {

        private final Map<String, GoalPlugin> byCoordinates = new LinkedHashMap<>();
        /** Wie viele Versionen eines Plugins ({@code groupId:artifactId}) die Module verwenden. */
        private final Map<String, Integer> versions = new HashMap<>();
        /** Plugins je Präfix; zwei mit demselben gibt es, wenn eines das andere ersetzen soll. */
        private final Map<String, Set<String>> byPrefix = new HashMap<>();

        Plugins(List<GoalPlugin> plugins) {
            for (GoalPlugin p : plugins) {
                if (byCoordinates.putIfAbsent(p.coordinates(), p) == null) {
                    versions.merge(p.id(), 1, Integer::sum);
                    if (p.description() != null) {
                        byPrefix.computeIfAbsent(p.description().prefix(), k -> new LinkedHashSet<>()).add(p.id());
                    }
                }
            }
        }

        List<GoalEntry> goals() {
            List<GoalEntry> out = new ArrayList<>();
            for (GoalPlugin p : byCoordinates.values()) {
                if (p.description() != null) {
                    for (String goal : p.description().goals()) {
                        out.add(goal(p, p.description().prefix(), goal));
                    }
                }
            }
            return out;
        }

        private GoalEntry.PluginGoal goal(GoalPlugin plugin, String prefix, String goal) {
            String origin = byPrefix.getOrDefault(prefix, Set.of()).size() > 1 ? plugin.id() : prefix;
            return new GoalEntry.PluginGoal(plugin.coordinates(), prefix, goal,
                    versions.get(plugin.id()) > 1 && plugin.version() != null ? origin + " " + plugin.version() : origin);
        }
    }
}
