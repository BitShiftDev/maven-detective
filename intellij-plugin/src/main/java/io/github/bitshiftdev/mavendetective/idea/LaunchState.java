package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Map;

/**
 * Was für einen Lauf gilt, gleich woher es kommt: aus dem Befehl, aus der IDE, aus {@code .mvn/maven.config} oder gewählt.
 *
 * @param profiles Profile im Befehl, {@code false}: ausgeschaltet. Ein Name kann mit {@code ?} beginnen: Es darf fehlen
 * @param fixed    Optionen aus {@code .mvn/maven.config}, gegen die die Wahl des Nutzers nicht ankommt
 */
record LaunchState(boolean skipTests, boolean offline, @NotNull Snapshots snapshots, @NotNull Map<String, Boolean> profiles,
                   @NotNull List<String> fixed) {

    enum Snapshots {
        /** Wie es im Repository steht, meistens einmal am Tag. */
        NORMAL,
        UPDATE,
        NEVER
    }

    /** Zustand des Profils mit diesem Namen, ohne Zeichen davor. */
    @NotNull ProfileState profile(@NotNull String id) {
        for (Map.Entry<String, Boolean> e : profiles.entrySet()) {
            if (EffectiveCommand.profileId(e.getKey()).equals(id)) {
                return e.getValue() ? ProfileState.ON : ProfileState.OFF;
            }
        }
        return ProfileState.MAVEN;
    }
}
