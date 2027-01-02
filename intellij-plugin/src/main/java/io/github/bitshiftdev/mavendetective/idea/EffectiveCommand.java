package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.idea.LaunchState.Snapshots;
import io.github.bitshiftdev.mavendetective.idea.LaunchSwitches.State;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Verrechnet einen Befehl mit den Einstellungen der IDE und der Wahl des Nutzers. Der Befehl geht vor den Einstellungen, die
 * Wahl vor beidem. Der {@link LaunchPlanner} macht daraus den Lauf, das Popup zeigt, was gilt.
 *
 * <p>{@code .mvn/maven.config} liest Maven immer mit. Ein {@code -D} im Befehl geht davor; {@code -o}, {@code -U} und
 * {@code -nsu} daraus lassen sich nicht zurücknehmen.
 */
final class EffectiveCommand {

    private static final String SKIP_TESTS = "skipTests";
    /** Überspringt auch das Kompilieren der Tests; ein „Tests laufen“ gilt auch dagegen. */
    private static final String SKIP_TEST_COMPILE = "maven.test.skip";

    private final MavenOptions ide;
    private final MavenArguments file;
    private final LaunchSwitches switches;
    private final MavenArguments args;
    private final Map<String, Boolean> profiles;
    private final Map<String, String> properties;

    /**
     * @param command aus ihm verschwinden die Profile: Sie stehen in {@link #profiles()}
     * @param file    Argumente aus {@code .mvn/maven.config}
     */
    EffectiveCommand(@NotNull List<String> command, @NotNull LaunchContext context, @NotNull List<String> file,
                     @NotNull LaunchChoice choice) {
        this.ide = context.options();
        this.file = new MavenArguments(file);
        this.switches = choice.switches();
        this.args = new MavenArguments(command);
        this.profiles = profiles(context.importProfiles(), args.takeProfiles(), choice.profiles());
        this.properties = new LinkedHashMap<>(ide.properties());
        properties.keySet().removeIf(name -> args.property(name) != null);
    }

    /** Was für diesen Befehl gilt. */
    static @NotNull LaunchState state(@NotNull List<String> command, @NotNull LaunchContext context, @NotNull List<String> file,
                                      @NotNull LaunchChoice choice) {
        EffectiveCommand effective = new EffectiveCommand(command, context, file, choice);
        effective.addSwitches();
        return effective.state();
    }

    /** Die Argumente zum Ergänzen; die Schalter stehen erst nach {@link #addSwitches()} darin. */
    @NotNull MavenArguments args() {
        return args;
    }

    @NotNull Map<String, Boolean> profiles() {
        return profiles;
    }

    /** {@code -D} des Runners, die neben dem Befehl gelten. */
    @NotNull Map<String, String> properties() {
        return properties;
    }

    /**
     * Jedes Profil einmal, spätere Angaben gewinnen: Steht es zweimal mit verschiedenem Zustand da, entscheiden
     * Maven 3 und 4 verschieden.
     */
    private static Map<String, Boolean> profiles(Map<String, Boolean> imported, Map<String, Boolean> command,
                                                 Map<String, ProfileState> chosen) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        imported.forEach((id, on) -> put(out, id, on));
        command.forEach((id, on) -> put(out, id, on));
        chosen.forEach((id, state) -> put(out, id, state == ProfileState.MAVEN ? null : state == ProfileState.ON));
        return out;
    }

    /** @param on {@code null}: Es steht danach nicht mehr da */
    private static void put(Map<String, Boolean> profiles, String id, @Nullable Boolean on) {
        profiles.keySet().removeIf(known -> !known.equals(id) && profileId(known).equals(profileId(id)));
        if (on == null) {
            profiles.remove(id);
        } else {
            profiles.put(id, on);
        }
    }

    /** Ohne das {@code ?}, mit dem ein Profil fehlen darf ({@code -P?ci}). */
    static @NotNull String profileId(@NotNull String profile) {
        return profile.startsWith("?") ? profile.substring(1) : profile;
    }

    /** Schreibt die Schalter in den Befehl, mit denen er sagt, was gilt. */
    void addSwitches() {
        addSkipTests();
        addSwitch(switches.offline(), ide.offline(), MavenOption.OFFLINE);
        if (switches.updateSnapshots() == State.ON) {
            args.remove(MavenOption.NO_SNAPSHOT_UPDATES);
        }
        // Mit beiden aktualisiert Maven nicht: Ein „-nsu“ im Befehl geht so vor der IDE
        addSwitch(switches.updateSnapshots(), ide.updateSnapshots() && !args.names(MavenOption.NO_SNAPSHOT_UPDATES),
                MavenOption.UPDATE_SNAPSHOTS);
        if (!ide.failure().isEmpty()
                && !args.has("-ff", "--fail-fast", "-fae", "--fail-at-end", "-fn", "--fail-never")) {
            args.add(ide.failure());
        }
        if (!ide.checksums().isEmpty() && !args.has("-C", "--strict-checksums", "-c", "--lax-checksums")) {
            args.add(ide.checksums());
        }
    }

    private void addSkipTests() {
        if (switches.skipTests() == State.OFF) {
            for (String name : List.of(SKIP_TESTS, SKIP_TEST_COMPILE)) {
                args.removeProperty(name);
                properties.remove(name);
                if (isTrue(file.property(name))) {
                    args.add("-D" + name + "=false");
                }
            }
        } else if (switches.skipTests() == State.ON) {
            properties.remove(SKIP_TESTS);
            if (!isTrue(args.property(SKIP_TESTS))) {
                args.removeProperty(SKIP_TESTS);
                args.add("-D" + SKIP_TESTS);
            }
        } else if (ide.skipTests() && args.property(SKIP_TESTS) == null) {
            properties.remove(SKIP_TESTS);
            args.add("-D" + SKIP_TESTS);
        }
    }

    private void addSwitch(State state, boolean configured, MavenOption option) {
        if (state == State.OFF) {
            args.remove(option);
        } else if ((state == State.ON || configured) && !args.names(option)) {
            args.add(option.flag());
        }
    }

    /** Nach {@link #addSwitches()}. */
    private LaunchState state() {
        boolean never = args.names(MavenOption.NO_SNAPSHOT_UPDATES) || file.names(MavenOption.NO_SNAPSHOT_UPDATES);
        boolean update = args.names(MavenOption.UPDATE_SNAPSHOTS) || file.names(MavenOption.UPDATE_SNAPSHOTS);
        return new LaunchState(skips(SKIP_TESTS) || skips(SKIP_TEST_COMPILE),
                args.names(MavenOption.OFFLINE) || file.names(MavenOption.OFFLINE),
                never ? Snapshots.NEVER : update ? Snapshots.UPDATE : Snapshots.NORMAL, profiles, fixed());
    }

    private boolean skips(String name) {
        String own = args.property(name);
        String runner = properties.get(name);
        return isTrue(own != null ? own : runner != null ? runner : file.property(name));
    }

    private static boolean isTrue(@Nullable String value) {
        return "true".equalsIgnoreCase(value);
    }

    private List<String> fixed() {
        List<String> out = new ArrayList<>();
        if (switches.offline() == State.OFF && file.names(MavenOption.OFFLINE)) {
            out.add(MavenOption.OFFLINE.flag());
        }
        if (switches.updateSnapshots() == State.ON && file.names(MavenOption.NO_SNAPSHOT_UPDATES)) {
            out.add(MavenOption.NO_SNAPSHOT_UPDATES.flag());
        }
        if (switches.updateSnapshots() == State.OFF && file.names(MavenOption.UPDATE_SNAPSHOTS)) {
            out.add(MavenOption.UPDATE_SNAPSHOTS.flag());
        }
        return out;
    }
}
