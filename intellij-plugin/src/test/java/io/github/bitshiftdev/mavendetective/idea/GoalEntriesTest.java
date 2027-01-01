package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.idea.maven.model.MavenConstants;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/** Was im Popup steht und in welcher Reihenfolge. */
class GoalEntriesTest {

    private static GoalEntries entries(String... configurations) {
        List<GoalEntry.Configuration> out = new ArrayList<>();
        for (String name : configurations) {
            out.add(new GoalEntry.Configuration("Maven." + name, name));
        }
        return new GoalEntries(MavenConstants.BASIC_PHASES, MavenConstants.PHASES, out);
    }

    private static List<String> names(GoalEntries entries, String text) {
        List<String> out = new ArrayList<>();
        for (GoalEntries.Hit hit : entries.find(text)) {
            out.add(hit.entry().name());
        }
        return out;
    }

    @Test
    void withoutTextOnlyCommonPhases() {
        assertEquals(List.of("clean", "validate", "compile", "test", "package", "verify", "install", "deploy", "site"),
                names(entries("Test alles"), " "));
    }

    @Test
    void textSearchesAllPhasesAndConfigurations() {
        assertEquals(List.of("process-test-resources"), names(entries("Test alles"), "ptr"));
        assertEquals(List.of("Nachtlauf"), names(entries("Nachtlauf"), "nacht"));
    }

    @Test
    void exactNameThenStartThenAbbreviationThenInside() {
        assertEquals(List.of("test", "Test alles", "test-compile", "Alle Tests", "generate-test-sources", "process-test-sources",
                        "generate-test-resources", "process-test-resources", "process-test-classes", "pre-integration-test",
                        "integration-test", "post-integration-test", "Lasttest"),
                names(entries("Lasttest", "Test alles", "Alle Tests"), "test"));
    }

    @Test
    void phaseWithTheExactNameComesFirst() {
        assertInstanceOf(GoalEntry.Phase.class, entries("Test alles").find("test").get(0).entry());
    }

    @Test
    void commonPhasesComeBeforeTheOthers() {
        assertEquals("package", names(entries(), "p").get(0));
        assertEquals("install", names(entries(), "in").get(0));
    }

    @Test
    void configurationsWithTheSameNameStayApart() {
        GoalEntries entries = new GoalEntries(List.of(), List.of(), List.of(
                new GoalEntry.Configuration("a", "Nachtlauf"), new GoalEntry.Configuration("b", "Nachtlauf")));
        assertEquals(2, entries.find("nacht").size());
    }
}
