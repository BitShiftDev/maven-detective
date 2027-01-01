package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.idea.NameMatch.Quality;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** Welcher Suchtext welchen Namen trifft, wie gut und an welchen Stellen. */
class NameMatchTest {

    /** Getroffene Stellen in eckigen Klammern. */
    private static String marked(String text, String name) {
        NameMatch match = NameMatch.of(text, name);
        assertNotNull(match, text + " in " + name);
        StringBuilder out = new StringBuilder();
        int from = 0;
        for (NameMatch.Range r : match.ranges()) {
            out.append(name, from, r.start()).append('[').append(name, r.start(), r.end()).append(']');
            from = r.end();
        }
        return out.append(name.substring(from)).toString();
    }

    @ParameterizedTest
    @CsvSource({
            "test,            test,                          EXACT,        [test]",
            "TEST,            test,                          EXACT,        [test]",
            "' test ',        test,                          EXACT,        [test]",
            "test,            Test alles,                    START,        [Test] alles",
            "test-c,          test-compile,                  START,        [test-c]ompile",
            "ptr,             process-test-resources,        ABBREVIATION, [p]rocess-[t]est-[r]esources",
            "protes,          process-test-resources,        ABBREVIATION, [pro]cess-[tes]t-resources",
            "res,             process-test-resources,        ABBREVIATION, process-test-[res]ources",
            "p-t,             process-test-resources,        ABBREVIATION, [p]rocess[-t]est-resources",
            "ver:dis,         versions:display-dependency,   ABBREVIATION, [ver]sions[:dis]play-dependency",
            "ta,              Test alles,                    ABBREVIATION, [T]est [a]lles",
            "te al,           Test alles,                    ABBREVIATION, [Te]st [al]les",
            "vA,              verifyAlles,                   ABBREVIATION, [v]erify[A]lles",
            "hp,              HTMLPage,                      ABBREVIATION, [H]TML[P]age",
            "b2,              build2,                        ABBREVIATION, [b]uild[2]",
            "pile,            compile,                       INSIDE,       com[pile]",
    })
    void textFindsName(String text, String name, Quality quality, String marked) {
        NameMatch match = NameMatch.of(text, name);
        assertNotNull(match);
        assertEquals(quality, match.quality());
        assertEquals(marked, marked(text, name));
    }

    @ParameterizedTest
    @CsvSource({"x, test", "tt, test", "rtp, process-test-resources", "tests, test", "'t t', test"})
    void textDoesNotFindName(String text, String name) {
        assertNull(NameMatch.of(text, name));
    }

    @Test
    void emptyTextFindsNothing() {
        assertNull(NameMatch.of("  ", "test"));
    }

    /** Der erste Weg ist eine Sackgasse: Zum „s“ geht es nur vom zweiten „te“ aus. */
    @Test
    void wrongTurnIsTakenBack() {
        assertEquals("te-[tes]t-[x]", marked("tesx", "te-test-x"));
    }

    @Test
    void manyRepetitionsDoNotSlowDown() {
        String name = "a-".repeat(200) + "b";
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertNull(NameMatch.of("a".repeat(150) + "c", name)));
    }
}
