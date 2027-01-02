package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.idea.LaunchSwitches.State;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static io.github.bitshiftdev.mavendetective.idea.LaunchSwitch.OFFLINE;
import static io.github.bitshiftdev.mavendetective.idea.LaunchSwitch.SKIP_TESTS;
import static io.github.bitshiftdev.mavendetective.idea.LaunchSwitch.UPDATE_SNAPSHOTS;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Ein Druck stellt um, was gerade gilt; der zweite macht ihn rückgängig. */
class ChoiceEditorTest {

    private final ChoiceEditor editor = new ChoiceEditor();

    private static Function<LaunchChoice, LaunchState> of(String command, String file) {
        return c -> EffectiveCommand.state(List.of(command.split(" ")), SampleBuilds.sample(), TypedCommand.of(file).arguments(), c);
    }

    private State state(LaunchSwitch of) {
        return of.of(editor.choice().switches());
    }

    @Test
    void secondPressTakesTheFirstBack() {
        for (LaunchSwitch s : LaunchSwitch.values()) {
            for (String command : List.of("verify", "verify -o -U -DskipTests", "verify -nsu")) {
                boolean on = s.isOn(of(command, "").apply(LaunchChoice.NONE));
                editor.flip(s, of(command, ""));
                assertEquals(on ? State.OFF : State.ON, state(s));
                editor.flip(s, of(command, ""));
                assertEquals(LaunchChoice.NONE, editor.choice());
            }
        }
    }

    /** Die Wahl bleibt beim Wechsel des Eintrags; umgestellt wird, was dort gilt. */
    @Test
    void choiceHoldsForTheNextEntry() {
        editor.flip(OFFLINE, of("verify", ""));
        assertEquals(State.ON, state(OFFLINE));
        editor.flip(OFFLINE, of("verify -o", ""));
        assertEquals(State.OFF, state(OFFLINE));
        editor.flip(OFFLINE, of("verify", ""));
        assertEquals(State.ON, state(OFFLINE));
        assertEquals(State.CONFIGURED, state(SKIP_TESTS));
    }

    /** Gegen maven.config kommt sie nicht an: Der erste Druck sagt das, der zweite nimmt ihn zurück. */
    @Test
    void choiceAgainstMavenConfigCanBeTakenBack() {
        editor.flip(OFFLINE, of("verify", "-o"));
        assertEquals(State.OFF, state(OFFLINE));
        editor.flip(OFFLINE, of("verify", "-o"));
        assertEquals(LaunchChoice.NONE, editor.choice());
        editor.flip(UPDATE_SNAPSHOTS, of("verify", "-nsu"));
        assertEquals(State.ON, state(UPDATE_SNAPSHOTS));
        editor.flip(UPDATE_SNAPSHOTS, of("verify", "-nsu"));
        assertEquals(LaunchChoice.NONE, editor.choice());
    }

    @Test
    void earlyPressesCountOnceEverythingIsKnown() {
        for (LaunchSwitch s : List.of(OFFLINE, SKIP_TESTS, OFFLINE, OFFLINE, UPDATE_SNAPSHOTS, UPDATE_SNAPSHOTS)) {
            editor.flipLater(s);
        }
        editor.flipEarly(of("verify -o", ""));
        assertEquals(new LaunchChoice(new LaunchSwitches(State.ON, State.OFF, State.CONFIGURED), Map.of()), editor.choice());
        editor.flipEarly(of("verify -o", ""));
        assertEquals(State.OFF, state(OFFLINE));
    }
}
