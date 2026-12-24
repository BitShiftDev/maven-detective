package io.github.bitshiftdev.mavendetective.core.env;

import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.ProfileContext;
import io.github.bitshiftdev.mavendetective.core.pom.ProjectPoms;
import io.github.bitshiftdev.mavendetective.core.testkit.TestPom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles.write;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Welche Profile ein Lauf anschaltet: jede Quelle, die Maven auswertet. */
class BuildProfilesTest {

    @TempDir
    Path tmp;
    private Path project;
    private Path home;
    private BuildSetup setup;

    @BeforeEach
    void setUp() throws IOException {
        project = tmp.resolve("project");
        home = tmp.resolve("home");
        setup = new BuildSetup("test").setMavenVersion("3.9.11").setJavaVersion("21.0.4");
        write(project.resolve("pom.xml"), TestPom.of("g", "a", "1")
                .profile("default", "<activeByDefault>true</activeByDefault>")
                .profile("name", "")
                .profile("prop", "<property><name>flavor</name><value>dev</value></property>")
                .profile("env", "<property><name>env.CI</name></property>")
                .profile("jdk", "<jdk>[17,)</jdk>")
                .profile("home", "<file><exists>${user.home}/marker</exists></file>").xml());
    }

    private List<String> active(ProfileContext context) {
        PomFile pom = new ProjectPoms(project).rootPom().model();
        List<String> ids = new ArrayList<>();
        for (PomFile.Profile p : context.select(pom, pom).getActive()) {
            ids.add(p.getId());
        }
        return ids;
    }

    private List<String> active(Host host, MavenSettings... settings) {
        return active(BuildProfiles.of(setup, List.of(settings), host));
    }

    private Host host(Map<String, String> env) {
        return new Host(home, env, PathMapper.NONE, false);
    }

    @Test
    void jdkSchaltetAnUndDefaultAus() {
        assertEquals(List.of("jdk"), active(host(Map.of())));
        setup.setJavaVersion("11.0.2");
        assertEquals(List.of("default"), active(host(Map.of())));
    }

    @Test
    void ausMavenConfigUndProfillisteDesLaufs() {
        setup.setMavenConfig("-Pname -Dflavor=dev");
        assertEquals(List.of("name", "prop", "jdk"), active(host(Map.of())));
        setup.getProfiles().addAll(List.of("!jdk", "!name"));
        assertEquals(List.of("prop"), active(host(Map.of())));
    }

    @Test
    void ausJvmConfigSchwaecherAlsDasKommando() {
        setup.setJavaVersion("11").setJvmConfig("-Xmx1g -Dflavor=dev");
        assertEquals(List.of("prop"), active(host(Map.of())));
        setup.setMavenConfig("-Dflavor=prod");
        assertEquals(List.of("default"), active(host(Map.of())));
    }

    @Test
    void ausUmgebungUndBenutzerordner() throws IOException {
        setup.setJavaVersion("11");
        write(home.resolve("marker"), "");
        assertEquals(List.of("env", "home"), active(host(Map.of("CI", "true"))));
    }

    @Test
    void umgebungsvariablenHeissenUnterWindowsGross() {
        setup.setJavaVersion("11");
        assertEquals(List.of("default"), active(host(Map.of("Ci", "true"))));
        assertEquals(List.of("env"), active(new Host(home, Map.of("Ci", "true"), PathMapper.NONE, true)));
    }

    @Test
    void ausDerSettingsXmlAbschaltbarImKommando() throws IOException {
        setup.setJavaVersion("11");
        Path file = tmp.resolve("settings.xml");
        write(file, "<settings><activeProfiles><activeProfile> name </activeProfile><activeProfile/></activeProfiles></settings>");
        MavenSettings settings = MavenSettings.read(file, Map.of(), home);
        assertEquals(List.of("name"), settings.getActiveProfiles());
        assertEquals(List.of("name"), active(host(Map.of()), settings));
        setup.setMavenConfig("-P-name");
        assertEquals(List.of("default"), active(host(Map.of()), settings));
    }

    @Test
    void terminalLiestProjektUmgebungUndSettings() throws IOException {
        write(project.resolve(".mvn/maven.config"), "-Dflavor=dev\n");
        write(home.resolve(".m2/settings.xml"), "<settings><activeProfiles><activeProfile>name</activeProfile></activeProfiles></settings>");
        assertEquals(List.of("name", "prop"), withoutJdk(active(BuildProfiles.commandLine(project, host(Map.of())))));

        write(home.resolve(".m2/settings.xml"), "<settings><kaputt");
        assertEquals(List.of("prop"), withoutJdk(active(BuildProfiles.commandLine(project, host(Map.of())))));
    }

    @Test
    void mavenArgsErstAbMaven39() throws IOException {
        Host host = host(Map.of("MAVEN_ARGS", "-Pname"));
        for (String version : List.of("3.8.8", "3.9.11")) {
            write(project.resolve(".mvn/wrapper/maven-wrapper.properties"), "distributionUrl=https://repo.maven.apache.org/maven2/"
                    + "org/apache/maven/apache-maven/" + version + "/apache-maven-" + version + "-bin.zip\n");
            write(project.resolve("mvnw"), "");
            assertEquals(version.equals("3.9.11"), active(BuildProfiles.commandLine(project, host)).contains("name"), version);
        }
    }

    /** Das JDK des Terminals hängt von der Maschine ab. */
    private static List<String> withoutJdk(List<String> ids) {
        List<String> out = new ArrayList<>(ids);
        out.remove("jdk");
        return out;
    }
}
