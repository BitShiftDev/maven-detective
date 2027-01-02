package io.github.bitshiftdev.mavendetective.idea;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Aus getipptem oder kopiertem Text werden Argumente. */
class TypedCommandTest {

    private static List<String> arguments(String text) {
        return TypedCommand.of(text).arguments();
    }

    @ParameterizedTest
    @ValueSource(strings = {"mvn", "mvnw", "./mvnw", "mvn.cmd", "mvnw.cmd", ".\\mvnw.cmd"})
    void leadingMavenIsDropped(String maven) {
        assertEquals("clean install", TypedCommand.of(maven + "  clean   install ").text());
        assertTrue(TypedCommand.of(maven).isEmpty());
        assertEquals(List.of("clean", "mvn"), arguments("clean mvn"));
    }

    @Test
    void onlyAWholeWordIsMaven() {
        assertEquals(List.of("mvnd", "clean"), arguments("mvnd clean"));
    }

    @Test
    void linesAreJoined() {
        assertEquals("clean install -DskipTests", TypedCommand.of("mvn clean \\\n    install \\\r\n  -DskipTests\n").text());
        assertEquals("clean install", TypedCommand.of("clean\ninstall").text());
        assertEquals("clean install", TypedCommand.of("clean\\\ninstall").text());
        assertEquals("clean install", TypedCommand.of("clean \\    install \\").text());
        assertEquals("-f C:\\shop\\", TypedCommand.oneLine("-f C:\\shop\\"));
    }

    @Test
    void quotesGroupLikeInAShell() {
        assertEquals(List.of("test", "-Dname=a b", "-P", "!dev", "-Dx=a b", "-Dq=\"y\"", "-Df=C:\\a\\b"),
                arguments("test \"-Dname=a b\" -P '!dev' -Dx='a b' -Dq=\\\"y\\\" -Df=C:\\a\\b"));
        assertEquals("test \"-Dname=a b\" '-Dy=\"'", TypedCommand.of(" test   \"-Dname=a b\"  '-Dy=\"'").text());
    }

    @Test
    void openQuoteIsReported() {
        assertTrue(TypedCommand.of("test -Dname=\"a b").open());
        assertTrue(TypedCommand.of("test -Dname='a \"b\"").open());
        assertFalse(TypedCommand.of("test -Dname=\"a b\"").open());
    }

    @ParameterizedTest
    @ValueSource(strings = {"deploy -Dpassword=hunter2", "deploy \"-Dpassword=hunter2 b\"", "deploy -Dpassword=\"hunter2 b\"",
            "deploy '-Dpassword=hunter2 b'", "deploy -Dpassword=x\"y hunter2\"", "deploy -D password=hunter2", "-ep hunter2",
            "--encrypt-master-password hunter2", "--encrypt-password=hunter2", "deploy -Drepo=https://me:hunter2@host/x", "deploy --define=api.token=hunter2",
            "validate -D password=hun,hunter2", "validate --define=password=hun,hunter2", "validate --define password=hun;hunter2",
            "validate \"--define=password=hun hunter2\"", "validate -D 'password=hun hunter2'", "validate -Dpassword=hun,hunter2", "validate -define=password=hun,hunter2"})
    void secretsAreNeverShown(String text) {
        TypedCommand command = TypedCommand.of(text);
        assertTrue(command.hasSecret());
        assertFalse(command.shown().contains("hunter2"), command.shown());
        assertTrue(command.text().contains("hunter2"));
        assertFalse(new RunCommand("mvn").args(command.arguments()).toString().contains("hunter2"));
    }

    @Test
    void ordinaryCommandIsShownAsTyped() {
        TypedCommand command = TypedCommand.of("verify  -Dname=\"a b\" -Dpassword=${env.PW}");
        assertFalse(command.hasSecret());
        assertEquals("verify -Dname=\"a b\" -Dpassword=${env.PW}", command.shown());
    }
}
