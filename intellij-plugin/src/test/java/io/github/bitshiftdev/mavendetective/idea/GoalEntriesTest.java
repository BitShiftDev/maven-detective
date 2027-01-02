package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.idea.maven.model.MavenConstants;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
                List.of(plugins), List.of()), GoalMemory.Lists.EMPTY);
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

    // --- Favoriten und zuletzt benutzte ---

    private static final SavedGoal SET = SavedGoal.pluginGoal(new PluginId("org.codehaus.mojo", "versions-maven-plugin", null), "set",
            "versions:set");

    private static GoalEntries entries(List<SavedGoal> favourites, List<SavedGoal> recent, GoalPlugin... plugins) {
        return new GoalEntries(new GoalEntries.Available(MavenConstants.BASIC_PHASES, MavenConstants.PHASES,
                List.of(new GoalEntry.Configuration("a", "Verify alles")), List.of(plugins), List.of()), new GoalMemory.Lists(favourites, recent));
    }

    private static List<SavedGoal> phases(String... names) {
        List<SavedGoal> out = new ArrayList<>();
        for (String name : names) {
            out.add(SavedGoal.phase(name));
        }
        return out;
    }

    private static List<String> marked(GoalEntries entries, String text, GoalEntries.Mark mark) {
        List<String> out = new ArrayList<>();
        for (GoalEntries.Hit hit : entries.find(text)) {
            if (hit.mark() == mark) {
                out.add(hit.entry().name());
            }
        }
        return out;
    }

    @Test
    void withoutTextFavouritesThenRecentThenConfigurationsThenPhases() {
        GoalEntries entries = entries(phases("verify", "test"), phases("install", "verify", "process-classes"));
        assertEquals(List.of("verify", "test", "install", "process-classes", "Verify alles", "clean", "validate", "compile", "package",
                "deploy", "site"), names(entries, ""));
        assertEquals(List.of("verify", "test"), marked(entries, "", GoalEntries.Mark.FAVOURITE));
        assertEquals(List.of("install", "process-classes"), marked(entries, "", GoalEntries.Mark.RECENT));
    }

    @Test
    void onlyTheFiveNewestShowWithoutTextAllWithIt() {
        List<SavedGoal> recent = phases("process-sources", "process-resources", "process-classes", "process-test-sources",
                "process-test-resources", "process-test-classes");
        GoalEntries entries = entries(List.of(), recent);
        assertEquals(names(entries, "").subList(0, 6), List.of("process-sources", "process-resources", "process-classes",
                "process-test-sources", "process-test-resources", "Verify alles"));
        assertEquals(6, marked(entries, "process", GoalEntries.Mark.RECENT).size());
    }

    @Test
    void withTextQualityDecidesBeforeFavourites() {
        GoalEntries entries = entries(phases("pre-integration-test", "test-compile"), phases("process-test-classes"));
        assertEquals(List.of("test", "test-compile", "pre-integration-test", "process-test-classes"), names(entries, "test").subList(0, 4));
    }

    @Test
    void nothingIsListedTwice() {
        GoalPlugin plugin = plugin("versions-maven-plugin", "2.18.0", "versions", "set");
        SavedGoal configuration = SavedGoal.configuration("a", "Verify alles");
        List<SavedGoal> all = List.of(SET, configuration, SavedGoal.phase("verify"));
        GoalEntries entries = entries(all, all, plugin, plugin);
        for (String text : List.of("", "e", "ver", "versions:set")) {
            List<GoalEntry> found = new ArrayList<>();
            for (GoalEntries.Hit hit : entries.find(text)) {
                assertFalse(found.contains(hit.entry()), text + ": " + hit.entry());
                found.add(hit.entry());
            }
        }
        assertEquals(List.of("versions:set", "Verify alles", "verify"), names(entries, "").subList(0, 3));
    }

    @Test
    void savedPluginGoalStartsTheVersionOfTheModule() {
        GoalEntries entries = entries(List.of(SET), List.of(), plugin("versions-maven-plugin", "3.0", "versions", "set"));
        assertEquals("org.codehaus.mojo:versions-maven-plugin:3.0:set", ((GoalEntry.PluginGoal) entries.find("").get(0).entry()).command());
    }

    /** Sein Name steht ja da; Maven lädt es beim Start. */
    @Test
    void savedPluginGoalStaysStartableWhenThePluginIsMissingLocally() {
        GoalEntries entries = entries(List.of(SET), List.of(), missing("versions-maven-plugin", "3.0"));
        assertEquals("org.codehaus.mojo:versions-maven-plugin:3.0:set", ((GoalEntry.PluginGoal) entries.find("").get(0).entry()).command());
    }

    @Test
    void savedPluginGoalThatIsGoneStaysAndSaysWhy() {
        for (GoalEntries entries : List.of(entries(List.of(SET), List.of()),
                entries(List.of(SET), List.of(), plugin("versions-maven-plugin", "3.0", "versions", "commit")))) {
            for (String text : List.of("", "versions:set")) {
                assertEquals("versions:set", names(entries, text).get(0));
                assertInstanceOf(GoalEntry.Unavailable.class, entries.find(text).get(0).entry());
            }
        }
    }

    @Test
    void deletedConfigurationIsNotListed() {
        List<SavedGoal> gone = List.of(SavedGoal.configuration("b", "Nachtlauf"));
        assertFalse(names(entries(gone, gone), "").contains("Nachtlauf"));
        assertFalse(names(entries(gone, gone), "nacht").contains("Nachtlauf"));
    }

    @Test
    void configurationShowsItsPresentName() {
        assertEquals("Verify alles", names(entries(List.of(SavedGoal.configuration("a", "früher")), List.of()), "").get(0));
    }

    /** Solange nichts gelesen ist, steht alles Gemerkte schon da. */
    @Test
    void savedGoalsShowBeforeAnythingIsRead() {
        List<SavedGoal> saved = List.of(SET, SavedGoal.configuration("b", "Nachtlauf"));
        GoalEntries entries = new GoalEntries(new GoalEntries.Available(List.of("clean"), List.of("clean"), null, null, List.of()),
                new GoalMemory.Lists(saved, List.of()));
        assertEquals(List.of("versions:set", "Nachtlauf", "clean"), names(entries, ""));
        assertInstanceOf(GoalEntry.PluginGoal.class, entries.find("").get(0).entry());
    }

    /** 200 Module mit je 40 Plugins: Ein Tastendruck darf nicht zu spüren sein. Die Grenze ist weit, damit sie nur Echtes trifft. */
    @Test
    void typingStaysFastInLargeProjects() {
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
        long start = System.nanoTime();
        GoalEntries entries = entries(List.of(SET), List.of(SET), plugins.toArray(new GoalPlugin[0]));
        for (String text : List.of("d", "di", "dis", "dsu", "demo1:dsu1", "updates", "nothing-of-this-kind", "s", "e", "a")) {
            entries.find(text);
        }
        long found = System.nanoTime();
        assertTrue(found - start < 3_000_000_000L, "ms: " + (found - start) / 1_000_000);
    }
}
