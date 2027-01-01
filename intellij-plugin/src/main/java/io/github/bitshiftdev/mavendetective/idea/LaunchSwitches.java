package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;

/** Schalter für einen einzelnen Lauf; sie gehen vor dem Befehl und vor den Einstellungen der IDE. */
record LaunchSwitches(@NotNull State skipTests, @NotNull State offline, @NotNull State updateSnapshots) {

    enum State {
        /** Wie im Befehl, sonst wie in der IDE eingestellt. */
        CONFIGURED,
        ON,
        OFF
    }

    static final LaunchSwitches CONFIGURED = new LaunchSwitches(State.CONFIGURED, State.CONFIGURED, State.CONFIGURED);
}
