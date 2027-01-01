package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.idea.maven.model.MavenConstants;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/** Was im Popup steht und in welcher Reihenfolge. */
class GoalEntriesTest {

    private static GoalEntries entries(String... configurations) {
        List<GoalEntry.Configuration> out = new ArrayList<>();
        for (String name : configurations) {
            out.add(new GoalEntry.Configuration("Maven." + name, name));
        }
        return entries(out);
    }

    private static GoalEntries entries(List<GoalEntry.Configuration> configurations, GoalPlugin... plugins) {
        return new GoalEntries(new GoalEntries.Available(MavenConstants.BASIC_PHASES, MavenConstants.PHASES, configurations,
                List.of(plugins)));
    }

    private static GoalPlugin plugin(String artifactId, String version, String prefix, String... goals) {
        return new GoalPlugin(new PluginId("org.codehaus.mojo", artifactId, version), new GoalPlugin.Description(prefix, List.of(goals)));
    }

    private static GoalPlugin missing(String artifactId, String version) {
        return new GoalPlugin(new PluginId("org.codehaus.mojo", artifactId, version), null);
    }

    private static List<String> origins(GoalEntries entries, String text) {
        List<String> out = new ArrayList<>();
        for (GoalEntries.Hit hit : entries.find(text)) {
            out.add(hit.entry() instanceof GoalEntry.PluginGoal goal ? goal.origin() : "");
        }
        return out;
    }

    private static List<String> names(GoalEntries entries, String text) {
        List<String> out = new ArrayList<>();
        for (GoalEntries.Hit hit : entries.find(text)) {
            out.add(hit.entry().name());
        }
        return out;
    }

    @Test
    void withoutTextConfigurationsAndCommonPhases() {
        assertEquals(List.of("Test alles", "clean", "validate", "compile", "test", "package", "verify", "install", "deploy", "site"),
                names(entries(List.of(new GoalEntry.Configuration("a", "Test alles")), plugin("versions-maven-plugin", "2.18.0", "versions", "set")),
                        " "));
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
        GoalEntries entries = entries(List.of(new GoalEntry.Configuration("a", "Nachtlauf"), new GoalEntry.Configuration("b", "Nachtlauf")));
        assertEquals(2, entries.find("nacht").size());
    }

    // --- Plugin-Goals ---

    @Test
    void pluginGoalsComeLastAmongEqualHits() {
        GoalEntries entries = entries(List.of(new GoalEntry.Configuration("a", "Versionen")),
                plugin("versions-maven-plugin", "2.18.0", "versions", "set", "display-dependency-updates"));
        assertEquals(List.of("Versionen", "verify", "versions:set", "versions:display-dependency-updates"), names(entries, "ver"));
        assertEquals(List.of("versions:display-dependency-updates"), names(entries, "v:ddu"));
        assertEquals("versions:set", names(entries, "versions:set").get(0));
    }

    @Test
    void pluginGoalStartsWithFullCoordinates() {
        GoalEntry.PluginGoal goal = (GoalEntry.PluginGoal) entries(List.of(), plugin("versions-maven-plugin", "2.18.0", "versions", "set"))
                .find("versions:set").get(0).entry();
        assertEquals("org.codehaus.mojo:versions-maven-plugin:2.18.0:set", goal.command());
        assertEquals("versions", goal.origin());
    }

    @Test
    void samePluginInSeveralModulesIsListedOnce() {
        GoalPlugin plugin = plugin("versions-maven-plugin", "2.18.0", "versions", "set");
        assertEquals(List.of("versions:set"), names(entries(List.of(), plugin, plugin), "versions"));
    }

    @Test
    void differentVersionsAreListedEachWithItsVersion() {
        GoalEntries entries = entries(List.of(), plugin("versions-maven-plugin", "2.18.0", "versions", "set"),
                plugin("versions-maven-plugin", "2.17.0", "versions", "set"), plugin("exec-maven-plugin", "3.5.0", "exec", "java"));
        assertEquals(List.of("versions 2.18.0", "versions 2.17.0"), origins(entries, "versions:set"));
        assertEquals(List.of("exec"), origins(entries, "exec:java"));
    }

    @Test
    void pluginsWithTheSamePrefixStayApart() {
        GoalEntries entries = entries(List.of(), plugin("versions-maven-plugin", "2.18.0", "versions", "set"),
                plugin("own-versions-maven-plugin", "1", "versions", "set"));
        assertEquals(List.of("org.codehaus.mojo:versions-maven-plugin", "org.codehaus.mojo:own-versions-maven-plugin"),
                origins(entries, "versions:set"));
    }

    @Test
    void usualPrefixIsTheOneMavenDerives() {
        assertEquals("versions", missing("versions-maven-plugin", null).id().usualPrefix());
        assertEquals("clean", missing("maven-clean-plugin", null).id().usualPrefix());
        assertEquals("plugin", missing("maven-plugin-plugin", null).id().usualPrefix());
        assertEquals("sonar", missing("sonar-maven-plugin", null).id().usualPrefix());
    }

    // --- Fehlende Plugins ---

    @Test
    void missingPluginShowsUpWhenTheTextMatchesIt() {
        GoalEntries entries = entries(List.of(), missing("versions-maven-plugin", "2.18.0"), missing("maven-clean-plugin", "3.2.0"));
        for (String text : List.of("versions", "versions:", "Versions:set", "versions-maven-plugin", "versions-m")) {
            assertEquals(List.of("versions-maven-plugin"), names(entries, text), text);
        }
        assertEquals(List.of("clean", "maven-clean-plugin"), names(entries, "clean"));
        for (String text : List.of("", "plugin", "xyz")) {
            assertFalse(names(entries, text).contains("versions-maven-plugin"), text);
        }
    }

    @Test
    void matchedPartOfAMissingPluginIsHighlighted() {
        GoalEntries entries = entries(List.of(), missing("maven-clean-plugin", "3.2.0"));
        assertEquals(List.of(new NameMatch.Range(6, 11)), entries.find("clean").get(1).ranges());
        assertEquals(List.of(new NameMatch.Range(0, 11)), entries.find("maven-clean").get(0).ranges());
    }

    /** Wer das Plugin unter diesem Namen gesucht und geladen hat, sieht danach seine Goals. */
    @Test
    void fullNameOfThePluginFindsItsGoals() {
        GoalEntries entries = entries(List.of(), plugin("versions-maven-plugin", "2.18.0", "versions", "set"));
        assertEquals(List.of("versions:set"), names(entries, "versions-maven-plugin"));
        assertEquals(List.of(), names(entries, "versions:nope"));
    }
}
