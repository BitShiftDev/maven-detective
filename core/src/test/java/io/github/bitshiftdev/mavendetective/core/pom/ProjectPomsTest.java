package io.github.bitshiftdev.mavendetective.core.pom;

import io.github.bitshiftdev.mavendetective.core.testkit.TestPom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Die Suche nach den Modulen: über {@code <modules>}, Ordner nur, wo es keine lesbare POM zum Verfolgen gibt. */
class ProjectPomsTest {

    private static final String DEFAULT = "<activeByDefault>true</activeByDefault>";

    @TempDir
    Path tmp;

    private void aggregator(String dir, String... modules) throws IOException {
        TestPom pom = TestPom.of("g", dir.isEmpty() ? "root" : dir.replace('/', '-'), "1").packaging("pom");
        for (String m : modules) {
            pom.module(m);
        }
        write(tmp.resolve(dir).resolve("pom.xml"), pom.xml());
    }

    private void jar(String dir) throws IOException {
        write(tmp.resolve(dir).resolve("pom.xml"), TestPom.of("g", dir.replace('/', '-'), "1").xml());
    }

    private void raw(String dir, String body) throws IOException {
        write(tmp.resolve(dir).resolve("pom.xml"), "<project>" + body + "</project>");
    }

    /** Ordner der POMs relativ zur Wurzel, die Wurzel als {@code .}. */
    private List<String> dirs(List<ProjectPoms.Pom> poms) {
        List<String> out = new ArrayList<>();
        for (ProjectPoms.Pom p : poms) {
            String rel = tmp.relativize(p.file.getParent()).toString().replace('\\', '/');
            out.add(rel.isEmpty() ? "." : rel);
        }
        return out;
    }

    private List<String> all() {
        return dirs(new ProjectPoms(tmp).all());
    }

    private List<String> reactor() {
        return dirs(new ProjectPoms(tmp).reactor(ProfileContext.UNKNOWN));
    }

    @Test
    void findetModuleGleichWieIhrOrdnerHeisst() throws IOException {
        aggregator("", "build/lib", "out", "src", "target", "node_modules/x", ".hidden");
        for (String dir : List.of("build/lib", "out", "src", "target", "node_modules/x", ".hidden")) {
            jar(dir);
        }
        assertEquals(List.of(".", "build/lib", "out", "src", "target", "node_modules/x", ".hidden"), all());
        assertNotNull(new ProjectPoms(tmp).find("g", "build-lib"));
    }

    @Test
    void folgtVerschachteltenModulenInDokumentreihenfolge() throws IOException {
        aggregator("", "b", "a/pom.xml", "../neben");
        aggregator("b", "b2", "b1");
        jar("b/b2");
        jar("b/b1");
        jar("a");
        try {
            jar("../neben");
            assertEquals(List.of(".", "b", "b/b2", "b/b1", "a", "../neben"), all());
        } finally {
            Files.deleteIfExists(tmp.resolve("../neben/pom.xml"));
            Files.deleteIfExists(tmp.resolve("../neben"));
        }
    }

    @Test
    void ordnerOhneModuleintragGehoertNichtDazu() throws IOException {
        aggregator("", "a");
        jar("a");
        jar("beispiel");
        assertEquals(List.of(".", "a"), all());
        assertNull(new ProjectPoms(tmp).find("g", "beispiel"));
    }

    @Test
    void moduleImKreisEndenDieSuche() throws IOException {
        aggregator("", "a", "a", ".");
        aggregator("a", "..", "../a");
        assertEquals(List.of(".", "a"), all());
    }

    @Test
    void sechshundertModuleWerdenAlleGelesen() throws IOException {
        TestPom root = TestPom.of("g", "root", "1").packaging("pom");
        for (int i = 0; i < 600; i++) {
            root.module("m" + i);
            jar("m" + i);
        }
        write(tmp.resolve("pom.xml"), root.xml());
        ProjectPoms poms = new ProjectPoms(tmp);
        assertEquals(601, poms.all().size());
        assertNotNull(poms.find("g", "m599"));
        assertFalse(poms.isTruncated());
    }

    @Test
    void abgeschnitteneSucheIstKenntlich() throws IOException {
        TestPom root = TestPom.of("g", "root", "1").packaging("pom");
        for (int i = 0; i < 5; i++) {
            root.module("m" + i);
            jar("m" + i);
        }
        write(tmp.resolve("pom.xml"), root.xml());
        ProjectPoms poms = new ProjectPoms(tmp).limit(4);
        assertEquals(4, poms.all().size());
        assertTrue(poms.isTruncated());
        ProjectPoms exact = new ProjectPoms(tmp).limit(6);
        assertEquals(6, exact.all().size());
        assertFalse(exact.isTruncated(), "genau so viele wie erlaubt");
    }

    @Test
    void moduleAusProfilenJeNachLauf() throws IOException {
        write(tmp.resolve("pom.xml"), TestPom.of("g", "root", "1").packaging("pom").module("a")
                .profile("d", DEFAULT, "<modules><module>b</module></modules>")
                .profile("extra", "", "<modules><module>c</module></modules>").xml());
        jar("a");
        jar("b");
        jar("c");
        assertEquals(List.of(".", "a", "b", "c"), all(), "das Projekt: aus allen Profilen");
        assertEquals(List.of(".", "a", "b"), reactor());
        ProfileContext extra = ProfileContext.builder().explicit(List.of("extra"), List.of()).build();
        assertEquals(List.of(".", "a", "c"), dirs(new ProjectPoms(tmp).reactor(extra)));
    }

    @Test
    void ausdruckImModulpfad() throws IOException {
        write(tmp.resolve("pom.xml"), TestPom.of("g", "root", "1").packaging("pom").property("dir", "a")
                .module("${dir}").module("${unbekannt}/x").module("\\\\host\\share").xml());
        jar("a");
        assertEquals(List.of(".", "a"), all());
    }

    // ---- Ordner-Suche als Ersatz

    @Test
    void ohneWurzelPomZaehlenDieOrdner() throws IOException {
        jar("a");
        jar("b/c");
        jar("target/x");
        assertEquals(List.of("a", "b/c"), all());
        assertTrue(reactor().isEmpty());
    }

    @Test
    void unterEinerKaputtenPomZaehlenDieOrdner() throws IOException {
        aggregator("", "a", "b");
        write(tmp.resolve("a/pom.xml"), "<project><kaputt");
        jar("a/a1");
        jar("b");
        jar("b/beispiel");
        List<ProjectPoms.Pom> poms = new ProjectPoms(tmp).all();
        assertEquals(List.of(".", "a", "b", "a/a1"), dirs(poms));
        assertFalse(poms.get(1).isParseable());
        assertNull(poms.get(1).model());
        assertEquals(List.of(".", "a", "b"), reactor());
    }

    // ---- Modell 4.1.0

    @Test
    void subprojectsSchlagenModules() throws IOException {
        raw("", "<modelVersion>4.1.0</modelVersion><groupId>g</groupId><artifactId>root</artifactId><version>1</version>"
                + "<packaging>pom</packaging><modules><module>a</module></modules>"
                + "<subprojects><subproject>b</subproject></subprojects>");
        jar("a");
        jar("b");
        assertEquals(List.of(".", "b"), all());
    }

    @Test
    void ohneListeZaehlenAbModell410DieUnterordner() throws IOException {
        String gav = "<groupId>g</groupId><artifactId>root</artifactId><version>1</version><packaging>pom</packaging>";
        jar("b");
        jar("a");
        jar("tief/unten");
        raw("", "<modelVersion>4.1.0</modelVersion>" + gav);
        assertEquals(List.of(".", "a", "b"), all());
        raw("", "<modelVersion>4.0.0</modelVersion>" + gav);
        assertEquals(List.of("."), all());
    }

    @Test
    void leererParentKommtAusDemOrdnerDarueber() throws IOException {
        raw("", "<modelVersion>4.1.0</modelVersion><groupId>g</groupId><artifactId>root</artifactId><version>7</version>"
                + "<packaging>pom</packaging><subprojects><subproject>a</subproject></subprojects>");
        raw("a", "<modelVersion>4.1.0</modelVersion><parent/><artifactId>a</artifactId><packaging>pom</packaging>"
                + "<subprojects><subproject>x</subproject></subprojects>");
        raw("a/x", "<modelVersion>4.1.0</modelVersion><parent/><artifactId>x</artifactId>");
        PomFile x = new ProjectPoms(tmp).find("g", "x").model();
        assertEquals("g:a:7", x.parentGav());
        assertEquals("g:x:7", x.gav());
    }

    @Test
    void parentImKreisBleibtUnvollstaendig() throws IOException {
        raw("a", "<modelVersion>4.1.0</modelVersion><parent><relativePath>../b</relativePath></parent><artifactId>a</artifactId>");
        raw("b", "<modelVersion>4.1.0</modelVersion><parent><relativePath>../a</relativePath></parent><artifactId>b</artifactId>");
        ProjectPoms.Pom a = new ProjectPoms(tmp).read(tmp.resolve("a/pom.xml"));
        assertEquals("a", a.model().getArtifactId());
        assertNull(a.model().getVersion());
    }

    @Test
    void modellversionAusDemNamensraum() throws IOException {
        write(tmp.resolve("pom.xml"), "<project xmlns=\"http://maven.apache.org/POM/4.1.0\">\n<artifactId>a</artifactId></project>");
        PomFile a = new ProjectPoms(tmp).rootPom().model();
        assertEquals("4.1.0", a.getModelVersion());
        assertTrue(a.needsMaven4());
        assertEquals(1, a.getMaven4Line());
    }
}
