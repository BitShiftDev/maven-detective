package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.idea.maven.model.MavenConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Wo der getippte Text selbst in der Liste steht. */
class GoalSearchTest {

    private static final GoalPlugin VERSIONS = new GoalPlugin(new PluginId("org.codehaus.mojo", "versions-maven-plugin", "2.18.0"),
            new GoalPlugin.Description("versions", List.of("set", "commit")));

    @BeforeEach
    void english() {
        MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.ENGLISH);
    }

    @AfterEach
    void reset() {
        MavenDetectiveBundle.useForTests(null);
    }

    private static GoalEntries entries(GoalMemory.Lists memory, String... configurations) {
        List<GoalEntry.Configuration> saved = new ArrayList<>();
        for (String name : configurations) {
            saved.add(new GoalEntry.Configuration("Maven." + name, name));
        }
        return new GoalEntries(new GoalEntries.Available(MavenConstants.BASIC_PHASES, MavenConstants.PHASES, saved, List.of(VERSIONS),
                List.of()), memory);
    }

    /** Zeilen der Liste; was getippt ist, steht in Klammern. */
    private static List<String> rows(GoalEntries entries, boolean loaded, String text) {
        List<String> out = new ArrayList<>();
        for (GoalEntries.Hit hit : new GoalSearch(entries, MavenConstants.PHASES, loaded).find(text)) {
            String name = hit.entry().name();
            out.add(hit.mark() == GoalEntries.Mark.TYPED ? "[" + name + "]" : name);
        }
        return out;
    }

    private static List<String> rows(String text, String... configurations) {
        return rows(entries(GoalMemory.Lists.EMPTY, configurations), true, text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"clean install", "clean install -DskipTests", "clean versions:set -DnewVersion=2", "verify -P ci", "verify -Pci",
            "verify -pl core -am", "verify --projects=core", "-o verify", "verify -T 4", "verify -T1C", "g:a:1.0:run@id clean", "-v -o",
            "verify -D name=value", "test -Dtest=$class$"})
    void completeCommandComesFirst(String text) {
        assertEquals("[" + text + "]", rows(text, "Nachtlauf " + text + " und mehr").get(0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"clean ver", "clean versions:", "verify -P", "verify -pl -am", "verify -xyz", "verify -of", "verify --offl",
            "verify --projects=", "clean \"install", "nacht lauf", "verify -fa"})
    void unfinishedCommandComesLast(String text) {
        List<String> rows = rows(text, text + " und mehr");
        assertEquals(text + " und mehr", rows.get(0));
        assertEquals("[" + text + "]", rows.get(rows.size() - 1));
    }

    @Test
    void onlyTheSameNameComesBeforeACompleteCommand() {
        assertEquals(List.of("Clean Install", "[clean install]", "Clean install alles"), rows("clean install", "Clean install alles", "Clean Install"));
    }

    @Test
    void oneWordThatIsAnEntryIsNotListedAgain() {
        for (String text : List.of("verify", "versions:set", " verify ", "mvn verify", "Nachtlauf")) {
            assertFalse(String.join(" ", rows(text, "Nachtlauf")).contains("["), text);
        }
        assertEquals("verify", rows("mvn verify").get(0));
        assertEquals(List.of("[versions:set@id]"), rows("versions:set@id"));
    }

    @Test
    void configurationWithSpacesIsStillFound() {
        assertEquals(List.of("Nacht lauf alles", "[nacht lauf]"), rows("nacht lauf", "Nacht lauf alles"));
    }

    @Test
    void mavenInFrontCountsForEntriesToo() {
        assertEquals("mvn nightly", rows("mvn nightly", "mvn nightly").get(0));
        assertEquals(List.of(), rows("mvn"));
        assertEquals(List.of("[clean install]"), rows("./mvnw clean \\\n install"));
    }

    @Test
    void versionAloneIsTheOnlyRow() {
        assertEquals(List.of("[-v]"), rows("-v", "pre-verify"));
    }

    @Test
    void unfinishedWordIsNoCommandBeforeAnythingIsRead() {
        GoalEntries early = entries(GoalMemory.Lists.EMPTY);
        assertEquals(List.of(), rows(early, false, "nacht"));
        assertEquals(List.of("[clean install]"), rows(early, false, "clean install"));
    }

    @Test
    void unavailableGoalCanStillBeStartedAsTyped() {
        SavedGoal gone = SavedGoal.pluginGoal(new PluginId("org.demo", "stamp-maven-plugin", "1"), "set", "stamp:set");
        assertEquals(List.of("stamp:set", "[stamp:set]"), rows(entries(new GoalMemory.Lists(List.of(gone), List.of())), true, "stamp:set"));
    }
}
