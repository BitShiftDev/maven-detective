package io.github.bitshiftdev.mavendetective.idea;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Dauer eines Laufs: Anzeige im Verlauf und {@code Total time:} aus Maven-Logs verschiedener Versionen. */
class RunDurationsTest {

    @BeforeEach
    void deutsch() {
        MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.GERMAN);
    }

    @AfterEach
    void zuruecksetzen() {
        MavenDetectiveBundle.useForTests(null);
    }

    @Test
    void dauerLesbar() {
        assertNull(RunDurations.format(RunDurations.UNKNOWN));
        assertEquals("< 1 s", RunDurations.format(450));
        assertEquals("42 s", RunDurations.format(42_900));
        assertEquals("3 min 07 s", RunDurations.format(187_000));
        assertEquals("1 h 02 min", RunDurations.format(3_725_000));
    }

    @Test
    void totalTimeAusMaven3() {
        assertEquals(12_345, RunDurations.totalTime("[INFO] BUILD FAILURE\n[INFO] Total time:  12.345 s\n[INFO] Finished at: x\n"));
        assertEquals(12_345, RunDurations.totalTime("[INFO] Total time:  12,345 s\r\n"), "deutsche JVM");
        assertEquals(83_000, RunDurations.totalTime("[INFO] Total time:  01:23 min\n"));
        assertEquals(3_720_000, RunDurations.totalTime("[INFO] Total time:  01:02 h\n"));
        assertEquals((26 * 60 + 2) * 60_000L, RunDurations.totalTime("[INFO] Total time:  1 d 02:02 h\n"));
        assertEquals(4_200, RunDurations.totalTime("[INFO] Total time:  4.2 s (Wall Clock)\n"), "mit -T");
    }

    @Test
    void totalTimeAusMaven30UndUnlesbares() {
        assertEquals(2_345, RunDurations.totalTime("[INFO] Total time: 2.345s"));
        assertEquals(83_456, RunDurations.totalTime("[INFO] Total time: 1:23.456s"));
        assertEquals(RunDurations.UNKNOWN, RunDurations.totalTime("[ERROR] kein Ende"));
        assertEquals(RunDurations.UNKNOWN, RunDurations.totalTime("[INFO] Total time: irgendwann"));
        assertEquals(RunDurations.UNKNOWN, RunDurations.totalTime("[INFO] Total time: 99999999999999999999999 s"));
        assertEquals(RunDurations.UNKNOWN, RunDurations.totalTime(null));
        assertEquals(5_000, RunDurations.totalTime("[INFO] Total time:  1.000 s\n[INFO] Total time:  5.000 s\n"), "letzter Lauf im Log");
    }
}
