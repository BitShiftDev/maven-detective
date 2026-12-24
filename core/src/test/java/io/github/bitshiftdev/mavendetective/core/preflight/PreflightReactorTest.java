package io.github.bitshiftdev.mavendetective.core.preflight;

import io.github.bitshiftdev.mavendetective.core.env.BuildSetup;
import io.github.bitshiftdev.mavendetective.core.preflight.Preflight.Item;
import io.github.bitshiftdev.mavendetective.core.preflight.Preflight.Light;
import io.github.bitshiftdev.mavendetective.core.preflight.Preflight.Report;
import io.github.bitshiftdev.mavendetective.core.preflight.Preflight.Status;
import io.github.bitshiftdev.mavendetective.core.preflight.Preflight.Topic;
import io.github.bitshiftdev.mavendetective.core.testkit.TestPom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Preflight über den ganzen Reactor: viele Module, aktive Profile und das POM-Modell 4.1.0. */
class PreflightReactorTest {

    private static final String DEFAULT = "<activeByDefault>true</activeByDefault>";
    private static final String MANAGED_LIB = "<dependencyManagement><dependencies><dependency><groupId>g</groupId>"
            + "<artifactId>lib</artifactId><version>1.0</version></dependency></dependencies></dependencyManagement>";
    private static final String LIB = "<dependencies><dependency><groupId>g</groupId><artifactId>lib</artifactId>"
            + "</dependency></dependencies>";

    @TempDir
    Path tmp;
    private Path project;
    private BuildSetup setup;

    @BeforeEach
    void setUp() throws IOException {
        project = tmp.resolve("project");
        Path jdk = tmp.resolve("jdk");
        write(jdk.resolve("release"), "JAVA_VERSION=\"21.0.4\"\n");
        write(jdk.resolve("bin/java"), "");
        write(jdk.resolve("bin/javac"), "");
        write(tmp.resolve("home/.m2/repository/leer"), "");
        setup = new BuildSetup("test").setMavenVersion("3.9.11").setMavenSource("/opt/maven")
                .setJavaHome(jdk.toString()).setJavaVersion("21.0.4");
    }

    private Report run() {
        return run(Map.of());
    }

    private Report run(Map<String, String> env) {
        return Preflight.run(project, setup, new Preflight.Options().userHome(tmp.resolve("home")).env(env));
    }

    private void root(TestPom pom) throws IOException {
        write(project.resolve("pom.xml"), pom.xml());
    }

    private static TestPom app() {
        return TestPom.of("g", "app", "1.0");
    }

    private static List<Item> project(Report r) {
        List<Item> out = new ArrayList<>();
        for (Item i : r.getItems()) {
            if (i.getTopic() == Topic.PROJECT) {
                out.add(i);
            }
        }
        return out;
    }

    private static Item only(Report r, Status status) {
        List<Item> items = project(r);
        assertEquals(1, items.size(), items.toString());
        assertEquals(status, items.get(0).getStatus(), items.toString());
        return items.get(0);
    }

    // ---- viele Module

    @Test
    void kaputtesModulHinterDemFuenfhundertstenIstRot() throws IOException {
        TestPom root = TestPom.of("g", "root", "1").packaging("pom");
        for (int i = 0; i < 600; i++) {
            root.module("m" + i);
            write(project.resolve("m" + i + "/pom.xml"), i == 599 ? "<project><kaputt"
                    : TestPom.of(null, "m" + i, null).parent("g", "root", "1").xml());
        }
        root(root);
        Report r = run();
        assertEquals(Light.RED, r.getLight());
        assertTrue(only(r, Status.ERROR).getText().contains("m599"));
    }

    // ---- Profile

    @Test
    void versionAusDemManagementEinesAktivenProfils() throws IOException {
        root(app().dependency("g", "lib", null).profile("d", DEFAULT, MANAGED_LIB));
        assertEquals(Light.GREEN, run().getLight(), run().getItems().toString());
    }

    @Test
    void nichtAktivesProfilIstNurEinVerdacht() throws IOException {
        root(app().dependency("g", "lib", null).profile("d", DEFAULT, MANAGED_LIB).profile("other", ""));
        setup.setMavenConfig("-Pother");
        Item item = only(run(), Status.WARNING);
        assertTrue(item.getText().contains("g:lib") && item.getText().contains("(d)"), item.getText());
    }

    @Test
    void profilDasEtwasAnderesVerwaltetEntschuldigtNichts() throws IOException {
        root(app().dependency("g", "fremd", null).profile("aus", "", MANAGED_LIB));
        assertTrue(only(run(), Status.ERROR).getText().contains("g:fremd"));
    }

    @Test
    void dependencyOhneVersionImAktivenProfil() throws IOException {
        root(app().profile("d", "<property><name>env.CI</name></property>", LIB));
        assertEquals(Light.GREEN, run().getLight());
        Item missing = only(run(Map.of("CI", "true")), Status.ERROR);
        assertTrue(missing.getText().contains("g:lib"), missing.getText());
    }

    @Test
    void unentscheidbaresProfilMitManagementMachtNichtRot() throws IOException {
        root(app().dependency("g", "lib", null)
                .profile("version", "<property><name>maven.version</name><value>3.9.11</value></property>", MANAGED_LIB));
        assertTrue(only(run(), Status.WARNING).getText().contains("(version)"));
    }

    @Test
    void profilAusDerSettingsXml() throws IOException {
        write(tmp.resolve("home/.m2/settings.xml"), "<settings><activeProfiles><activeProfile>firma</activeProfile></activeProfiles></settings>");
        root(app().dependency("g", "lib", null).profile("firma", "", MANAGED_LIB));
        assertEquals(Light.GREEN, run().getLight(), run().getItems().toString());
    }

    @Test
    void fehlendesModulNurImAktivenProfil() throws IOException {
        root(app().packaging("pom").profile("ci", "<property><name>ci</name></property>", "<modules>\n<module>fehlt</module></modules>"));
        assertEquals(Light.GREEN, run().getLight());
        setup.setMavenConfig("-Dci");
        Item missing = only(run(), Status.ERROR);
        assertTrue(missing.getText().contains("fehlt"), missing.getText());
        assertTrue(missing.getEvidence().get(0).getLine() > 1);
    }

    // ---- Modell 4.1.0

    @ParameterizedTest
    @ValueSource(strings = {
        "<project><modelVersion>4.1.0</modelVersion><groupId>g</groupId><artifactId>a</artifactId><version>1</version></project>",
        "<project xmlns=\"http://maven.apache.org/POM/4.1.0\"><groupId>g</groupId><artifactId>a</artifactId><version>1</version></project>",
        "<project><modelVersion>4.0.0</modelVersion><groupId>g</groupId><artifactId>a</artifactId><version>1</version>"
                + "<packaging>pom</packaging><subprojects></subprojects><subprojects><subproject>m</subproject></subprojects></project>",
    })
    void maven3KannDasModellNichtLesen(String pom) throws IOException {
        write(project.resolve("pom.xml"), pom);
        write(project.resolve("m/pom.xml"), TestPom.of("g", "m", "1").xml());
        Item item = only(run(), Status.ERROR);
        assertTrue(item.getText().contains("3.9.11"), item.getText());
        assertEquals(project.resolve("pom.xml").toString(), item.getEvidence().get(0).getFile());

        setup.setMavenVersion("4.0.0-rc-7");
        assertEquals(Status.OK, only(run(), Status.OK).getStatus());
    }

    @Test
    void ohneMavenVersionNurEineWarnung() throws IOException {
        write(project.resolve("pom.xml"), "<project><modelVersion>4.1.0</modelVersion><groupId>g</groupId><artifactId>a</artifactId>"
                + "<version>1</version></project>");
        setup.setMavenVersion(null);
        only(run(), Status.WARNING);
    }

    @Test
    void maven4ErgaenztParentUndVersionenAusDemReactor() throws IOException {
        setup.setMavenVersion("4.0.0-rc-7");
        write(project.resolve("pom.xml"), "<project><modelVersion>4.1.0</modelVersion><groupId>g</groupId><artifactId>root</artifactId>"
                + "<version>1</version><packaging>pom</packaging></project>");
        write(project.resolve("core/pom.xml"), "<project><modelVersion>4.1.0</modelVersion><parent/><artifactId>core</artifactId></project>");
        write(project.resolve("app/pom.xml"), "<project><modelVersion>4.1.0</modelVersion><parent/><artifactId>app</artifactId>"
                + "<dependencies><dependency><groupId>g</groupId><artifactId>core</artifactId></dependency>"
                + "<dependency><artifactId>core</artifactId><type>test-jar</type></dependency></dependencies></project>");
        Item ok = only(run(), Status.OK);
        assertTrue(ok.getText().startsWith("3 POMs"), ok.getText());

        write(project.resolve("app/pom.xml"), "<project><modelVersion>4.1.0</modelVersion><parent/><artifactId>app</artifactId>"
                + "<dependencies><dependency><groupId>g</groupId><artifactId>fremd</artifactId></dependency></dependencies></project>");
        assertTrue(only(run(), Status.ERROR).getText().contains("g:fremd"));
    }
}
