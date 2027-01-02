package io.github.bitshiftdev.mavendetective.idea;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Favoriten und zuletzt benutzte Goals. */
class GoalMemoryTest {

    private final GoalMemory memory = new GoalMemory();

    private static List<String> names(List<SavedGoal> goals) {
        List<String> out = new ArrayList<>();
        for (SavedGoal g : goals) {
            out.add(g.name());
        }
        return out;
    }

    private static SavedGoal pluginGoal(String version) {
        return SavedGoal.pluginGoal(new PluginId("org.demo", "stamp-maven-plugin", version), "set", "stamp:set");
    }

    @Test
    void favouritesKeepTheOrderInWhichTheyWereAdded() {
        memory.toggleFavourite(SavedGoal.phase("verify"));
        memory.toggleFavourite(SavedGoal.phase("clean"));
        memory.toggleFavourite(pluginGoal("1.0"));
        memory.toggleFavourite(SavedGoal.phase("clean"));
        memory.toggleFavourite(SavedGoal.phase("clean"));
        assertEquals(List.of("verify", "stamp:set", "clean"), names(memory.lists().favourites()));
    }

    @Test
    void newestComesFirstAndNothingTwice() {
        for (String phase : List.of("clean", "verify", "test", "clean")) {
            memory.used(SavedGoal.phase(phase));
        }
        assertEquals(List.of("clean", "test", "verify"), names(memory.lists().recent()));
    }

    @Test
    void onlyTheNewestTwentyAreKept() {
        for (int i = 1; i <= 25; i++) {
            memory.used(SavedGoal.phase("p" + i));
        }
        List<String> names = names(memory.lists().recent());
        assertEquals(20, names.size());
        assertEquals("p25", names.get(0));
        assertEquals("p6", names.get(19));
    }

    @Test
    void pluginGoalIsTheSameInEveryVersion() {
        memory.used(pluginGoal("1.0"));
        memory.used(pluginGoal("2.0"));
        assertEquals(List.of("stamp:set"), names(memory.lists().recent()));
        memory.toggleFavourite(pluginGoal("1.0"));
        memory.toggleFavourite(pluginGoal("2.0"));
        assertEquals(List.of(), memory.lists().favourites());
    }

    @Test
    void sameCommandIsRememberedOnce() {
        memory.used(SavedGoal.command("clean install -DskipTests"));
        memory.used(SavedGoal.command("clean install"));
        memory.used(SavedGoal.command("clean install -DskipTests"));
        assertEquals(List.of("clean install -DskipTests", "clean install"), names(memory.lists().recent()));
    }

    /** In einem Modul, das dieses Plugin nicht verwendet, ist das Goal nur ein getippter Befehl. */
    @Test
    void typedPluginGoalIsThePluginGoal() {
        memory.toggleFavourite(pluginGoal("1.0"));
        memory.used(pluginGoal("1.0"));
        memory.used(SavedGoal.command("stamp:set"));
        memory.toggleFavourite(SavedGoal.command("stamp:set"));
        assertEquals(List.of(), memory.lists().favourites());
        assertEquals(List.of(SavedGoal.command("stamp:set")), memory.lists().recent());
    }

    /** Eine Run-Konfiguration kann heißen wie eine Phase. */
    @Test
    void kindsStayApart() {
        memory.used(SavedGoal.phase("verify"));
        memory.used(SavedGoal.configuration("verify", "verify"));
        assertEquals(2, memory.lists().recent().size());
    }

    @Test
    void renamedConfigurationKeepsItsPlace() {
        memory.toggleFavourite(SavedGoal.configuration("Maven.alt", "alt"));
        memory.toggleFavourite(SavedGoal.phase("verify"));
        memory.used(SavedGoal.configuration("Maven.alt", "alt"));
        memory.renamed(SavedGoal.configuration("Maven.alt", ""), SavedGoal.configuration("Maven.neu", "neu"));
        assertEquals(List.of("neu", "verify"), names(memory.lists().favourites()));
        assertEquals(List.of(SavedGoal.configuration("Maven.neu", "neu")), memory.lists().recent());
    }

    @Test
    void forgottenGoalLeavesBothLists() {
        memory.toggleFavourite(SavedGoal.configuration("a", "a"));
        memory.used(SavedGoal.configuration("a", "a"));
        memory.forget(SavedGoal.configuration("a", ""));
        assertEquals(GoalMemory.Lists.EMPTY, memory.lists());
    }
}
