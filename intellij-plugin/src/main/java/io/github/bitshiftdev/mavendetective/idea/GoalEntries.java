package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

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
        Plugins plugins = new Plugins(available.plugins());
        all.addAll(plugins.goals());
        all.addAll(plugins.missing());
        searched = new ArrayList<>(all);
    }

    /**
     * Ohne Suchtext Run-Konfigurationen und die üblichen Phasen. Mit Suchtext entscheidet, wie gut der Name passt; passen
     * zwei gleich gut, gilt dieselbe Reihenfolge, danach kommen die übrigen Phasen und zuletzt die Goals der Plugins
     * und die Plugins, die noch zu laden sind.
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
            NameMatch match = match(text, entry);
            if (match != null) {
                hits.computeIfAbsent(match.quality(), q -> new ArrayList<>()).add(new Hit(entry, match.ranges()));
            }
        }
        hits.values().forEach(out::addAll);
        return out;
    }

    /** {@code null}: passt nicht. */
    private static @Nullable NameMatch match(String text, GoalEntry entry) {
        return switch (entry) {
            case GoalEntry.Phase phase -> NameMatch.of(text, phase.name());
            case GoalEntry.Configuration configuration -> NameMatch.of(text, configuration.name());
            case GoalEntry.MissingPlugin missing -> matchPlugin(text, missing.plugin());
            case GoalEntry.PluginGoal goal -> {
                NameMatch match = NameMatch.of(text, goal.name());
                // Wer das Plugin mit seinem vollen Namen gesucht und geladen hat, soll seine Goals sehen
                boolean plugin = match == null && text.indexOf(':') < 0 && matchPlugin(text, goal.plugin()) != null;
                yield plugin ? new NameMatch(NameMatch.Quality.INSIDE, List.of()) : match;
            }
        };
    }

    /**
     * Ein Plugin ohne seine Goals: {@code versions}, {@code versions:set} und {@code versions-maven} treffen
     * {@code versions-maven-plugin}. Wörter wie „plugin“ allein nicht, sie stehen in fast jedem Namen.
     */
    private static @Nullable NameMatch matchPlugin(String text, PluginId plugin) {
        String wanted = text.trim();
        String prefix = plugin.usualPrefix();
        int colon = wanted.indexOf(':');
        NameMatch match = NameMatch.of(colon < 0 ? wanted : wanted.substring(0, colon), prefix);
        if (match != null) {
            List<NameMatch.Range> ranges = new ArrayList<>();
            int start = plugin.artifactId().indexOf(prefix);
            for (NameMatch.Range r : start < 0 ? List.<NameMatch.Range>of() : match.ranges()) {
                ranges.add(new NameMatch.Range(start + r.start(), start + r.end()));
            }
            return new NameMatch(match.quality(), ranges);
        }
        return !wanted.isEmpty() && plugin.artifactId().regionMatches(true, 0, wanted, 0, wanted.length())
                ? new NameMatch(NameMatch.Quality.INSIDE, List.of(new NameMatch.Range(0, wanted.length()))) : null;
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
                if (byCoordinates.putIfAbsent(p.id().coordinates(), p) == null) {
                    versions.merge(p.id().ga(), 1, Integer::sum);
                    if (p.description() != null) {
                        byPrefix.computeIfAbsent(p.description().prefix(), k -> new LinkedHashSet<>()).add(p.id().ga());
                    }
                }
            }
        }

        List<GoalEntry> goals() {
            List<GoalEntry> out = new ArrayList<>();
            for (GoalPlugin p : byCoordinates.values()) {
                if (p.description() != null) {
                    for (String goal : p.description().goals()) {
                        out.add(goal(p.id(), p.description().prefix(), goal));
                    }
                }
            }
            return out;
        }

        List<GoalEntry> missing() {
            List<GoalEntry> out = new ArrayList<>();
            for (GoalPlugin p : byCoordinates.values()) {
                if (p.description() == null) {
                    out.add(new GoalEntry.MissingPlugin(p.id()));
                }
            }
            return out;
        }

        private GoalEntry.PluginGoal goal(PluginId plugin, String prefix, String goal) {
            String origin = byPrefix.getOrDefault(prefix, Set.of()).size() > 1 ? plugin.ga() : prefix;
            return new GoalEntry.PluginGoal(plugin, prefix, goal,
                    versions.get(plugin.ga()) > 1 && plugin.version() != null ? origin + " " + plugin.version() : origin);
        }
    }
}
