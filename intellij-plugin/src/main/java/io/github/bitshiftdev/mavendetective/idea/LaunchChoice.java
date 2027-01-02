package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;

import java.util.Map;

/**
 * Was der Nutzer für einen einzelnen Lauf umgestellt hat; es geht vor dem Befehl und vor den Einstellungen der IDE.
 *
 * @param profiles nur die umgestellten, Schlüssel ist der Name ohne Zeichen davor
 */
record LaunchChoice(@NotNull LaunchSwitches switches, @NotNull Map<String, ProfileState> profiles) {

    static final LaunchChoice NONE = new LaunchChoice(LaunchSwitches.CONFIGURED, Map.of());
}
