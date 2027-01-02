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

    /** So viele zuletzt benutzte Goals stehen ohne Suchtext da. */
    static final int VISIBLE_RECENT = 5;

    /**
     * Was es gibt.
     *
     * @param commonPhases   stehen ohne Suchtext da
     * @param phases         alle Phasen in der Reihenfolge des Lebenszyklus
     * @param configurations in der Reihenfolge der IDE; {@code null}: noch nicht gelesen
     * @param plugins        Plugins der gewählten Module, was in mehreren steht, darf sich wiederholen; {@code null}: noch
     *                       nicht gelesen
     */
    record Available(@NotNull List<String> commonPhases, @NotNull List<String> phases,
                     @Nullable List<GoalEntry.Configuration> configurations, @Nullable List<GoalPlugin> plugins) {
    }

    /** Warum ein Eintrag weiter oben steht. */
    enum Mark {
        FAVOURITE, RECENT, NONE
    }

    /** Ein Eintrag mit den Stellen, die der Suchtext trifft. */
    record Hit(@NotNull GoalEntry entry, @NotNull Mark mark, @NotNull List<NameMatch.Range> ranges) {
    }

    private final @Nullable List<GoalEntry.Configuration> configurations;
    private final Plugins plugins;
    private final Map<GoalEntry, Mark> withoutText = new LinkedHashMap<>();
    private final Map<GoalEntry, Mark> searched = new LinkedHashMap<>();

    GoalEntries(@NotNull Available available, @NotNull GoalMemory.Lists memory) {
        configurations = available.configurations();
        plugins = new Plugins(available.plugins());
        for (SavedGoal goal : memory.favourites()) {
            add(searched, current(goal), Mark.FAVOURITE);
        }
        withoutText.putAll(searched);
        int favourites = withoutText.size();
        for (SavedGoal goal : memory.recent()) {
            add(searched, current(goal), Mark.RECENT);
            if (withoutText.size() < favourites + VISIBLE_RECENT) {
                add(withoutText, current(goal), Mark.RECENT);
            }
        }
        List<GoalEntry> usual = new ArrayList<>(configurations == null ? List.of() : configurations);
        for (String phase : available.commonPhases()) {
            usual.add(new GoalEntry.Phase(phase));
        }
        add(withoutText, usual, Mark.NONE);
        add(searched, usual, Mark.NONE);
        for (String phase : available.phases()) {
            add(searched, List.of(new GoalEntry.Phase(phase)), Mark.NONE);
        }
        add(searched, plugins.goals(), Mark.NONE);
        add(searched, plugins.missing(), Mark.NONE);
    }

    /** Was schon weiter oben steht, kommt nicht noch einmal. */
    private static void add(Map<GoalEntry, Mark> to, List<? extends GoalEntry> entries, Mark mark) {
        for (GoalEntry entry : entries) {
            to.putIfAbsent(entry, mark);
        }
    }

    /**
     * Was aus einem gemerkten Eintrag geworden ist: leer für eine Run-Konfiguration, die es nicht mehr gibt, mehrere für
     * ein Plugin, das die gewählten Module in verschiedenen Versionen verwenden.
     */
    @NotNull List<GoalEntry> current(@NotNull SavedGoal goal) {
        return switch (goal.kind()) {
            case PHASE -> List.of(new GoalEntry.Phase(goal.value()));
            case PLUGIN_GOAL -> plugins.current(goal);
            case CONFIGURATION -> {
                if (configurations == null) {
                    yield List.of(new GoalEntry.Configuration(goal.value(), goal.name()));
                }
                for (GoalEntry.Configuration c : configurations) {
                    if (c.id().equals(goal.value())) {
                        yield List.of(c);
                    }
                }
                yield List.of();
            }
        };
    }

    /**
     * Ohne Suchtext Favoriten, zuletzt benutzte, Run-Konfigurationen und die üblichen Phasen. Mit Suchtext entscheidet, wie
     * gut der Name passt; passen zwei gleich gut, gilt dieselbe Reihenfolge, danach kommen die übrigen Phasen und zuletzt
     * die Goals der Plugins und die Plugins, die noch zu laden sind.
     */
    @NotNull List<Hit> find(@NotNull String text) {
        List<Hit> out = new ArrayList<>();
        if (text.isBlank()) {
            withoutText.forEach((entry, mark) -> out.add(new Hit(entry, mark, List.of())));
            return out;
        }
        Map<NameMatch.Quality, List<Hit>> hits = new EnumMap<>(NameMatch.Quality.class);
        searched.forEach((entry, mark) -> {
            NameMatch match = match(text, entry);
            if (match != null) {
                hits.computeIfAbsent(match.quality(), q -> new ArrayList<>()).add(new Hit(entry, mark, match.ranges()));
            }
        });
        hits.values().forEach(out::addAll);
        return out;
    }

    /** {@code null}: passt nicht. */
    private static @Nullable NameMatch match(String text, GoalEntry entry) {
        return switch (entry) {
            case GoalEntry.Phase phase -> NameMatch.of(text, phase.name());
            case GoalEntry.Configuration configuration -> NameMatch.of(text, configuration.name());
            case GoalEntry.Unavailable unavailable -> NameMatch.of(text, unavailable.name());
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

        /** Noch nicht gelesen: Was es wirklich gibt, ist dann offen. */
        private final boolean unknown;
        private final Map<String, GoalPlugin> byCoordinates = new LinkedHashMap<>();
        /** Wie viele Versionen eines Plugins ({@code groupId:artifactId}) die Module verwenden. */
        private final Map<String, Integer> versions = new HashMap<>();
        /** Plugins je Präfix; zwei mit demselben gibt es, wenn eines das andere ersetzen soll. */
        private final Map<String, Set<String>> byPrefix = new HashMap<>();

        Plugins(@Nullable List<GoalPlugin> plugins) {
            unknown = plugins == null;
            for (GoalPlugin p : plugins == null ? List.<GoalPlugin>of() : plugins) {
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

        /** Gemerkt ist {@code groupId:artifactId:goal}; die Version kommt aus den gewählten Modulen. */
        List<GoalEntry> current(SavedGoal saved) {
            String[] parts = saved.value().split(":", 3);
            if (parts.length < 3) {
                return List.of();
            }
            PluginId id = new PluginId(parts[0], parts[1], null);
            String goal = parts[2];
            String prefix = saved.name().endsWith(":" + goal) ? saved.name().substring(0, saved.name().length() - goal.length() - 1)
                    : id.usualPrefix();
            if (unknown) {
                return List.of(new GoalEntry.PluginGoal(id, prefix, goal, prefix));
            }
            if (!versions.containsKey(id.ga())) {
                return List.of(new GoalEntry.Unavailable(saved, MavenDetectiveBundle.message("goal.reason.no.plugin", id.artifactId())));
            }
            List<GoalEntry> out = new ArrayList<>();
            for (GoalPlugin p : byCoordinates.values()) {
                if (!p.id().ga().equals(id.ga())) {
                    continue;
                }
                if (p.description() == null) {
                    // Maven lädt es beim Start selbst
                    out.add(goal(p.id(), prefix, goal));
                } else if (p.description().goals().contains(goal)) {
                    out.add(goal(p.id(), p.description().prefix(), goal));
                }
            }
            return out.isEmpty() ? List.of(new GoalEntry.Unavailable(saved,
                    MavenDetectiveBundle.message("goal.reason.no.goal", id.artifactId(), goal))) : out;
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
