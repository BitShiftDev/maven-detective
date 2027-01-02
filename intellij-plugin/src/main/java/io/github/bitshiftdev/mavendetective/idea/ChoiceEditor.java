package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.idea.LaunchSwitches.State;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Was der Nutzer im Popup für den nächsten Lauf umstellt; es lebt so lange wie das Popup. Umstellen heißt: das Gegenteil von
 * dem, was für den gewählten Eintrag gerade gilt. Führt das zurück zu dem, was ohne Wahl gälte, gibt es keine Wahl mehr.
 */
final class ChoiceEditor {

    private LaunchChoice choice = LaunchChoice.NONE;
    /** Umgestellt, bevor bekannt war, was gilt; zweimal drücken hebt sich auf. */
    private final Set<LaunchSwitch> early = EnumSet.noneOf(LaunchSwitch.class);

    @NotNull LaunchChoice choice() {
        return choice;
    }

    /** Merkt sich den Tastendruck, bis {@link #flipEarly} weiß, was er bedeutet. */
    void flipLater(@NotNull LaunchSwitch pressed) {
        if (!early.remove(pressed)) {
            early.add(pressed);
        }
    }

    /** @param state was mit einer Wahl für den gewählten Eintrag gilt */
    void flipEarly(@NotNull Function<LaunchChoice, LaunchState> state) {
        for (LaunchSwitch pressed : early) {
            flip(pressed, state);
        }
        early.clear();
    }

    /** @param state was mit einer Wahl für den gewählten Eintrag gilt */
    void flip(@NotNull LaunchSwitch pressed, @NotNull Function<LaunchChoice, LaunchState> state) {
        boolean wanted = !pressed.isOn(state.apply(choice));
        State before = pressed.of(choice.switches());
        State next = pressed.isOn(state.apply(with(pressed, State.CONFIGURED))) == wanted ? State.CONFIGURED : wanted ? State.ON : State.OFF;
        // Kommt die Wahl gegen maven.config nicht an, gilt weiter dasselbe; der zweite Druck nimmt sie zurück
        choice = with(pressed, next == before ? State.CONFIGURED : next);
    }

    /** @param state was mit einer Wahl für den gewählten Eintrag gilt */
    void choose(@NotNull String profile, @NotNull ProfileState wanted, @NotNull Function<LaunchChoice, LaunchState> state) {
        Map<String, ProfileState> profiles = new LinkedHashMap<>(choice.profiles());
        profiles.remove(profile);
        LaunchChoice without = new LaunchChoice(choice.switches(), Collections.unmodifiableMap(profiles));
        if (state.apply(without).profile(profile) == wanted) {
            choice = without;
            return;
        }
        Map<String, ProfileState> changed = new LinkedHashMap<>(profiles);
        changed.put(profile, wanted);
        choice = new LaunchChoice(choice.switches(), Collections.unmodifiableMap(changed));
    }

    private LaunchChoice with(LaunchSwitch changed, State state) {
        return new LaunchChoice(changed.set(choice.switches(), state), choice.profiles());
    }
}
