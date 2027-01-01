package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Was laufen soll.
 *
 * @param command  Goals und Optionen, schon in Argumente zerlegt
 * @param poms     POMs der gewählten Module; leer: die Auswahl gehört zu keinem Modul
 * @param profiles Auswahl für diesen Lauf, {@code false}: ausgeschaltet
 */
record LaunchRequest(@NotNull List<String> command, @NotNull LaunchTarget target, @NotNull List<Path> poms,
                     @NotNull LaunchSwitches switches, @NotNull Map<String, Boolean> profiles) {

    LaunchRequest(@NotNull List<String> command, @NotNull LaunchTarget target, @NotNull List<Path> poms) {
        this(command, target, poms, LaunchSwitches.CONFIGURED, Map.of());
    }
}
