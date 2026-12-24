package io.github.bitshiftdev.mavendetective.core.report;

import io.github.bitshiftdev.mavendetective.core.diagnosis.Confidence;
import io.github.bitshiftdev.mavendetective.core.diagnosis.Diagnosis;
import io.github.bitshiftdev.mavendetective.core.diagnosis.Evidence;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.io.Json;
import io.github.bitshiftdev.mavendetective.core.model.BuildFailure;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** JSON und SARIF: Aufbau, Pfade relativ zum Repository und keine Zugangsdaten. */
class MachineReportsTest {

    /** Repository {@code shop} mit dem Maven-Projekt in {@code backend}. */
    @TempDir
    Path repo;
    private Path project;

    @BeforeEach
    void createRepository() throws IOException {
        Files.createDirectories(repo.resolve(".git"));
        project = Files.createDirectories(repo.resolve("backend"));
        file("backend/pom.xml");
        file("backend/api/pom.xml");
        file("backend/api/src/main/java/com/acme/Price Tag#1.java");
    }

    private void file(String relative) throws IOException {
        Path p = repo.resolve(relative);
        Files.createDirectories(p.getParent());
        Files.write(p, new byte[] {'x'});
    }

    private static Diagnosis diagnosis(String id, String cause, Evidence evidence, FixAction... fixes) {
        return new Diagnosis(id, 18, "Kategorie", cause, Confidence.CERTAIN, Collections.singletonList(evidence), Arrays.asList(fixes));
    }

    private static BuildFailure failed() {
        BuildFailure f = new BuildFailure(BuildFailure.Source.LOG);
        f.setReportsFailure(true);
        return f;
    }

    private static Map<?, ?> map(Object o) {
        return (Map<?, ?>) o;
    }

    private static List<?> list(Object o) {
        return (List<?>) o;
    }

    private static Map<?, ?> run(String sarif) {
        return map(list(map(Json.parse(sarif)).get("runs")).get(0));
    }

    /** Datei und Zeile des ersten Ergebnisses, z. B. {@code api/pom.xml:3}. */
    private String location(Evidence evidence) {
        Map<?, ?> result = map(list(run(MachineReports.sarif(
                Collections.singletonList(diagnosis("x", "Ursache", evidence)), project)).get("results")).get(0));
        Map<?, ?> physical = map(map(list(result.get("locations")).get(0)).get("physicalLocation"));
        return map(physical.get("artifactLocation")).get("uri") + ":" + map(physical.get("region")).get("startLine");
    }

    // ---------------------------------------------------------------- JSON

    @Test
    void jsonCarriesTheWholeCard() {
        Diagnosis d = diagnosis("compile-error", "Der Code kompiliert nicht.", Evidence.file("Fehlerstelle", "/w/A.java", 3),
                FixAction.of(FixAction.OPEN_FILE, "Öffnen", "file", "/w/A.java", "line", "3"));
        BuildFailure failure = failed();
        failure.getSession().setMavenVersion("3.9.11");
        Map<?, ?> root = map(Json.parse(MachineReports.json(Collections.singletonList(d), failure, null)));
        assertEquals(1L, root.get("formatVersion"));
        assertEquals(true, root.get("failed"));
        assertEquals("3.9.11", map(root.get("environment")).get("maven"));
        Map<?, ?> out = map(list(root.get("diagnoses")).get(0));
        assertEquals("compile-error", out.get("ruleId"));
        assertEquals("certain", out.get("confidence"));
        assertEquals("Der Code kompiliert nicht.", out.get("cause"));
        Map<?, ?> evidence = map(list(out.get("evidence")).get(0));
        assertEquals("file", evidence.get("kind"));
        assertEquals("/w/A.java", evidence.get("file"));
        assertEquals(3L, evidence.get("line"));
        Map<?, ?> fix = map(list(out.get("fixes")).get(0));
        assertEquals(FixAction.OPEN_FILE, fix.get("type"));
        assertEquals("3", map(fix.get("params")).get("line"));
    }

    @Test
    void jsonOfAGreenBuildHasNoDiagnoses() {
        Map<?, ?> root = map(Json.parse(MachineReports.json(Collections.<Diagnosis>emptyList(),
                new BuildFailure(BuildFailure.Source.LOG), null)));
        assertEquals(false, root.get("failed"));
        assertTrue(list(root.get("diagnoses")).isEmpty());
        assertFalse(root.containsKey("sinceLastGreenBuild"));
    }

    @Test
    void noReportContainsCredentials() {
        Diagnosis d = diagnosis("x", "Repository https://ci:geheim123@nexus.example.com/ antwortet nicht",
                Evidence.log("-Dgpg.passphrase=geheim123"),
                FixAction.of(FixAction.REPLACE_URL, "Adresse ändern", "url", "https://ci:geheim123@nexus.example.com/"));
        List<Diagnosis> all = Collections.singletonList(d);
        assertFalse(MachineReports.json(all, failed(), null).contains("geheim123"));
        assertFalse(MachineReports.sarif(all, project).contains("geheim123"));
    }

    // ---------------------------------------------------------------- SARIF

    @Test
    void sarifHasOneResultPerDiagnosisAndTheMostLikelyIsTheError() {
        Diagnosis first = diagnosis("compile-error", "Ursache A", Evidence.log("x"),
                FixAction.of(FixAction.OPEN_FILE, "Öffnen", "file", "/w/A.java"), FixAction.of(FixAction.MANUAL, "Stelle korrigieren"));
        Diagnosis second = diagnosis("test-failures", "Ursache B", Evidence.log("y"));
        String sarif = MachineReports.sarif(Arrays.asList(first, second), project);
        assertEquals("2.1.0", map(Json.parse(sarif)).get("version"));
        List<?> results = list(run(sarif).get("results"));
        assertEquals("error", map(results.get(0)).get("level"));
        assertEquals("warning", map(results.get(1)).get("level"));
        assertEquals("Ursache A\n\nBehebung: Stelle korrigieren", map(map(results.get(0)).get("message")).get("text"));
        List<?> rules = list(map(map(run(sarif).get("tool")).get("driver")).get("rules"));
        for (int i = 0; i < results.size(); i++) {
            Map<?, ?> result = map(results.get(i));
            assertEquals(result.get("ruleId"), map(rules.get(((Long) result.get("ruleIndex")).intValue())).get("id"));
        }
    }

    @Test
    void sarifOfAGreenBuildHasNoResults() {
        assertTrue(list(run(MachineReports.sarif(Collections.<Diagnosis>emptyList(), project)).get("results")).isEmpty());
    }

    @Test
    void sarifPathsAreRelativeToTheRepository() {
        assertEquals("backend/api/pom.xml:3", location(Evidence.file("x", project.resolve("api/pom.xml").toString(), 3)));
        assertEquals("backend/api/src/main/java/com/acme/Price%20Tag%231.java:1",
                location(Evidence.file("x", project.resolve("api/src/main/java/com/acme/Price Tag#1.java").toString(), 0)));
    }

    /** Log aus der CI, ausgewertet auf dem eigenen Rechner. */
    @ParameterizedTest
    @CsvSource({
            "/home/runner/work/shop/shop/backend/api/pom.xml, backend/api/pom.xml:7",
            "C:\\agent\\work\\backend\\api\\pom.xml, backend/api/pom.xml:7",
            "/builds/other/api/pom.xml, backend/api/pom.xml:7",
            // gehören nicht zum Projekt oder sollen gar nicht erst angefasst werden
            "/home/dev/.m2/settings.xml, backend/pom.xml:1",
            "/home/dev/.m2/repository/org/acme/lib/1.0/pom.xml, backend/pom.xml:1",
            "/w/missing/Gone.java, backend/pom.xml:1",
            "/w/../../../../etc/hostname, backend/pom.xml:1",
    })
    void sarifFindsFilesOfAnotherMachine(String file, String expected) {
        assertEquals(expected, location(Evidence.file("x", file, 7)));
    }

    @Test
    void sarifWithoutProjectPointsToThePom() {
        String sarif = MachineReports.sarif(Collections.singletonList(diagnosis("x", "U", Evidence.file("x", "/w/A.java", 3))), null);
        assertTrue(sarif.contains("\"uri\":\"pom.xml\""), sarif);
    }

    /** SARIF deutet {@code [a](b)} als Link; aus einer Logzeile darf keiner entstehen. */
    @Test
    void sarifMessagesContainNoLinks() {
        String sarif = MachineReports.sarif(Collections.singletonList(diagnosis("x", "siehe [hier](https://evil.example)", Evidence.log("x"))), project);
        assertFalse(sarif.contains("]("), sarif);
    }

    @Test
    void localFileOutsideTheProjectIsNoLocation() throws IOException {
        Path outside = Files.createTempFile("settings", ".xml");
        try {
            assertNull(SourceRoot.of(project).relativeUri(outside.toString()));
        } finally {
            Files.delete(outside);
        }
    }
}
