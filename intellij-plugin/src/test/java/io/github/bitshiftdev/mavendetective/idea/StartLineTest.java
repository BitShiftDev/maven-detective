package io.github.bitshiftdev.mavendetective.idea;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StartLineTest {

    private static final List<String> GOALS = List.of("clean", "verify");

    @Test
    void knowsWhichOptionsTheProcessGot() {
        StartLine line = new StartLine("/bin/sh /opt/maven/bin/mvn -Didea.version=2026.3 --offline -T 2 --projects=a,b clean verify", GOALS);
        assertTrue(line.passes("--offline"));
        assertFalse(line.omits("--offline"));
        assertTrue(line.passes("--projects=a,b"));
        assertTrue(line.omits("--fail-at-end"));
        assertFalse(line.passes("--fail-at-end"));
        assertFalse(line.passes("--off"), "nur ganze Wörter");
    }

    @Test
    void quotesDoNotMatter() {
        StartLine line = new StartLine("java org.Launcher clean verify \"-Dname=a b\" \"-U -am\"", GOALS);
        assertTrue(line.passes("-U -am"));
        assertTrue(line.passes("-Dname=a b"));
    }

    /** Unter Windows nennt der Prozess mit {@code maven.spy.events.debug} nur die Batch-Datei. */
    @Test
    void lineWithoutTheGoalsSaysNothing() {
        for (String unknown : new String[] {null, "C:\\Temp\\mvn-idea-exec.bat"}) {
            StartLine line = new StartLine(unknown, GOALS);
            assertFalse(line.passes("--offline"));
            assertFalse(line.omits("--offline"));
        }
    }
}
