package io.github.bitshiftdev.mavendetective.core.env;

import io.github.bitshiftdev.mavendetective.core.io.MavenLogParser;
import io.github.bitshiftdev.mavendetective.core.model.BuildFailure;
import io.github.bitshiftdev.mavendetective.core.testkit.TestLogs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MavenBehaviorTest {

    private static final String MAVEN_4_ROOT_WARNING = "[WARNING] Unable to find the root directory. Create a .mvn "
            + "directory in the root directory or add the root=\"true\" attribute on the root project's model to identify it.";

    @ParameterizedTest
    @CsvSource({
        "3.6.3,       MAVEN_3, false, false, 0",
        "3.8.0,       MAVEN_3, false, false, 0",
        "3.8.1,       MAVEN_3, true,  false, 0",
        "3.9.11,      MAVEN_3, true,  false, 0",
        "3.10.2,      MAVEN_3, true,  false, 0",
        "3.5.4,       MAVEN_3, false, true,  0",
        "4.0.0-rc-7,  MAVEN_4, true,  false, 17",
        "4.0.0,       MAVEN_4, true,  false, 17",
        "' 4.1.0 ',   MAVEN_4, true,  false, 17",
    })
    void switchesFollowTheVersion(String version, MavenBehavior.Generation generation, boolean blocksHttp,
                                  boolean olderThanSupported, int requiredJava) {
        MavenBehavior b = MavenBehavior.of(version);

        assertEquals(generation, b.getGeneration());
        assertEquals(blocksHttp, b.blocksHttpRepositories());
        assertEquals(olderThanSupported, b.isOlderThanSupported());
        assertEquals(requiredJava, b.requiredJava());
        assertEquals(version.trim(), b.getVersion());
        assertEquals(MavenBehavior.Source.SETUP, b.getSource());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "unknown", "v3.9.11"})
    void unusableVersionIsAssumedAsReference(String version) {
        MavenBehavior b = MavenBehavior.of(version);

        assertSame(MavenBehavior.assumed(), b);
        assertTrue(b.isAssumed());
        assertNull(b.getVersion());
        assertEquals(MavenBehavior.Generation.MAVEN_3, b.getGeneration());
        assertTrue(b.blocksHttpRepositories(), "unbekannt zählt als neu");
        assertEquals(0, b.requiredJava());
        assertFalse(b.isOlderThanSupported());
    }

    @Test
    void versionFromTheBuildWinsOverTheSetup() {
        BuildFailure failure = MavenLogParser.parse(TestLogs.log("Apache Maven 4.0.0-rc-7 (abc)", MAVEN_4_ROOT_WARNING));

        MavenBehavior b = MavenBehavior.detect(failure, new BuildSetup("IDE").setMavenVersion("3.9.11"));

        assertEquals("4.0.0-rc-7", b.getVersion());
        assertEquals(MavenBehavior.Source.BUILD, b.getSource());
    }

    @Test
    void maven4MessagesOverruleASetupOfAnotherGeneration() {
        BuildFailure failure = MavenLogParser.parse(TestLogs.log(MAVEN_4_ROOT_WARNING));

        MavenBehavior b = MavenBehavior.detect(failure, new BuildSetup("IDE").setMavenVersion("3.9.11"));

        assertTrue(b.isMaven4());
        assertNull(b.getVersion());
        assertEquals(MavenBehavior.Source.BUILD_MESSAGES, b.getSource());
        assertEquals(17, b.requiredJava());
    }

    @Test
    void maven4MessagesTakeTheExactVersionFromAMatchingSetup() {
        BuildFailure failure = MavenLogParser.parse(TestLogs.log(MAVEN_4_ROOT_WARNING));

        MavenBehavior b = MavenBehavior.detect(failure, new BuildSetup("Wrapper").setMavenVersion("4.0.0-rc-7"));

        assertEquals("4.0.0-rc-7", b.getVersion());
        assertEquals(MavenBehavior.Source.SETUP, b.getSource());
    }

    @Test
    void setupIsUsedWhenTheLogSaysNothing() {
        BuildFailure failure = MavenLogParser.parse(TestLogs.log("[ERROR] Failed to execute goal x"));

        MavenBehavior b = MavenBehavior.detect(failure, new BuildSetup("Wrapper").setMavenVersion("3.8.9"));

        assertEquals(MavenBehavior.of("3.8.9"), b);
    }

    @Test
    void nothingKnownIsAssumed() {
        assertSame(MavenBehavior.assumed(), MavenBehavior.detect(null, null));
        assertSame(MavenBehavior.assumed(), MavenBehavior.detect(MavenLogParser.parse(""), new BuildSetup("IDE")));
    }

    @Test
    void environmentForABuildCarriesItsBehavior() {
        BuildFailure failure = MavenLogParser.parse(TestLogs.log("Apache Maven 3.10.2 (abc)"));

        Environment env = Environment.forBuild(failure, Paths.get("."));

        assertEquals("3.10.2", env.getMavenBehavior().getVersion());
        assertSame(MavenBehavior.assumed(), Environment.builder().build().getMavenBehavior());
    }
}
