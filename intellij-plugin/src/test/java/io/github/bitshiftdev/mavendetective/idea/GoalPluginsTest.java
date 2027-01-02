package io.github.bitshiftdev.mavendetective.idea;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Aus dem Präfix in einem Befehl werden volle Koordinaten. */
class GoalPluginsTest {

    private static final String SET = "org.demo:versions-maven-plugin:2.0:set";

    private static GoalPlugin plugin(String artifactId, String version, String prefix, String... goals) {
        return new GoalPlugin(new PluginId("org.demo", artifactId, version), new GoalPlugin.Description(prefix, List.of(goals)));
    }

    private static String translate(String command, GoalPlugin... plugins) {
        return String.join(" ", new GoalPlugins(List.of(plugins)).translate(TypedCommand.of(command).arguments()));
    }

    private static final GoalPlugin VERSIONS = plugin("versions-maven-plugin", "2.0", "versions", "set");

    @Test
    void prefixAloneAndBetweenPhases() {
        assertEquals(SET, translate("versions:set", VERSIONS));
        assertEquals("clean " + SET + " -DnewVersion=2 verify", translate("clean versions:set -DnewVersion=2 verify", VERSIONS));
    }

    @Test
    void executionStays() {
        assertEquals(SET + "@release", translate("versions:set@release", VERSIONS));
    }

    @Test
    void firstModuleDecidesAmongVersions() {
        assertEquals(SET, translate("versions:set", VERSIONS, plugin("versions-maven-plugin", "3.0", "versions", "set")));
        assertEquals("org.demo:versions-maven-plugin:3.0:set",
                translate("versions:set", plugin("versions-maven-plugin", "3.0", "versions", "set"), VERSIONS));
        assertEquals("org.demo:versions-maven-plugin:2.0:new",
                translate("versions:new", VERSIONS, plugin("versions-maven-plugin", "3.0", "versions", "new")),
                "auch wenn nur die spätere das Goal kennt");
    }

    @Test
    void amongPluginsWithTheSamePrefixTheGoalDecides() {
        assertEquals("org.demo:own-versions-maven-plugin:1:own",
                translate("versions:own", VERSIONS, plugin("own-versions-maven-plugin", "1", "versions", "own")));
    }

    @Test
    void unknownPrefixAndFullCoordinatesStay() {
        for (String command : List.of("sonar:sonar", "org.demo:versions-maven-plugin:1.0:set", "org.demo:versions-maven-plugin:set", "verify")) {
            assertEquals(command, translate(command, VERSIONS));
        }
    }

    @Test
    void valuesOfOptionsStay() {
        assertEquals("-pl versions:set " + SET + " -rf versions:set", translate("-pl versions:set versions:set -rf versions:set", VERSIONS));
    }

    /** Maven lädt es beim Start; seine Koordinaten braucht es dafür erst recht. */
    @Test
    void missingPluginIsKnownByItsUsualPrefix() {
        assertEquals(SET, translate("versions:set", new GoalPlugin(VERSIONS.id(), null)));
    }
}
