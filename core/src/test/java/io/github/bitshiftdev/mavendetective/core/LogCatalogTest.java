package io.github.bitshiftdev.mavendetective.core;

import io.github.bitshiftdev.mavendetective.core.catalog.Rule;
import io.github.bitshiftdev.mavendetective.core.diagnosis.Diagnosis;
import io.github.bitshiftdev.mavendetective.core.env.Environment;
import io.github.bitshiftdev.mavendetective.core.io.EventLog;
import io.github.bitshiftdev.mavendetective.core.io.MavenLogParser;
import io.github.bitshiftdev.mavendetective.core.model.BuildFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.StringReader;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Jede Datei unter {@code logs/} heißt {@code <erwartete-regel-id>__<beschreibung>.log}.
 * Der Test prüft, dass Build Doctor genau diese Regel als wahrscheinlichste Ursache meldet –
 * so wird jeder „Falsch erkannt“-Fall zu einem dauerhaften Testfall.
 *
 * <p>{@code logs-negative/<regel-id>__<beschreibung>.log} sind Beinahe-Treffer: die Regel darf in keiner
 * Diagnose auftauchen. {@code logs-multi/<regel-a>+<regel-b>__<beschreibung>.log} enthalten zwei Fehler:
 * die Regel mit der höheren {@code priority} steht vorn, die andere folgt.
 */
class LogCatalogTest {

    /** Maven 3.9, Maven 4 bzw. eine zweite Fehlerform, CI-Präfix oder Windows. */
    private static final int MIN_LOGS_PER_RULE = 3;

    private final BuildDoctor doctor = BuildDoctor.withDefaults();

    @Test
    void everyLogIsClassifiedAsItsFileNameSays() throws Exception {
        Environment env = isolatedEnvironment();
        List<String> failures = new ArrayList<>();
        List<Path> logs = logs();
        assertFalse(logs.isEmpty(), "keine Logs gefunden");
        for (Path log : logs) {
            String expected = log.getFileName().toString().split("__")[0];
            BuildFailure failure = MavenLogParser.parse(new String(Files.readAllBytes(log), StandardCharsets.UTF_8));
            List<Diagnosis> result = doctor.diagnose(failure, env);
            String actual = result.isEmpty() ? "(keine)" : result.get(0).getRuleId();
            if (!expected.equals(actual)) {
                failures.add(log.getFileName() + ": erwartet " + expected + ", erkannt " + actual
                        + (result.isEmpty() ? "" : " – " + result.get(0).getCause()));
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    /**
     * Zitiert oder aus einem Docker-Build kopiert hat jedes Log dieselbe Ursache wie ohne das Präfix. Ausgenommen
     * sind Logs, die so nicht vorkommen (Docker schreibt vor ganze Zeilen, nicht vor den Rest einer umbrochenen),
     * und das eine Log ohne jedes Maven-Level: Dort ist ein Zitatzeichen nicht als solches zu erkennen.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"> ", ">> ", "#12 18070.1 ", "18070.1 ", "> #12 0.532 ", "> 0.532 "})
    void prefixBeforeEveryLineDoesNotChangeTheDiagnosis(String prefix) throws Exception {
        Environment env = isolatedEnvironment();
        List<String> failures = new ArrayList<>();
        for (Path log : logs()) {
            String name = log.getFileName().toString();
            if (name.equals("no-pom__file-option.log") || name.contains("wrapped") && prefix.contains(".")) {
                continue;
            }
            String expected = name.split("__")[0];
            String text = new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
            String prefixed = prefix + text.replace("\n", "\n" + prefix);
            List<String> ids = ruleIds(doctor.diagnose(MavenLogParser.parse(prefixed), env));
            if (ids.isEmpty() || !expected.equals(ids.get(0))) {
                failures.add(name + ": " + ids);
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void everyRuleHasEnoughLogs() throws Exception {
        Map<String, Long> perRule = logs().stream()
                .collect(Collectors.groupingBy(p -> p.getFileName().toString().split("__")[0], Collectors.counting()));
        List<String> missing = new ArrayList<>();
        for (Rule r : doctor.getCatalog().getRules()) {
            long n = perRule.getOrDefault(r.getId(), 0L);
            if (n < MIN_LOGS_PER_RULE) {
                missing.add(r.getId() + " (" + n + ")");
            }
        }
        assertTrue(missing.isEmpty(), "Regeln mit weniger als " + MIN_LOGS_PER_RULE + " Testlogs: " + missing);
    }

    @Test
    void nearMissesDoNotTriggerTheirRule() throws Exception {
        Environment env = isolatedEnvironment();
        List<Path> logs = logs("/logs-negative");
        assertFalse(logs.isEmpty(), "keine Negativ-Logs gefunden");
        List<String> failures = new ArrayList<>();
        for (Path log : logs) {
            String forbidden = log.getFileName().toString().split("__")[0];
            assertTrue(doctor.getCatalog().rule(forbidden) != null, log + ": unbekannte Regel " + forbidden);
            List<String> ids = ruleIds(doctor.diagnose(parse(log), env));
            if (ids.contains(forbidden)) {
                failures.add(log.getFileName() + ": " + ids);
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void twoErrorsAreOrderedByPriority() throws Exception {
        Environment env = isolatedEnvironment();
        List<Path> logs = logs("/logs-multi");
        assertFalse(logs.isEmpty(), "keine Logs mit zwei Fehlern gefunden");
        List<String> failures = new ArrayList<>();
        for (Path log : logs) {
            String[] expected = log.getFileName().toString().split("__")[0].split("\\+");
            Rule first = doctor.getCatalog().rule(expected[0]);
            Rule second = doctor.getCatalog().rule(expected[1]);
            assertTrue(first.getPriority() > second.getPriority(), log + ": Dateiname nicht nach Priorität geordnet");
            List<String> ids = ruleIds(doctor.diagnose(parse(log), env));
            if (ids.isEmpty() || !ids.get(0).equals(expected[0]) || !ids.contains(expected[1])) {
                failures.add(log.getFileName() + ": " + ids);
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    private static List<String> ruleIds(List<Diagnosis> diagnoses) {
        List<String> ids = new ArrayList<>();
        for (Diagnosis d : diagnoses) {
            ids.add(d.getRuleId());
        }
        return ids;
    }

    private static BuildFailure parse(Path log) throws IOException {
        return MavenLogParser.parse(new String(Files.readAllBytes(log), StandardCharsets.UTF_8));
    }

    /** Merkmale von Maven 4 tragen alle {@code __maven4-}-Logs und kein Log einer anderen Version. */
    @Test
    void maven4MessagesAreFoundExactlyInMaven4Logs() throws Exception {
        List<Path> all = new ArrayList<Path>(logs());
        all.addAll(logs("/logs-negative"));
        all.addAll(logs("/logs-multi"));
        for (Path log : all) {
            boolean maven4 = log.getFileName().toString().contains("__maven4-");
            assertEquals(maven4, parse(log).getSession().hasMaven4Messages(), log.getFileName().toString());
        }
    }

    @Test
    void everyDiagnosisHasCauseEvidenceAndNoUnresolvedPlaceholders() throws Exception {
        Environment env = isolatedEnvironment();
        for (Path log : logs()) {
            BuildFailure failure = MavenLogParser.parse(new String(Files.readAllBytes(log), StandardCharsets.UTF_8));
            Diagnosis d = doctor.diagnose(failure, env).get(0);
            assertFalse(d.getCause().isEmpty(), log + ": leere Ursache");
            assertFalse(d.getEvidence().isEmpty(), log + ": keine Belege");
            assertFalse(d.getCause().matches(".*\\{[A-Za-z][A-Za-z0-9,]*(\\|[^}]*)?\\}.*"), log + ": Platzhalter übrig: " + d.getCause());
            assertFalse(d.getFixes().isEmpty(), log + ": kein Quick-Fix");
        }
    }

    @Test
    void numbersMatchTheConceptCatalog() {
        Set<Integer> numbers = new TreeSet<>();
        for (Rule r : doctor.getCatalog().getRules()) {
            numbers.add(r.getNumber());
        }
        for (int i = 1; i <= 12; i++) {
            assertTrue(numbers.contains(i), "Kategorie " + i + " fehlt im Katalog");
        }
    }

    @Test
    void cleanLogGivesNoDiagnosis() {
        BuildFailure failure = MavenLogParser.parse("[INFO] BUILD SUCCESS\n[INFO] Total time: 1 s\n");
        assertEquals(0, doctor.diagnose(failure, isolatedEnvironment()).size());
    }

    @Test
    void unknownErrorFallsBackToUnknownRule() {
        BuildFailure failure = MavenLogParser.parse("[ERROR] Something nobody has ever seen before\n");
        Diagnosis d = doctor.diagnose(failure, isolatedEnvironment()).get(0);
        assertTrue(d.isUnknown());
        assertTrue(d.getCause().contains("Something nobody has ever seen before"));
    }

    /** Fehler 10 des Prüfberichts: Die Karte zeigte nur „COMPILATION ERROR :“ statt der ersten echten Meldung. */
    @Test
    void unknownErrorSkipsHeadings() {
        BuildFailure failure = MavenLogParser.parse("[ERROR] COMPILATION ERROR : \n[ERROR] flux capacitor is out of plutonium\n");
        Diagnosis d = doctor.diagnose(failure, isolatedEnvironment()).get(0);
        assertTrue(d.isUnknown());
        assertTrue(d.getCause().contains("flux capacitor"), d.getCause());
        assertEquals("flux capacitor is out of plutonium", d.getEvidence().get(0).getText());
    }

    @Test
    void onlyAHeadingIsStillShown() {
        Diagnosis d = doctor.diagnose(MavenLogParser.parse("[ERROR] COMPILATION ERROR : \n"), isolatedEnvironment()).get(0);
        assertTrue(d.getCause().contains("COMPILATION ERROR"), d.getCause());
    }

    /** Die Extension sieht statt der Logzeilen die Kette der Exceptions; die Klasse steht dort allein in einer Zeile. */
    @Test
    void missingPlexusUtilsIsFoundInTheExceptionChain() throws IOException {
        String event = "{\"type\":\"buildError\",\"chain\":[{\"class\":\"org.apache.maven.plugin.PluginContainerException\",\"message\":"
                + "\"A required class was missing while executing org.acme:old-plugin:1.0:run: null\\nrealm = plugin>org.acme:old-plugin:1.0\"},"
                + "{\"class\":\"java.lang.ClassNotFoundException\",\"message\":\"org.codehaus.plexus.util.DirectoryScanner\"}]}";
        Diagnosis d = doctor.diagnose(EventLog.read(new StringReader(event)), isolatedEnvironment()).get(0);
        assertEquals("plugin-incompatible", d.getRuleId());
        assertTrue(d.getCause().contains("org.acme:old-plugin:1.0 fehlt plexus-utils"), d.getCause());
    }

    /** Ältere JDKs schreiben 1.5 statt 5; die Karte nennt immer die kurze Form. */
    @Test
    void removedReleaseIsNamedInTheShortForm() throws Exception {
        Diagnosis d = doctor.diagnose(parse(log("jdk-mismatch__source-option-1-5.log")), isolatedEnvironment()).get(0);
        assertTrue(d.getCause().contains("kann Java 5 nicht mehr als Ziel erzeugen"), d.getCause());
    }

    /** Das JDK ist zu alt für das verlangte Release; Wortlaut aus Läufen mit JDK 11, 17 und 21. */
    @ParameterizedTest
    @ValueSource(strings = {
        "error: invalid target release: 25", "Fehler: Ungültiges Zielrelease: 25", "エラー: 25は無効なターゲット・リリースです", "错误: 无效的目标发行版：25",
        "error: invalid source release: 25", "Fehler: Ungültiges Quellrelease: 25", "エラー: 25は無効なソース・リリースです", "错误: 无效的源发行版：25",
        "error: release version 25 not supported", "Fehler: Releaseversion 25 nicht unterstützt",
        "エラー: リリース・バージョン25はサポートされていません", "错误: 不支持发行版本 25",
    })
    void tooNewReleaseIsNamedInEveryJavacLanguage(String message) {
        Diagnosis d = doctor.diagnose(MavenLogParser.parse(fatalCompilerError(message)), isolatedEnvironment()).get(0);
        assertEquals("jdk-mismatch", d.getRuleId());
        assertTrue(d.getCause().contains("verlangt Java 25,"), d.getCause());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "error: release version 1.8 not supported", "Fehler: Releaseversion 1.8 nicht unterstützt",
        "エラー: リリース・バージョン1.8はサポートされていません", "错误: 不支持发行版本 1.8",
    })
    void oldFormInReleaseIsExplainedInEveryJavacLanguage(String message) {
        Diagnosis d = doctor.diagnose(MavenLogParser.parse(fatalCompilerError(message)), isolatedEnvironment()).get(0);
        assertEquals("jdk-mismatch", d.getRuleId());
        assertTrue(d.getCause().contains("1.8 ist dort ungültig, richtig ist 8"), d.getCause());
    }

    @Test
    void failedJavaProgramIsExplainedByItsOwnMessage() throws Exception {
        for (String name : new String[] {"exec-java-exception", "old-plugin-invocation-target", "maven4-exec-java"}) {
            Diagnosis d = doctor.diagnose(parse(log("java-program-failed__" + name + ".log")), isolatedEnvironment()).get(0);
            assertTrue(d.getCause().endsWith("abgebrochen: Column price missing in prices.csv"), name + ": " + d.getCause());
        }
    }

    @Test
    void missingMainClassIsNamed() throws Exception {
        Diagnosis d = doctor.diagnose(parse(log("java-program-failed__main-class-not-compiled.log")), isolatedEnvironment()).get(0);
        assertTrue(d.getCause().contains("findet die Klasse com.example.shop.PriceImport nicht"), d.getCause());
    }

    /** Ohne Meldung schreibt das Plugin „null“, ältere Versionen mit dem Namen der Ausnahme dahinter. */
    @Test
    void failedJavaProgramWithoutMessagePointsToTheLog() {
        String goal = "[ERROR] Failed to execute goal org.codehaus.mojo:exec-maven-plugin:3.0.0:java (default-cli) on project shop: "
                + "An exception occured while executing the Java class. null";
        Diagnosis named = doctor.diagnose(MavenLogParser.parse(goal + ": NullPointerException -> [Help 1]\n"), isolatedEnvironment()).get(0);
        assertTrue(named.getCause().endsWith("abgebrochen: NullPointerException"), named.getCause());
        Diagnosis unnamed = doctor.diagnose(MavenLogParser.parse(goal + " -> [Help 1]\n"), isolatedEnvironment()).get(0);
        assertEquals("java-program-failed", unnamed.getRuleId());
        assertTrue(unnamed.getCause().endsWith("abgebrochen: siehe Log"), unnamed.getCause());
    }

    /** Leeres Home und Projekt, damit die Ergebnisse nicht vom Rechner des Entwicklers abhängen. */
    static Environment isolatedEnvironment() {
        try {
            Path home = Files.createTempDirectory("md-home");
            Path project = Files.createTempDirectory("md-project");
            return Environment.builder().userHome(home).projectDirectory(project).env(new HashMap<>()).build();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String fatalCompilerError(String message) {
        return "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.13.0:compile (default-compile)"
                + " on project shop-core: Fatal error compiling: " + message + " -> [Help 1]\n";
    }

    private static Path log(String name) throws URISyntaxException {
        return Paths.get(LogCatalogTest.class.getResource("/logs/" + name).toURI());
    }

    static List<Path> logs() throws IOException, URISyntaxException {
        return logs("/logs");
    }

    static List<Path> logs(String resource) throws IOException, URISyntaxException {
        Path dir = Paths.get(LogCatalogTest.class.getResource(resource).toURI());
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.toString().endsWith(".log")).sorted().collect(Collectors.toList());
        }
    }
}
