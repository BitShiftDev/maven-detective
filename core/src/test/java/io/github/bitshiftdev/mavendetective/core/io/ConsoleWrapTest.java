package io.github.bitshiftdev.mavendetective.core.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.StringReader;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class ConsoleWrapTest {

    /** Echte Meldungen von Maven 3.9.11, an 80 bis 100 Zeichen mehrfach umbrochen. */
    private static final List<String> LOG = Collections.unmodifiableList(Arrays.asList(
            "[INFO] Scanning for projects...",
            "[INFO] ------------------------------------------------------------------------",
            "[WARNING] The POM for org.apache.commons:commons-lang3:jar:3.99.0 is missing, no dependency information available",
            "[INFO] BUILD FAILURE",
            "[ERROR] Failed to execute goal on project shop-web: Could not resolve dependencies for project "
                    + "com.acme.shop:shop-web:jar:1.0-SNAPSHOT",
            "[ERROR] dependency: org.apache.commons:commons-lang3:jar:3.99.0 (compile)",
            "[ERROR]         Could not find artifact org.apache.commons:commons-lang3:jar:3.99.0 in central "
                    + "(https://repo.maven.apache.org/maven2)",
            "[ERROR] ",
            "[ERROR] To see the full stack trace of the errors, re-run Maven with the -e switch.",
            "[ERROR] For more information about the errors and possible solutions, please read the following articles:",
            "[ERROR] [Help 1] http://cwiki.apache.org/confluence/display/MAVEN/DependencyResolutionException"));

    @Test
    void linesCutAtTheConsoleWidthAreJoined() {
        List<String> wrapped = wrap(LOG, 80);

        assertNotEquals(LOG, wrapped);
        assertEquals(LOG, ConsoleWrap.undo(wrapped));
    }

    @ParameterizedTest
    @ValueSource(ints = {80, 81, 85, 90, 100})
    void everyWidthThatCutsEnoughLinesWorks(int width) {
        assertEquals(LOG, ConsoleWrap.undo(wrap(LOG, width)));
    }

    @Test
    void lineCutSeveralTimesBecomesOneLine() {
        List<String> log = new ArrayList<String>(LOG);
        log.add("[ERROR] " + repeat("abcdefghi ", 40) + "end");

        assertEquals(log, ConsoleWrap.undo(wrap(log, 80)));
    }

    @Test
    void spaceLostAtTheCutIsRestored() {
        List<String> log = new ArrayList<String>(LOG);
        log.add("[ERROR] " + repeat("x", 71) + " after the space");
        List<String> copied = withoutTrailingSpaces(wrap(log, 80));

        List<String> joined = ConsoleWrap.undo(copied);

        assertEquals(log.get(log.size() - 1), joined.get(joined.size() - 1));
    }

    @Test
    void textAroundTheLogMayBeLonger() {
        String prose = repeat("Everything worked until yesterday. ", 5);
        List<String> pasted = new ArrayList<String>();
        pasted.add(prose);
        pasted.addAll(wrap(LOG, 80));
        pasted.add("");
        pasted.add(prose);

        List<String> joined = ConsoleWrap.undo(pasted);

        assertEquals(LOG, joined.subList(1, 1 + LOG.size()));
        assertEquals(prose, joined.get(joined.size() - 1));
    }

    @Test
    void stackFramesAndIndentedDetailsStayOnTheirOwnLine() {
        List<String> log = new ArrayList<String>(LOG);
        log.add("[ERROR] " + repeat("a", 72));
        log.add("  symbol:   class Foo");
        log.add("java.lang.IllegalStateException: " + repeat("b", 47));
        log.add("\tat com.acme.App.main(App.java:3)");
        log.add(repeat("c", 80));
        log.add("Caused by: java.io.IOException: x");

        assertEquals(log, ConsoleWrap.undo(wrap(log, 80)));
    }

    @Test
    void separatorIsNotJoinedWithTheNextLine() {
        List<String> log = new ArrayList<String>(LOG);
        log.add("[INFO] " + repeat("-", 72));
        log.add("Tests are starting");

        assertEquals(log, ConsoleWrap.undo(wrap(log, 80)));
    }

    // ------------------------------------------------------------------ nicht umbrochene Logs

    @Test
    void oneLongerMavenLineMeansTheLogIsNotWrapped() {
        List<String> lines = new ArrayList<String>(wrap(LOG, 80));
        lines.add(3, "[INFO] " + repeat("a", 74));

        assertSame(lines, ConsoleWrap.undo(lines));
    }

    @Test
    void compilerErrorsOfEqualLengthAreNotWrapped() {
        List<String> lines = new ArrayList<String>();
        for (int i = 10; i < 20; i++) {
            lines.add("[ERROR] /home/dev/shop/shop-web/src/main/java/com/acme/shop/App.java:[" + i + ",9] cannot find symbol");
            lines.add("  symbol:   class Foo" + i);
        }

        assertSame(lines, ConsoleWrap.undo(lines));
    }

    @Test
    void messagesOfEqualLengthBeforeAnExceptionAreNotWrapped() {
        List<String> lines = new ArrayList<String>();
        lines.add("[INFO] Running com.acme.shop.OrderTest");
        for (int i = 0; i < 5; i++) {
            lines.add("The transaction is rolled back and tried again later on, could not store the order 471" + i);
            lines.add("java.lang.IllegalStateException: closed");
        }
        lines.add("[ERROR] Tests run: 1, Failures: 1");

        assertSame(lines, ConsoleWrap.undo(lines));
    }

    @Test
    void tableIsNotWrapped() {
        List<String> lines = new ArrayList<String>();
        lines.add("[INFO] Dependencies:");
        for (int i = 10; i < 20; i++) {
            lines.add("| artifact-" + i + repeat(" ", 80) + "|");
        }
        lines.add("[INFO] BUILD FAILURE");

        assertSame(lines, ConsoleWrap.undo(lines));
    }

    @Test
    void textWithoutMavenLevelIsNotTouched() {
        List<String> lines = Arrays.asList(repeat("a", 80), repeat("b", 80), repeat("c", 80), "d");

        assertSame(lines, ConsoleWrap.undo(lines));
    }

    /** Alle Testlogs sind normale Logs, bis auf die mit {@code wrapped} im Namen. */
    @Test
    void onlyTestLogsNamedWrappedAreChanged() throws Exception {
        List<String> changed = new ArrayList<String>();
        List<String> expected = new ArrayList<String>();
        for (String directory : new String[] {"/logs", "/logs-negative", "/logs-multi"}) {
            for (Path log : logs(directory)) {
                List<String> lines = BlockPrefix.QUOTE.strip(Files.readAllLines(log, StandardCharsets.UTF_8));
                String name = log.getFileName().toString();
                if (ConsoleWrap.undo(lines) != lines) {
                    changed.add(name);
                }
                if (name.contains("wrapped")) {
                    expected.add(name);
                }
            }
        }

        assertFalse(expected.isEmpty());
        assertEquals(expected, changed);
    }

    /** Mehr Zeilen, als eine Konsole behält: Das Log wird nicht im Speicher gesammelt. */
    @Test
    void logLongerThanTheConsoleHistoryIsReadUnchanged() throws IOException {
        List<String> lines = new ArrayList<String>(wrap(LOG, 80));
        while (lines.size() <= LogLines.MAX_CONSOLE_LINES) {
            lines.add("[INFO] x");
        }

        assertEquals(lines, read(lines));
    }

    @Test
    void wrappedLogIsReadJoined() throws IOException {
        assertEquals(LOG, read(wrap(LOG, 80)));
    }

    /** Beim Zitieren kommt das Zeichen vor jede Zeile, auch vor den Rest einer umbrochenen. */
    @Test
    void quotedWrappedLogIsReadJoined() throws IOException {
        assertEquals(LOG, read(prefixed("> ", wrap(LOG, 80))));
    }

    /** Docker schreibt die Sekunden vor die Zeile, bevor die Konsole sie umbricht. */
    @Test
    void wrappedDockerBuildIsReadJoined() throws IOException {
        assertEquals(LOG, read(wrap(prefixed("2.232 ", LOG), 90)));
    }

    private static List<String> prefixed(String prefix, List<String> lines) {
        List<String> out = new ArrayList<String>();
        for (String line : lines) {
            out.add(prefix + line);
        }
        return out;
    }

    private static List<String> read(List<String> lines) throws IOException {
        LogLines reader = new LogLines(new StringReader(String.join("\n", lines)));
        List<String> out = new ArrayList<String>();
        String line;
        while ((line = reader.next()) != null) {
            out.add(line);
        }
        return out;
    }

    /** Bricht um wie die Konsole: harter Schnitt an der Breite, ohne Rücksicht auf Wörter. */
    private static List<String> wrap(List<String> lines, int width) {
        List<String> out = new ArrayList<String>();
        for (String line : lines) {
            int start = 0;
            while (line.length() - start > width) {
                out.add(line.substring(start, start + width));
                start += width;
            }
            out.add(line.substring(start));
        }
        return out;
    }

    private static List<String> withoutTrailingSpaces(List<String> lines) {
        List<String> out = new ArrayList<String>();
        for (String line : lines) {
            out.add(line.replaceAll(" +$", ""));
        }
        return out;
    }

    private static List<Path> logs(String directory) throws IOException, URISyntaxException {
        try (Stream<Path> files = Files.list(Paths.get(ConsoleWrapTest.class.getResource(directory).toURI()))) {
            return files.sorted().toList();
        }
    }

    private static String repeat(String s, int times) {
        return String.join("", Collections.nCopies(times, s));
    }
}
