package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.idea.LaunchState.Snapshots;
import io.github.bitshiftdev.mavendetective.idea.LaunchSwitches.State;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Was aus Befehl, Einstellungen der IDE, {@code maven.config} und der Wahl des Nutzers gilt. */
class EffectiveCommandTest {

    private static final LaunchSwitches ALL_ON = new LaunchSwitches(State.ON, State.ON, State.ON);
    private static final LaunchSwitches ALL_OFF = new LaunchSwitches(State.OFF, State.OFF, State.OFF);

    private static MavenOptions ide(boolean on, Map<String, String> properties) {
        return new MavenOptions(on, properties, on, on, false, false, false, null, "", "");
    }

    private static EffectiveCommand command(String command, MavenOptions ide, String file, LaunchSwitches switches) {
        EffectiveCommand out = new EffectiveCommand(TypedCommand.of(command).arguments(), SampleBuilds.context(ide, SampleBuilds.ROOT),
                TypedCommand.of(file).arguments(), new LaunchChoice(switches, Map.of()));
        out.addSwitches();
        return out;
    }

    private static LaunchState state(String command, MavenOptions ide, String file, LaunchSwitches switches) {
        return EffectiveCommand.state(TypedCommand.of(command).arguments(), SampleBuilds.context(ide, SampleBuilds.ROOT),
                TypedCommand.of(file).arguments(), new LaunchChoice(switches, Map.of()));
    }

    /** Alle Schreibweisen, die Maven annimmt, auch mehrere Schalter in einem Wort. */
    @ParameterizedTest
    @CsvSource({
            "verify,                                            false, false, NORMAL",
            "verify -DskipTests,                                true,  false, NORMAL",
            "verify -D skipTests=TRUE,                          true,  false, NORMAL",
            "verify --define=maven.test.skip=true,              true,  false, NORMAL",
            "verify -DskipTests=false,                          false, false, NORMAL",
            "verify -o,                                         false, true,  NORMAL",
            "verify --offline,                                  false, true,  NORMAL",
            "verify -offline,                                   false, true,  NORMAL",
            "verify -oB,                                        false, true,  NORMAL",
            "verify -eoU,                                       false, true,  UPDATE",
            "verify -U,                                         false, false, UPDATE",
            "verify -nsu,                                       false, false, NEVER",
            "verify -U --no-snapshot-updates,                   false, false, NEVER",
            "verify -rf -o,                                     false, false, NORMAL",
    })
    void switchesAreReadFromTheCommand(String command, boolean skipTests, boolean offline, Snapshots snapshots) {
        LaunchState state = state(command, MavenOptions.NONE, "", LaunchSwitches.CONFIGURED);
        assertEquals(List.of(skipTests, offline, snapshots), List.of(state.skipTests(), state.offline(), state.snapshots()));

        LaunchState on = state(command, MavenOptions.NONE, "", ALL_ON);
        assertEquals(List.of(true, true, Snapshots.UPDATE), List.of(on.skipTests(), on.offline(), on.snapshots()));
        LaunchState off = state(command, ide(true, Map.of("skipTests", "true")), "", ALL_OFF);
        assertEquals(List.of(false, false, snapshots == Snapshots.NEVER ? Snapshots.NEVER : Snapshots.NORMAL),
                List.of(off.skipTests(), off.offline(), off.snapshots()));
    }

    @Test
    void switchedOffFlagLeavesTheOthersOfItsWord() {
        assertEquals(List.of("verify", "-eB", "-rf", "-o"), command("verify -eoB -U -rf -o", MavenOptions.NONE, "", ALL_OFF).args().list());
        assertEquals(List.of("verify"), command("verify -oU", MavenOptions.NONE, "", ALL_OFF).args().list());
        assertEquals(List.of("verify", "-oU", "-DskipTests"), command("verify -oU", MavenOptions.NONE, "", ALL_ON).args().list());
    }

    @Test
    void settingsOfTheIdeHoldWhereTheCommandSaysNothing() {
        LaunchState ide = state("verify", ide(true, Map.of()), "", LaunchSwitches.CONFIGURED);
        assertEquals(List.of(true, true, Snapshots.UPDATE), List.of(ide.skipTests(), ide.offline(), ide.snapshots()));
        LaunchState own = state("verify -DskipTests=false -nsu", ide(true, Map.of()), "", LaunchSwitches.CONFIGURED);
        assertEquals(List.of(false, true, Snapshots.NEVER), List.of(own.skipTests(), own.offline(), own.snapshots()));
        assertTrue(state("verify", ide(false, Map.of("maven.test.skip", "true")), "", LaunchSwitches.CONFIGURED).skipTests());
    }

    // --- .mvn/maven.config ---

    @Test
    void mavenConfigHoldsAndOnlyItsPropertiesCanBeOverridden() {
        String file = "-o -U -DskipTests -Dmaven.test.skip=true";
        LaunchState state = state("verify", MavenOptions.NONE, file, LaunchSwitches.CONFIGURED);
        assertEquals(List.of(true, true, Snapshots.UPDATE), List.of(state.skipTests(), state.offline(), state.snapshots()));
        assertEquals(List.of(), state.fixed());
        assertFalse(state("verify -DskipTests=false", MavenOptions.NONE, "-DskipTests", LaunchSwitches.CONFIGURED).skipTests());

        LaunchState off = state("verify", MavenOptions.NONE, file, ALL_OFF);
        assertEquals(List.of(false, true, Snapshots.UPDATE), List.of(off.skipTests(), off.offline(), off.snapshots()));
        assertEquals(List.of("-o", "-U"), off.fixed());
        assertEquals(List.of("verify", "-DskipTests=false", "-Dmaven.test.skip=false"),
                command("verify", MavenOptions.NONE, file, ALL_OFF).args().list());
        assertEquals(List.of("-nsu"), state("verify", MavenOptions.NONE, "-nsu", ALL_ON).fixed());
        assertEquals(Snapshots.NEVER, state("verify", MavenOptions.NONE, "-nsu", ALL_ON).snapshots());
    }

    @Test
    void nearestMvnFolderCounts(@TempDir Path root) throws IOException {
        Path build = Files.createDirectories(root.resolve("a/b"));
        assertEquals(List.of(), MavenConfigFile.arguments(build));
        Files.createDirectories(root.resolve(".mvn"));
        Files.writeString(root.resolve(".mvn/maven.config"), "# -U\n-o\n-T 2\r\n\"-Dx=a b\"\n");
        assertEquals(List.of("-o", "-T", "2", "-Dx=a b"), MavenConfigFile.arguments(build));
        Files.createDirectories(root.resolve("a/.mvn"));
        assertEquals(List.of(), MavenConfigFile.arguments(build));
    }

    // --- Profile ---

    @Test
    void everyProfileHasOneState() {
        LaunchContext ide = new LaunchContext(List.of(SampleBuilds.ROOT), Map.of("dev", true, "slow", false), MavenOptions.NONE, "mvn", null, false);
        List<String> command = List.of("verify", "-P?ci,!dev");
        LaunchState typed = EffectiveCommand.state(command, ide, List.of(), LaunchChoice.NONE);
        assertEquals(ProfileState.ON, typed.profile("ci"));
        assertEquals(ProfileState.OFF, typed.profile("dev"));
        assertEquals(ProfileState.OFF, typed.profile("slow"));
        assertEquals(ProfileState.MAVEN, typed.profile("other"));
        LaunchState chosen = EffectiveCommand.state(command, ide, List.of(), new LaunchChoice(LaunchSwitches.CONFIGURED,
                Map.of("ci", ProfileState.OFF, "dev", ProfileState.MAVEN, "slow", ProfileState.ON)));
        assertEquals(Map.of("ci", false, "slow", true), chosen.profiles());
    }
}
