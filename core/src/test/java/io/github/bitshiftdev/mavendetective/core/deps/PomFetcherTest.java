package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.pom.PomFile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PomFetcherTest {

    @TempDir
    Path tmp;

    @Test
    void onlyCoordinatesAreFetched() {
        assertEquals(List.of("org.a:a:1.0", "org.bom:bom:2.0", "org.p:parent:3"), PomFetcher.coordinates(List.of(
                "org.a:a:1.0",
                "org.bom:bom:2.0 (BOM für org.x:x)",
                "org.a:a:1.0",
                "Version von org.b:b in app nicht bestimmbar",
                "org.c:c (Version in org.d:d:1.0 nicht bestimmbar)",
                "org.e:e:${e.version}",
                "org.p:parent:3")));
    }

    @Test
    void fetchPomCarriesProjectRepositories() throws Exception {
        Path pom = tmp.resolve("pom.xml");
        Files.writeString(pom, """
                <project>
                  <repositories>
                    <repository><id>corp</id><url>https://repo.example.com/maven</url></repository>
                    <repository><id>tpl</id><url>${repo.url}</url></repository>
                  </repositories>
                  <profiles><profile><repositories>
                    <repository><id>corp</id><url>https://other.example.com</url></repository>
                  </repositories></profile></profiles>
                </project>
                """);
        List<String> repos = PomFetcher.repositories(List.of(pom));
        assertEquals(List.of("<repository><id>corp</id><url>https://repo.example.com/maven</url></repository>"), repos);
        String xml = PomFetcher.fetchPom(List.of("org.a:a:1.0"), repos);
        assertTrue(xml.contains("<artifactId>a</artifactId><version>1.0</version><type>pom</type>"), xml);
        assertTrue(xml.contains("https://repo.example.com/maven"), xml);
        PomFile.parse(tmp.resolve("x.xml"), xml);   // gültiges XML
    }

    @Test
    void prefersTheWrapper() throws Exception {
        assertEquals(System.getProperty("os.name").toLowerCase().contains("win") ? "mvn.cmd" : "mvn", PomFetcher.executable(tmp, null));
        if (!System.getProperty("os.name").toLowerCase().contains("win")) {
            Path mvnw = tmp.resolve("mvnw");
            Files.writeString(mvnw, "#!/bin/sh\n");
            assertTrue(mvnw.toFile().setExecutable(true));
            assertEquals(mvnw.toString(), PomFetcher.executable(tmp, null));
        }
    }

    @Test
    void ignoresCommentedRepositoriesAndXmlInVersions() throws Exception {
        Path pom = tmp.resolve("pom.xml");
        Files.writeString(pom, """
                <project>
                  <!--
                  <repositories>
                    <repository><id>old</id><url>http://old.example.com</url></repository>
                  </repositories>
                  -->
                  <repositories>
                    <repository><id>corp</id><url>https://repo.example.com/maven</url></repository>
                  </repositories>
                </project>
                """);
        assertEquals(List.of("<repository><id>corp</id><url>https://repo.example.com/maven</url></repository>"),
                PomFetcher.repositories(List.of(pom)));
        assertEquals(List.of("org.a:a:[1.0,2.0)", "org.b:b:1.0+build"), PomFetcher.coordinates(List.of(
                "org.a:a:[1.0,2.0)",
                "org.b:b:1.0+build",
                "org.evil:x:1</version><scope>system</scope><version>1",
                "org.evil:y:1&amp;")));
    }

    /** Was Maven beim Laden eines Plugins bekommt; das Skript schreibt Argumente und POM auf. */
    @Test
    void pluginComesFromItsRepositoriesWithTheSettingsOfTheUser() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isExecutable(java.nio.file.Paths.get("/bin/sh")));
        Path mvn = tmp.resolve("mvn");
        Files.writeString(mvn, "#!/bin/sh\ncd '" + tmp + "'\nprintf '%s\\n' \"$@\" > args\ncat \"$3\" > fetched.xml\n");
        assertTrue(mvn.toFile().setExecutable(true));
        PomFetcher.Maven maven = new PomFetcher.Maven(PomFetcher.LOCAL, mvn.toString()).localRepo(tmp.resolve("repo"))
                .settings(tmp.resolve("own.xml"));
        assertTrue(PomFetcher.fetchPlugin(maven, "org.demo:stamp-maven-plugin:1.0",
                java.util.Map.of("corp", "https://repo.example.com/maven?a=1&b=2"), null, 30).isOk());
        List<String> args = Files.readAllLines(tmp.resolve("args"));
        assertEquals(List.of("-s", tmp.resolve("own.xml").toString(), "-Dmaven.repo.local=" + tmp.resolve("repo"), "-U",
                "org.apache.maven.plugins:maven-dependency-plugin:3.8.1:get", "-Dartifact=org.demo:stamp-maven-plugin:1.0",
                "-Dtransitive=false"), args.subList(3, args.size()));
        PomFile.parse(tmp.resolve("x.xml"), Files.readString(tmp.resolve("fetched.xml")));   // gültiges XML
        assertEquals(List.of("<repository><id>corp</id><url>https://repo.example.com/maven?a=1&amp;b=2</url></repository>"),
                PomFetcher.repositories(List.of(tmp.resolve("fetched.xml"))));
    }

    /** Skript an Stelle von Maven, das neben der POM Ordner anlegt wie Maven 4 und danach {@code then} ausführt. */
    private PomFetcher.Maven leavingFolders(String then) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isExecutable(java.nio.file.Paths.get("/bin/sh")));
        Path mvn = tmp.resolve("mvn");
        Files.writeString(mvn, "#!/bin/sh\ncd \"$(dirname \"$3\")\"\nmkdir -p .mvn/target/project-local-repo target\n"
                + "echo x > .mvn/target/project-local-repo/x\npwd > '" + tmp.resolve("dir") + "'\n" + then + "\n");
        assertTrue(mvn.toFile().setExecutable(true));
        return new PomFetcher.Maven(PomFetcher.LOCAL, mvn.toString());
    }

    private Path usedDirectory() throws Exception {
        return java.nio.file.Paths.get(Files.readString(tmp.resolve("dir")).trim());
    }

    @Test
    void foldersOfMaven4DoNotTurnSuccessIntoAnError() throws Exception {
        PomFetcher.Maven maven = leavingFolders("");
        assertTrue(PomFetcher.fetchPlugin(maven, "org.demo:stamp-maven-plugin:1.0", java.util.Map.of(), null, 30).isOk());
        assertFalse(Files.exists(usedDirectory()));
        assertTrue(PomFetcher.fetch(maven, List.of("org.demo:a:1.0"), List.of(), null, 30).isOk());
        assertFalse(Files.exists(usedDirectory()));
    }

    @Test
    void foldersOfMaven4DoNotHideTheCancellation() throws Exception {
        PomFetcher.Maven maven = leavingFolders("exec sleep 60");
        IllegalStateException cancelled = new IllegalStateException("abgebrochen");
        assertSame(cancelled, assertThrows(IllegalStateException.class, () -> PomFetcher.fetchPlugin(maven,
                "org.demo:stamp-maven-plugin:1.0", java.util.Map.of(), () -> {
                    if (Files.exists(tmp.resolve("dir"))) {
                        throw cancelled;
                    }
                }, 30)));
        assertFalse(Files.exists(usedDirectory()));
    }

    /** Unter Windows hält manchmal noch ein Prozess eine Datei fest; hier ist es ein Ordner ohne Schreibrecht. */
    @Test
    void whatCannotBeDeletedDoesNotChangeTheResult() throws Exception {
        PomFetcher.Maven maven = leavingFolders("chmod 500 .mvn/target/project-local-repo");
        PomFetcher.Outcome outcome = PomFetcher.fetchPlugin(maven, "org.demo:stamp-maven-plugin:1.0", java.util.Map.of(), null, 30);
        assertTrue(outcome.isOk());
        Path locked = usedDirectory().resolve(".mvn/target/project-local-repo");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.exists(locked), "root darf alles löschen");
        assertFalse(Files.exists(usedDirectory().resolve("pom.xml")), "alles andere ist weg");
        assertTrue(locked.toFile().setWritable(true));
        for (Path p = locked.resolve("x"); !p.equals(usedDirectory().getParent()); p = p.getParent()) {
            Files.delete(p);
        }
    }

    /** Ausgabe von Maven 3.9.11 und 4.0.0-rc-7 für ein Plugin, das es nicht gibt. */
    @Test
    void errorsNameTheCauseInMaven3And4() {
        String cause = "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-dependency-plugin:3.8.1:get (default-cli) "
                + "on project b: Couldn't download artifact: Could not find artifact org.demo:stamp-maven-plugin:jar:9 in central";
        String more = "[ERROR] For more information about the errors and possible solutions, please read the following articles:";
        String article = "[ERROR] [Help 1] http://cwiki.apache.org/confluence/display/MAVEN/MojoExecutionException";
        assertEquals(List.of(cause), new PomFetcher.Outcome(List.of(), 1, List.of("[INFO] BUILD FAILURE", cause + " -> [Help 1]",
                "[ERROR] ", "[ERROR] To see the full stack trace of the errors, re-run Maven with the -e switch.",
                "[ERROR] Re-run Maven using the -X switch to enable full debug logging.", "[ERROR] ", more, article)).errors());
        assertEquals(List.of(cause), new PomFetcher.Outcome(List.of(), 1, List.of("[ERROR] BUILD FAILURE", cause + " -> [Help 1]",
                "[ERROR] ", "[ERROR] To see the full stack trace of the errors, re-run Maven with the '-e' switch",
                "[ERROR] Re-run Maven using the '-X' switch to enable verbose output", "[ERROR] ", more, article)).errors());
    }

    /** Review #57: Abbruch beendet auch Kindprozesse (unter Windows läuft Maven als Kind von cmd.exe). */
    @Test
    void destroyTreeEndsChildProcesses() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isExecutable(java.nio.file.Paths.get("/bin/sh")));
        Process p = new ProcessBuilder("/bin/sh", "-c", "sleep 60 & wait").start();
        long deadline = System.currentTimeMillis() + 5000;
        while (p.descendants().count() == 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        java.util.List<ProcessHandle> children = p.descendants().collect(java.util.stream.Collectors.toList());
        org.junit.jupiter.api.Assertions.assertFalse(children.isEmpty());
        PomFetcher.destroyTree(p);
        for (ProcessHandle c : children) {
            c.onExit().get(5, java.util.concurrent.TimeUnit.SECONDS);
            org.junit.jupiter.api.Assertions.assertFalse(c.isAlive());
        }
    }
}
