package io.github.bitshiftdev.mavendetective.core.io;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

class BlockPrefixTest {

    @Test
    void quoteMarksAreRemovedFromEveryLineOfAQuotedLog() {
        assertEquals(
                Arrays.asList("mvn package", "", "[ERROR] App.java:[7,28] cannot find symbol", "  symbol:   class Foo"),
                BlockPrefix.QUOTE.strip(Arrays.asList(
                        "> mvn package", ">", "> [ERROR] App.java:[7,28] cannot find symbol", ">   symbol:   class Foo")));
    }

    @Test
    void nestedQuoteMarksAreRemoved() {
        assertEquals(
                Arrays.asList("mvn package", "[ERROR] a", "[ERROR] b", "[ERROR] c"),
                BlockPrefix.QUOTE.strip(Arrays.asList("> mvn package", ">> [ERROR] a", "> > [ERROR] b", ">[ERROR] c")));
    }

    @Test
    void secondsOfADockerBuildAreRemovedFromEveryLine() {
        assertEquals(
                Arrays.asList("[ERROR] App.java:[7,28] cannot find symbol", "  symbol:   class Foo", "", "[ERROR] x"),
                BlockPrefix.DOCKER_SECONDS.strip(Arrays.asList(
                        "2.232 [ERROR] App.java:[7,28] cannot find symbol", "2.232   symbol:   class Foo", "2.23", "10.1 [ERROR] x")));
    }

    @Test
    void linesAroundTheBlockStayAsTheyAre() {
        List<String> stripped = BlockPrefix.QUOTE.strip(Arrays.asList(
                "> only a remark", "", "> [ERROR] x", "text", "> another remark"));

        assertEquals(Arrays.asList("> only a remark", "", "[ERROR] x", "text", "> another remark"), stripped);
    }

    /** JUnit bricht mehrzeilige Vergleiche so um; ohne Maven-Level daneben ist das kein Zitat. */
    @Test
    void blockWithoutMavenLevelIsNotTouched() {
        List<String> comparison = Arrays.asList("[ERROR] expected: <a", "> but was: <b", ">", "[INFO] x");
        List<String> numbers = Arrays.asList("1.5 GB free", "2.0 GB used", "[ERROR] x");

        assertSame(comparison, BlockPrefix.QUOTE.strip(comparison));
        assertSame(numbers, BlockPrefix.DOCKER_SECONDS.strip(numbers));
    }

    /** Alle Testlogs sind normale Logs, bis auf die mit {@code quoted} bzw. {@code docker-build} im Namen. */
    @Test
    void onlyQuotedAndDockerTestLogsAreChanged() throws Exception {
        assertChangedLogs(BlockPrefix.QUOTE, "quoted");
        assertChangedLogs(BlockPrefix.DOCKER_SECONDS, "docker-build");
    }

    private static void assertChangedLogs(BlockPrefix prefix, String nameOfAffected) throws Exception {
        List<String> changed = new ArrayList<String>();
        List<String> expected = new ArrayList<String>();
        for (String directory : new String[] {"/logs", "/logs-negative", "/logs-multi"}) {
            for (Path log : logs(directory)) {
                List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
                String name = log.getFileName().toString();
                if (prefix.strip(lines) != lines) {
                    changed.add(name);
                }
                if (name.contains(nameOfAffected)) {
                    expected.add(name);
                }
            }
        }
        assertFalse(expected.isEmpty());
        assertEquals(expected, changed);
    }

    private static List<Path> logs(String directory) throws IOException, URISyntaxException {
        try (Stream<Path> files = Files.list(Paths.get(BlockPrefixTest.class.getResource(directory).toURI()))) {
            return files.sorted().toList();
        }
    }
}
