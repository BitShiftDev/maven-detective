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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    private static GoalSearch search(GoalMemory.Lists memory, boolean loaded, String... configurations) {
        List<GoalEntry.Configuration> saved = new ArrayList<>();
        for (String name : configurations) {
            saved.add(new GoalEntry.Configuration("Maven." + name, name));
        }
        GoalEntries.Available available = new GoalEntries.Available(MavenConstants.BASIC_PHASES, MavenConstants.PHASES, saved,
                List.of(VERSIONS), List.of("ci", "dev"));
        return new GoalSearch(available, new GoalEntries(available, memory), loaded);
    }

    /** Zeilen der Liste; was getippt ist, steht in Klammern. */
    private static List<String> rows(GoalSearch search, String text) {
        List<String> out = new ArrayList<>();
        for (GoalEntries.Hit hit : search.find(text)) {
            String name = hit.entry().name();
            out.add(hit.mark() == GoalEntries.Mark.TYPED ? "[" + name + "]" : name);
        }
        return out;
    }

    private static List<String> rows(String text, String... configurations) {
        return rows(search(GoalMemory.Lists.EMPTY, true, configurations), text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"clean install", "clean install -DskipTests", "clean versions:set -DnewVersion=2", "verify -P ci", "verify -Pci",
            "verify -pl core -am", "verify --projects=core", "-o verify", "verify -T 4", "verify -T1C", "g:a:1.0:run@id clean", "-v -o",
            "verify -D name=value", "test -Dtest=$class$", "clean versions:com ", "clean versions:commit", "clean versions:xyz", "clean other:se",
            "verify -Pde ", "verify -Pdev", "verify -Pci,!dev", "verify -Pxyz", "verify -P xyz", "verify -Dskip", "verify -P '!de'"})
    void completeCommandComesFirst(String text) {
        assertEquals("[" + text.trim() + "]", rows(text, "Nachtlauf " + text + " und mehr").get(0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"clean ver", "clean versions:", "verify -P", "verify -pl -am", "verify -xyz", "verify -of", "verify --offl",
            "verify --projects=", "clean \"install", "nacht lauf", "verify -fa", "clean versions:com", "verify -Pde", "verify -P de", "verify -P!de",
            "verify -Pci,de", "verify -Pci,!de", "verify --activate-profiles=de", "verify --activate-profiles !de", "verify -Pci,"})
    void unfinishedCommandComesLast(String text) {
        List<String> rows = rows(text, text + " und mehr");
        assertEquals(text + " und mehr", rows.get(0));
        assertEquals("[" + text + "]", rows.get(rows.size() - 1));
    }

    /** Sonst startete Enter ein Goal oder Profil, das es nicht gibt. */
    @Test
    void suggestionComesBeforeAStartedGoalOrProfile() {
        assertEquals(List.of("clean versions:commit", "[clean versions:com]"), rows("clean versions:com"));
        assertEquals(List.of("verify -Pdev", "[verify -Pde]"), rows("verify -Pde"));
        assertEquals(List.of("verify -Pci,!dev", "[verify -Pci,!de]"), rows("verify -Pci,!de"));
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
        GoalSearch early = search(GoalMemory.Lists.EMPTY, false);
        assertEquals(List.of(), rows(early, "nacht"));
        assertEquals(List.of("[clean install]"), rows(early, "clean install"));
    }

    @Test
    void unavailableGoalCanStillBeStartedAsTyped() {
        SavedGoal gone = SavedGoal.pluginGoal(new PluginId("org.demo", "stamp-maven-plugin", "1"), "set", "stamp:set");
        assertEquals(List.of("stamp:set", "[stamp:set]"), rows(search(new GoalMemory.Lists(List.of(gone), List.of()), true), "stamp:set"));
    }

    @Test
    void suggestionsStandBetweenEntriesAndTheTextItself() {
        assertEquals(List.of("clean verify alles", "clean verify", "clean versions:set", "clean versions:commit", "[clean ver]"),
                rows("clean ver", "clean verify alles"));
        assertEquals(List.of("verify -Pci", "[verify -Pc]"), rows("verify -Pc"));
    }

    @Test
    void rememberedCommandIsNotSuggestedAgain() {
        GoalMemory.Lists memory = new GoalMemory.Lists(List.of(SavedGoal.command("clean verify")), List.of());
        assertEquals(List.of("clean verify", "clean versions:set", "clean versions:commit", "[clean ver]"), rows(search(memory, true), "clean ver"));
        assertEquals("clean verify", rows(search(memory, true), "clean  verify ").get(0));
        assertFalse(rows(search(memory, true), "clean verify").contains("[clean verify]"));
    }

    /** Ein Goal, das in einem anderen Modul getippt wurde, ist hier das des Plugins. */
    @Test
    void rememberedGoalBecomesTheOneOfThePlugin() {
        GoalMemory.Lists memory = new GoalMemory.Lists(List.of(), List.of(SavedGoal.command("versions:set"), SavedGoal.command("foo:bar")));
        List<GoalEntries.Hit> all = search(memory, true).find("");
        assertInstanceOf(GoalEntry.PluginGoal.class, all.get(0).entry());
        assertInstanceOf(GoalEntry.Command.class, all.get(1).entry());
        assertEquals(List.of("versions:set"), rows(search(memory, true), "versions:set"));
    }

    /** 200 Module mit je 40 Plugins: Ein Tastendruck darf nicht zu spüren sein. */
    @Test
    void typingACommandStaysFastInLargeProjects() {
        List<GoalPlugin> plugins = new ArrayList<>();
        for (int module = 0; module < 200; module++) {
            for (int p = 0; p < 40; p++) {
                List<String> goals = new ArrayList<>();
                for (int g = 0; g < 20; g++) {
                    goals.add("display-something-updates-" + g);
                }
                plugins.add(new GoalPlugin(new PluginId("org.demo", "demo" + p + "-maven-plugin", "1." + module % 3),
                        new GoalPlugin.Description("demo" + p, goals)));
            }
        }
        GoalEntries.Available available = new GoalEntries.Available(MavenConstants.BASIC_PHASES, MavenConstants.PHASES, List.of(), plugins, List.of());
        GoalSearch search = new GoalSearch(available, new GoalEntries(available, GoalMemory.Lists.EMPTY), true);
        String text = "clean demo1:display-something-updates-1 -DskipTests -Pci e";
        long start = System.nanoTime();
        for (int i = 1; i <= text.length(); i++) {
            search.find(text.substring(0, i));
        }
        long perKey = (System.nanoTime() - start) / text.length() / 1_000;
        System.out.println("Mikrosekunden je Taste: " + perKey);
        assertTrue(perKey < 200_000, "µs: " + perKey);
    }
}
