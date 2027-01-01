package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.Map;

/**
 * Wie ein Modul in {@code -pl} heißt: {@code :artifactId}, und {@code groupId:artifactId}, wenn die {@code artifactId}
 * im Root-Build mehrmals vorkommt – sonst nähme Maven ohne Meldung irgendeines davon.
 */
final class ModuleSelectors {

    private final Map<String, Integer> uses = new HashMap<>();

    ModuleSelectors(@NotNull ReactorModule root) {
        for (ReactorModule m : root.withDescendants()) {
            uses.merge(m.artifactId(), 1, Integer::sum);
        }
    }

    @NotNull String selector(@NotNull ReactorModule module) {
        String label = label(module);
        return label.contains(":") ? label : ":" + label;
    }

    /** Für die Anzeige: wie {@link #selector}, ohne den Doppelpunkt davor. */
    @NotNull String label(@NotNull ReactorModule module) {
        return uses.getOrDefault(module.artifactId(), 0) > 1 ? module.groupId() + ":" + module.artifactId() : module.artifactId();
    }
}
