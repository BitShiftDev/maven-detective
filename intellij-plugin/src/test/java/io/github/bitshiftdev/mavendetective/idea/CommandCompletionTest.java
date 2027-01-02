package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.idea.maven.model.MavenConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Wie das letzte Wort eines Befehls weitergeht. */
class CommandCompletionTest {

    private final CommandCompletion completion = new CommandCompletion(MavenConstants.BASIC_PHASES, MavenConstants.PHASES,
            List.of("versions:set", "versions:commit", "help:effective-pom"), List.of("ci", "dev", "slow-tests"));

    @BeforeEach
    void english() {
        MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.ENGLISH);
    }

    @AfterEach
    void reset() {
        MavenDetectiveBundle.useForTests(null);
    }

    private List<String> suggestions(String text) {
        List<String> out = new ArrayList<>();
        for (GoalEntries.Hit hit : completion.suggestions(TypedCommand.of(text))) {
            out.add(hit.entry().name());
        }
        return out;
    }

    private String note(String text) {
        return completion.suggestions(TypedCommand.of(text)).get(0).note();
    }

    @Test
    void phasesAndGoals() {
        assertEquals(List.of("clean verify", "clean versions:set", "clean versions:commit"), suggestions("clean ver"));
        assertEquals(List.of("clean versions:set"), suggestions("mvn clean versions:s"));
        assertEquals(List.of("clean process-test-resources"), suggestions("clean ptr"));
        assertEquals("Command", note("clean ver"));
    }

    @Test
    void firstWordIsLeftToTheEntries() {
        assertEquals(List.of(), suggestions("ver"));
        assertEquals(List.of(), suggestions(""));
    }

    @Test
    void afterASpaceTheUsualPhasesFollow() {
        assertEquals(List.of("clean validate", "clean compile", "clean test", "clean package", "clean verify", "clean install", "clean deploy",
                "clean site"), suggestions("clean "));
    }

    @Test
    void whatIsThereIsNotSuggestedAgain() {
        assertFalse(suggestions("verify clean ver").contains("verify clean verify"));
        assertFalse(suggestions("verify -o -").contains("verify -o -o"));
        assertFalse(suggestions("verify --offline -o").contains("verify --offline --offline"));
        assertEquals(List.of(), suggestions("verify -DskipTests=false -D"));
        assertEquals(List.of("verify -P ci,dev", "verify -P ci,slow-tests"), suggestions("verify -P ci,"));
        assertEquals(List.of("verify -Pci -Pdev", "verify -Pci -Pslow-tests"), suggestions("verify -Pci -P"));
    }

    @ParameterizedTest
    @CsvSource({"clean -D,clean -DskipTests", "clean -sk,clean -DskipTests", "clean --off,clean --offline", "clean -offl,clean --offline",
            "clean -am,clean -amd", "clean --also-make-,clean --also-make-dependents", "-o -ns,-o -nsu"})
    void options(String text, String expected) {
        assertEquals(List.of(expected), suggestions(text));
    }

    @Test
    void optionsAreExplainedAndCaseCounts() {
        assertEquals("Skip tests", note("clean -Ds"));
        assertEquals("Work offline", note("clean --offl"));
        assertTrue(suggestions("clean -").contains("clean -N"));
        assertFalse(suggestions("clean -n").contains("clean -N"));
        assertTrue(suggestions("clean -").size() > 25);
    }

    /** In Maven 4 hielte das die JVM an. */
    @Test
    void longDebugIsNotSuggested() {
        assertFalse(suggestions("clean --").contains("clean --debug"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"verify -P|verify -Pci", "verify -Pc|verify -Pci", "verify -P c|verify -P ci", 
            "verify -P!c|verify -P!ci", "verify -P !c|verify -P !ci", "verify -Pdev,c|verify -Pdev,ci", "verify -Pdev,!c|verify -Pdev,!ci",
            "verify -P-c|verify -P-ci", "verify -P?c|verify -P?ci", "verify --activate-profiles=c|verify --activate-profiles=ci",
            "verify --activate-profiles c|verify --activate-profiles ci"})
    void profiles(String text, String expected) {
        assertEquals(expected, suggestions(text).get(0));
    }

    @Test
    void profilesAfterASpace() {
        assertEquals(List.of("verify -P ci", "verify -P dev", "verify -P slow-tests"), suggestions("verify -P "));
    }

    @Test
    void profileNoteSaysOnOrOff() {
        assertEquals("Turn profile on", note("verify -Pc"));
        assertEquals("Turn profile off", note("verify -P!c"));
        assertEquals("Turn profile off", note("verify -Pdev,!"));
        assertEquals("Turn profile on", note("verify -P!dev,"));
    }

    /** Was Module, Dateien und Zahlen angeht, rät der Vorschlag nicht. */
    @ParameterizedTest
    @ValueSource(strings = {"verify -pl ver", "verify -T ", "verify -f v", "verify \"ver", "verify \"ver\"", "verify -xyz"})
    void nothingToSuggest(String text) {
        assertEquals(List.of(), suggestions(text));
    }

    @Test
    void matchedPartIsHighlightedInTheWholeCommand() {
        GoalEntries.Hit hit = completion.suggestions(TypedCommand.of("clean -Dtoken=hunter2 ver")).get(0);
        assertEquals("clean -Dtoken=*** verify", hit.entry().name());
        NameMatch.Range range = hit.ranges().get(0);
        assertEquals("ver", hit.entry().name().substring(range.start(), range.end()));
        NameMatch.Range profile = completion.suggestions(TypedCommand.of("verify -Pdev,!c")).get(0).ranges().get(0);
        assertEquals("c", "verify -Pdev,!ci".substring(profile.start(), profile.end()));
    }

    @Test
    void longListsAreCut() {
        List<String> profiles = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            profiles.add("p" + i);
        }
        CommandCompletion many = new CommandCompletion(List.of(), List.of(), List.of(), profiles);
        assertEquals(CommandCompletion.MAX, many.suggestions(TypedCommand.of("verify -P")).size());
    }
}
