package io.github.bitshiftdev.mavendetective.core.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code evaluate} (Gate 1): Trefferquote über einem Verzeichnis mit Logs und {@code labels.properties}. */
class EvaluateCommandTest {

    @TempDir
    Path tmp;

    private static String[] run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), new ByteArrayInputStream(new byte[0]));
        return new String[] {String.valueOf(code), out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8)};
    }

    /** Verzeichnis mit den Logs; eigene Kataloge liegen daneben in {@link #tmp}. */
    private Path logs;

    private void copyLog(String name, String as) throws Exception {
        Files.copy(log(name), logs.resolve(as));
    }

    private static Path log(String name) throws URISyntaxException {
        return Paths.get(EvaluateCommandTest.class.getResource("/logs/" + name).toURI());
    }

    private void corpus() throws Exception {
        logs = Files.createDirectory(tmp.resolve("logs"));
        copyLog("corrupt-jar__zip-end-header.log", "a.log");
        copyLog("test-failures__assertion.log", "b.log");
        Files.write(logs.resolve("c.log"), "[ERROR] Something nobody has ever seen before\n".getBytes(StandardCharsets.UTF_8));
        copyLog("plugin-missing__unknown-lifecycle-phase.log", "d.txt");
        Files.write(logs.resolve("README.md"), "keine Logdatei".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void labelsGiveTheHitRate() throws Exception {
        corpus();
        // a richtig, b falsch (ist test-failures), c richtig als unbekannt; d ohne Label
        Files.write(logs.resolve("labels.properties"), "a.log=corrupt-jar\nb.log = corrupt-jar\nc.log=unknown\n"
                .getBytes(StandardCharsets.UTF_8));
        String[] r = run("evaluate", logs.toString());
        assertEquals("0", r[0], r[2]);
        assertTrue(r[1].contains("Logs: 4, eingeordnet: 3 (75 %)"), r[1]);
        assertTrue(r[1].contains("Mit Label: 3, richtig: 2 (67 %)"), r[1]);
        assertTrue(r[1].contains("✗ corrupt-jar"), "falsches Label wird markiert: " + r[1]);
        assertFalse(r[1].contains("README.md"), r[1]);
    }

    @Test
    void wrongAndUnknownAreCountedSeparately() throws Exception {
        corpus();
        Files.write(logs.resolve("labels.properties"), "a.log=corrupt-jar\nb.log=corrupt-jar\nc.log=disk-full\n"
                .getBytes(StandardCharsets.UTF_8));
        String[] r = run("evaluate", logs.toString());
        assertEquals("0", r[0], r[2]);
        assertTrue(r[1].contains("Mit Label: 3, richtig: 1 (33 %), falsch: 1 (33 %), unbekannt: 1 (33 %)"), r[1]);
        assertTrue(line(r[1], "b.log").endsWith("✗ corrupt-jar"), r[1]);
        assertTrue(line(r[1], "c.log").endsWith("? disk-full"), r[1]);
    }

    @Test
    void logWithoutAnyErrorCountsAsUnknown() throws Exception {
        logs = Files.createDirectory(tmp.resolve("logs"));
        Files.write(logs.resolve("green.log"), "[INFO] BUILD SUCCESS\n".getBytes(StandardCharsets.UTF_8));
        Files.write(logs.resolve("labels.properties"), "green.log=disk-full\n".getBytes(StandardCharsets.UTF_8));
        String[] r = run("evaluate", logs.toString());
        assertTrue(r[1].contains("richtig: 0 (0 %), falsch: 0 (0 %), unbekannt: 1 (100 %)"), r[1]);
    }

    @Test
    void labelNoneIsNeverAHit() throws Exception {
        corpus();
        // a bekommt eine (also falsche) Ursache, c bleibt unbekannt; beides zählt als nicht getroffen
        Files.write(logs.resolve("labels.properties"), "a.log=none\nc.log=none\n".getBytes(StandardCharsets.UTF_8));
        String[] r = run("evaluate", logs.toString());
        assertTrue(r[1].contains("Mit Label: 2, richtig: 0 (0 %), falsch: 1 (50 %), unbekannt: 1 (50 %)"), r[1]);
        assertTrue(line(r[1], "a.log").endsWith("✗ none"), r[1]);
        assertTrue(line(r[1], "c.log").endsWith("? none"), r[1]);
    }

    @Test
    void labelNoneIsNoHitEvenIfAnOwnRuleHasThatId() throws Exception {
        corpus();
        Path extra = tmp.resolve("extra.yaml");
        Files.write(extra, ("version: 1\nrules:\n  - id: none\n    number: 20\n    category: Rätsel\n"
                + "    priority: 50\n    patterns:\n      - 'nobody has ever seen'\n").getBytes(StandardCharsets.UTF_8));
        Files.write(logs.resolve("labels.properties"), "c.log=none\n".getBytes(StandardCharsets.UTF_8));
        String[] r = run("evaluate", logs.toString(), "--catalog", extra.toString());
        assertEquals("0", r[0], r[2]);
        assertTrue(r[1].contains("Mit Label: 1, richtig: 0 (0 %), falsch: 1 (100 %)"), r[1]);
    }

    @Test
    void rangeOfTheTrueHitRateIsPrinted() throws Exception {
        logs = Files.createDirectory(tmp.resolve("logs"));
        StringBuilder labels = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            copyLog("corrupt-jar__zip-end-header.log", i + ".log");
            labels.append(i).append(".log=").append(i < 28 ? "corrupt-jar" : "none").append('\n');
        }
        Files.write(logs.resolve("labels.properties"), labels.toString().getBytes(StandardCharsets.UTF_8));
        String[] r = run("evaluate", logs.toString());
        assertTrue(r[1].contains("richtig: 28 (93 %)"), r[1]);
        assertTrue(r[1].contains("zwischen 79 % und 98 %"), r[1]);
    }

    @Test
    void rangeStaysWithinZeroAndHundredPercent() throws Exception {
        corpus();
        Files.write(logs.resolve("labels.properties"), "a.log=corrupt-jar\n".getBytes(StandardCharsets.UTF_8));
        String[] allRight = run("evaluate", logs.toString());
        assertTrue(allRight[1].contains("zwischen 21 % und 100 %"), allRight[1]);
        Files.write(logs.resolve("labels.properties"), "a.log=none\n".getBytes(StandardCharsets.UTF_8));
        String[] allMissed = run("evaluate", logs.toString());
        assertTrue(allMissed[1].contains("zwischen 0 % und 79 %"), allMissed[1]);
    }

    /** Zeile der Tabelle zu einer Logdatei. */
    private static String line(String out, String file) {
        for (String line : out.split("\\R")) {
            if (line.startsWith(file + " ")) {
                return line;
            }
        }
        throw new AssertionError(file + " fehlt in: " + out);
    }

    @Test
    void withoutLabelsOnlyTheDistributionIsShown() throws Exception {
        corpus();
        String[] r = run("evaluate", logs.toString());
        assertEquals("0", r[0], r[2]);
        assertFalse(r[1].contains("Mit Label"), r[1]);
        assertTrue(r[1].contains("labels.properties"), "Tipp: " + r[1]);
        assertTrue(r[1].contains("Verteilung: {corrupt-jar=1, plugin-missing=1, test-failures=1, unknown=1}"), r[1]);
    }

    @Test
    void ownCatalogChangesTheClassification() throws Exception {
        corpus();
        Path extra = tmp.resolve("extra.yaml");
        Files.write(extra, ("version: 1\nrules:\n  - id: acme-mystery\n    number: 20\n    category: Rätsel\n"
                + "    priority: 50\n    patterns:\n      - 'nobody has ever seen'\n").getBytes(StandardCharsets.UTF_8));
        Files.write(logs.resolve("labels.properties"), "c.log=acme-mystery\n".getBytes(StandardCharsets.UTF_8));
        String[] r = run("evaluate", logs.toString(), "--catalog", extra.toString());
        assertEquals("0", r[0], r[2]);
        assertTrue(r[1].contains("Mit Label: 1, richtig: 1 (100 %)"), r[1]);
    }

    @Test
    void brokenOwnCatalogEndsWithExitCodeThree() throws Exception {
        corpus();
        Path extra = Files.write(tmp.resolve("broken.yaml"),
                "version: 1\nrules:\n  - id: Bad Id\n".getBytes(StandardCharsets.UTF_8));
        String[] r = run("evaluate", logs.toString(), "--catalog", extra.toString());
        assertEquals("3", r[0], r[1]);
        assertTrue(r[2].contains("Bad Id"), r[2]);
    }
}
