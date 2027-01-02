package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.idea.LaunchState.Snapshots;
import io.github.bitshiftdev.mavendetective.idea.LaunchSwitches.State;
import org.jetbrains.annotations.NotNull;

/** Einer der {@link LaunchSwitches}, zum Ablesen und Umstellen. */
enum LaunchSwitch {
    SKIP_TESTS,
    OFFLINE,
    UPDATE_SNAPSHOTS;

    boolean isOn(@NotNull LaunchState state) {
        return switch (this) {
            case SKIP_TESTS -> state.skipTests();
            case OFFLINE -> state.offline();
            case UPDATE_SNAPSHOTS -> state.snapshots() == Snapshots.UPDATE;
        };
    }

    @NotNull State of(@NotNull LaunchSwitches switches) {
        return switch (this) {
            case SKIP_TESTS -> switches.skipTests();
            case OFFLINE -> switches.offline();
            case UPDATE_SNAPSHOTS -> switches.updateSnapshots();
        };
    }

    /** Die Schalter mit diesem in einer anderen Stellung. */
    @NotNull LaunchSwitches set(@NotNull LaunchSwitches switches, @NotNull State state) {
        return new LaunchSwitches(this == SKIP_TESTS ? state : switches.skipTests(), this == OFFLINE ? state : switches.offline(),
                this == UPDATE_SNAPSHOTS ? state : switches.updateSnapshots());
    }
}
