package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Die Plugins der gewählten Module, jedes einmal je Version. */
final class GoalPlugins {

    /** Noch nicht gelesen: Was es wirklich gibt, ist dann offen. */
    private final boolean unknown;
    private final Map<String, GoalPlugin> byCoordinates = new LinkedHashMap<>();
    /** Wie viele Versionen eines Plugins ({@code groupId:artifactId}) die Module verwenden. */
    private final Map<String, Integer> versions = new HashMap<>();
    /** Plugins je Präfix; zwei mit demselben gibt es, wenn eines das andere ersetzen soll. */
    private final Map<String, Set<String>> byPrefix = new HashMap<>();

    GoalPlugins(@Nullable List<GoalPlugin> plugins) {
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

    /** {@code präfix:goal} aller Goals, jedes einmal, auch wenn es mehrere Versionen des Plugins gibt. */
    @NotNull List<String> goalNames() {
        Set<String> out = new LinkedHashSet<>();
        for (GoalEntry goal : goals()) {
            out.add(goal.name());
        }
        return List.copyOf(out);
    }

    @NotNull List<GoalEntry> goals() {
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
    @NotNull List<GoalEntry> current(@NotNull SavedGoal saved) {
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

    @NotNull List<GoalEntry> missing() {
        List<GoalEntry> out = new ArrayList<>();
        for (GoalPlugin p : byCoordinates.values()) {
            if (p.description() == null) {
                out.add(new GoalEntry.MissingPlugin(p.id()));
            }
        }
        return out;
    }

    /** Goals, die in der Liste so heißen; mehrere, wenn die Module verschiedene Versionen des Plugins verwenden. */
    @NotNull List<GoalEntry> named(@NotNull String name) {
        List<GoalEntry> out = new ArrayList<>();
        for (GoalEntry goal : name.indexOf(':') < 0 || name.indexOf(' ') >= 0 ? List.<GoalEntry>of() : goals()) {
            if (goal.name().equals(name)) {
                out.add(goal);
            }
        }
        return out;
    }

    /**
     * Ersetzt in einem Befehl jedes {@code präfix:goal} durch volle Koordinaten, wenn ein gewähltes Modul das Plugin
     * verwendet; ein {@code @execution} bleibt dran. Ein unbekanntes Präfix löst Maven selbst auf.
     */
    @NotNull List<String> translate(@NotNull List<String> command) {
        List<String> out = new ArrayList<>(command);
        for (int at : new MavenArguments(command).goals()) {
            out.set(at, translate(command.get(at)));
        }
        return out;
    }

    private String translate(String argument) {
        int colon = argument.indexOf(':');
        if (colon <= 0 || argument.indexOf(':', colon + 1) >= 0) {
            return argument;
        }
        int execution = argument.indexOf('@', colon);
        String goal = argument.substring(colon + 1, execution < 0 ? argument.length() : execution);
        GoalPlugin plugin = withPrefix(argument.substring(0, colon), goal);
        return plugin == null ? argument : plugin.id().coordinates() + argument.substring(colon);
    }

    /**
     * Das Plugin mit diesem Präfix, in der Version des ersten gewählten Moduls. Haben zwei Plugins dasselbe Präfix, gilt das,
     * das auch das Goal kennt. {@code null}: kein Modul verwendet so ein Plugin.
     */
    private @Nullable GoalPlugin withPrefix(String prefix, String goal) {
        GoalPlugin found = null;
        Set<String> seen = new HashSet<>();
        for (GoalPlugin p : byCoordinates.values()) {
            // Von einem Plugin, das nicht geladen ist, ist nur das übliche Präfix bekannt
            String own = p.description() == null ? p.id().usualPrefix() : p.description().prefix();
            if (own.equals(prefix) && seen.add(p.id().ga())) {
                if (p.description() != null && p.description().goals().contains(goal)) {
                    return p;
                }
                found = found == null ? p : found;
            }
        }
        return found;
    }

    private GoalEntry.PluginGoal goal(PluginId plugin, String prefix, String goal) {
        String origin = byPrefix.getOrDefault(prefix, Set.of()).size() > 1 ? plugin.ga() : prefix;
        return new GoalEntry.PluginGoal(plugin, prefix, goal,
                versions.get(plugin.ga()) > 1 && plugin.version() != null ? origin + " " + plugin.version() : origin);
    }
}
