package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Was laufen soll.
 *
 * @param command  Goals und Optionen, schon in Argumente zerlegt
 * @param poms     POMs der gewählten Module; leer: die Auswahl gehört zu keinem Modul
 * @param profiles Auswahl für diesen Lauf, Schlüssel ist der Name ohne Zeichen davor
 * @param values   Werte für offene Platzhalter ({@link LaunchPlan.Blocked#open()}), Schlüssel ist der Name
 * @param title    steht im Namen des Laufs für den Befehl, wenn der zu lang dafür ist; {@code null}: der Befehl selbst
 */
record LaunchRequest(@NotNull List<String> command, @NotNull LaunchTarget target, @NotNull List<Path> poms,
                     @NotNull LaunchSwitches switches, @NotNull Map<String, ProfileState> profiles,
                     @NotNull Map<String, String> values, @Nullable String title) {

    LaunchRequest(@NotNull List<String> command, @NotNull LaunchTarget target, @NotNull List<Path> poms) {
        this(command, target, poms, LaunchSwitches.CONFIGURED, Map.of(), Map.of(), null);
    }

    /**
     * Startet einen Eintrag des Popups. Ein Plugin-Goal läuft mit vollen Koordinaten, auch in einem ganzen Befehl; der Name
     * des Laufs bleibt, wie er in der Liste steht.
     *
     * @param target  {@code null}: Die IDE hat noch kein Ziel; warum es dann nicht geht, sagt der {@link LaunchPlanner}
     * @param plugins Plugins der gewählten Module
     */
    static @NotNull LaunchRequest of(@NotNull GoalEntry entry, @Nullable GoalTarget target, @NotNull GoalPlugins plugins) {
        List<String> command = switch (entry) {
            case GoalEntry.PluginGoal goal -> List.of(goal.command());
            case GoalEntry.Command typed -> plugins.translate(typed.command().arguments());
            default -> List.of(entry.name());
        };
        return new LaunchRequest(command, target == null ? LaunchTarget.MODULE : target.target(),
                target == null ? List.of() : target.poms(), LaunchSwitches.CONFIGURED, Map.of(), Map.of(), entry.name());
    }

    /** Derselbe Lauf mit dem, was der Nutzer dafür umgestellt hat. */
    @NotNull LaunchRequest with(@NotNull LaunchChoice choice) {
        return new LaunchRequest(command, target, poms, choice.switches(), choice.profiles(), values, title);
    }
}
