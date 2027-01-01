package io.github.bitshiftdev.mavendetective.idea;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Befehl eines Laufs, wie ihn Verlauf und Karte zeigen. */
class RunCommandTest {

    @Test
    void befehlWieImTerminal() {
        Map<String, Boolean> profiles = new LinkedHashMap<>();
        profiles.put("ci", true);
        profiles.put("slow", false);
        String c = new RunCommand("mvn")
                .args(List.of("clean", "verify"))
                .raw("  -pl app -am ")
                .profiles(profiles)
                .property("skipITs", "true")
                .property("name", "zwei Wörter")
                .option(true, "-o", "--offline")
                .option(false, "-U", "--update-snapshots")
                .raw("")
                .toString();
        assertEquals("mvn clean verify -pl app -am -Pci,!slow -DskipITs=true \"-Dname=zwei Wörter\" -o", c);
    }

    @Test
    void optionIsNotRepeatedInEitherForm() {
        assertEquals("mvn verify -o --update-snapshots -e", new RunCommand("mvn").args(List.of("verify", "-o")).raw("--update-snapshots -e")
                .option(true, "-o", "--offline").option(true, "-U", "--update-snapshots").option(true, "-e", "--errors").toString());
    }

    @Test
    void leereTeileFallenWeg() {
        assertEquals("mvnw", new RunCommand("mvnw").args(null).args(Arrays.asList(" ", null)).raw(null)
                .profiles(Map.of()).property(" ", "x").toString());
        assertEquals("mvn -Dflag", new RunCommand("mvn").property("flag", null).toString());
        assertEquals("\"\\\"a\\\"\"", RunCommand.quote("\"a\""));
    }

    /** Der Befehl steht im Verlauf und auf der Karte, auch in Screenshots. */
    @Test
    void secretPropertiesAreMasked() {
        assertEquals("mvn deploy \"-Dgpg.passphrase=***\" -Dnexus.token=*** -Drevision=1.0", new RunCommand("mvn").args(List.of("deploy"))
                .property("gpg.passphrase", "drei \"geheime\" Worte").raw("-Dnexus.token=abc").property("revision", "1.0").toString());
    }
}
