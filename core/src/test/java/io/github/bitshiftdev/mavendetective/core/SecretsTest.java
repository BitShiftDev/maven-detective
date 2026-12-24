package io.github.bitshiftdev.mavendetective.core;

import io.github.bitshiftdev.mavendetective.core.diagnosis.Diagnosis;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.env.BuildSetup;
import io.github.bitshiftdev.mavendetective.core.env.Environment;
import io.github.bitshiftdev.mavendetective.core.env.SetupComparison;
import io.github.bitshiftdev.mavendetective.core.io.MavenLogParser;
import io.github.bitshiftdev.mavendetective.core.model.BuildFailure;
import io.github.bitshiftdev.mavendetective.core.report.Reports;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Zugangsdaten verschwinden aus jeder Ausgabe, harmloser Text bleibt Zeichen für Zeichen stehen. */
class SecretsTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "https://bob:s3cretTok@nexus.corp/repo | https://***@nexus.corp/repo",
            "from/to nexus (https://bob:s3cretTok@nexus.corp/repo): status 401 | from/to nexus (https://***@nexus.corp/repo): status 401",
            "a http://u:p@h1/x and b https://t0ken@h2/y | a http://***@h1/x and b https://***@h2/y",
            "https://bob:p@ss@nexus.corp/repo | https://***@nexus.corp/repo",
            "mvn deploy -Dgpg.passphrase=geheim -DskipTests | mvn deploy -Dgpg.passphrase=*** -DskipTests",
            "mvn -Dpw=a&b;c'd\"e,f clean | mvn -Dpw=*** clean",
            "mvn \"-Dgpg.passphrase=drei geheime Worte\" clean | mvn \"-Dgpg.passphrase=***\" clean",
            "mvn \"-Dgpg.passphrase=a \\\" b\" clean | mvn \"-Dgpg.passphrase=***\" clean",
            "mvn -Dgpg.passphrase='drei geheime Worte' clean | mvn -Dgpg.passphrase=*** clean",
            "mvn -D nexusToken=abc --define db.pass=x verify | mvn -D nexusToken=*** --define db.pass=*** verify",
            "GET https://host/x?token=abc&v=1 failed | GET https://host/x?token=***&v=1 failed",
            "-Dsonar.login=squ_123 -Dsonar.host.url=https://sonar | -Dsonar.login=*** -Dsonar.host.url=https://sonar",
            "-Dtoken=${env.TOKEN}rest | -Dtoken=***"})
    void credentialsAreReplaced(String text, String expected) {
        assertEquals(expected, Secrets.mask(text));
        assertEquals(expected, Secrets.mask(expected), "idempotent");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "org.acme:lib:jar:1.0 was not found in https://repo.maven.apache.org/maven2 during a previous attempt",
            "https://unpkg.com/@scope/pkg", "Kontakt: dev@acme.org", "@Test in https://acme.org/x",
            "-Dtoken=${env.TOKEN} -Dgpg.passphrase=", "-Dsecret.scan=true -Dtoken.check=FALSE", "-Dbypass.cache=on -Dcompass=nord",
            "-Drevision=1.2.3 -Dmaven.repo.local=/tmp/repo", "== = =x"})
    void harmlessTextStaysUntouched(String text) {
        assertEquals(text, Secrets.mask(text));
    }

    @Test
    void nullStaysNull() {
        assertNull(Secrets.mask(null));
        assertFalse(Secrets.isSecretName(null));
        assertFalse(Secrets.isSecret("password", null));
    }

    @ParameterizedTest
    @CsvSource({"gpg.passphrase,true", "PASSWORD,true", "nexusToken,true", "db.pwd,true", "dbPass,true", "api-key,true", "signing_private_key,true",
            "client.secret,true", "sonar.login,true", "bypass,false", "compass,false", "java.version,false", "skipTests,false", "pass.through,false"})
    void namesTellWhetherAPropertyIsSecret(String name, boolean secret) {
        assertEquals(secret, Secrets.isSecretName(name));
    }

    @Test
    void nestedJsonIsCopiedAndMasked() {
        Map<String, Object> event = Collections.<String, Object>singletonMap("chain",
                Arrays.<Object>asList(Collections.singletonMap("message", "https://u:p@host/x"), 7L));
        assertEquals("{chain=[{message=https://***@host/x}, 7]}", Secrets.maskAll(event).toString());
        assertTrue(event.toString().contains("u:p@"), "das Original bleibt roh");
    }

    @Test
    void maskingLongLinesStaysLinear() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 200_000; i++) {
            sb.append("a.b://x");
        }
        String text = sb.append("@ =").toString();
        long start = System.nanoTime();
        Secrets.mask(text);
        long millis = (System.nanoTime() - start) / 1_000_000L;
        assertTrue(millis < 2000, millis + " ms");
    }

    private static final String LOG = "[INFO] Scanning for projects...\n[INFO] BUILD FAILURE\n"
            + "[ERROR] Failed to execute goal on project app: Could not resolve dependencies for project org.acme:app:jar:1.0: "
            + "Could not transfer artifact org.acme:lib:jar:1.0 from/to nexus (https://bob:s3cretTok@nexus.corp/repo): "
            + "status code: 401, reason phrase: Unauthorized (401) -> [Help 1]\n";

    /** Prüfbericht, Fehler 1: Das Token stand in Beweiszeile, Karte und Markdown-Bericht. */
    @Test
    void repositoryCredentialsNeverReachCardOrReport() {
        BuildFailure failure = MavenLogParser.parse(LOG);
        List<Diagnosis> diagnoses = BuildDoctor.withDefaults().diagnose(failure, Environment.forBuild(failure, null));
        String card = String.join("\n", Reports.consoleCard(diagnoses));
        String markdown = Reports.markdown(diagnoses, failure);
        assertFalse(diagnoses.get(0).isUnknown());
        assertTrue(card.contains("https://***@nexus.corp/repo"), card);
        assertFalse(card.contains("s3cretTok"), card);
        assertFalse(markdown.contains("s3cretTok"), markdown);
    }

    @Test
    void fixKeepsItsParametersButShowsThemMasked() {
        FixAction fix = FixAction.of(FixAction.REBUILD, "Neu bauen", "args", "-U -Dnexus.password=geheim");
        assertEquals("-U -Dnexus.password=geheim", fix.param("args"), "zum Ausführen bleibt der Wert roh");
        assertFalse(Reports.fixLine(fix).contains("geheim"));
        assertFalse(fix.toString().contains("geheim"));
    }

    @Test
    void setupComparisonHidesSecretsFromMavenConfig() {
        SetupComparison c = SetupComparison.compare(new BuildSetup("IDE").setMavenOpts("-Dproxy.password=alt"),
                new BuildSetup("CLI").setMavenOpts("-Dproxy.password=neu"));
        assertEquals(1, c.getDifferences().size(), "der Unterschied bleibt sichtbar");
        assertFalse(c.markdown().contains("alt"), c.markdown());
        assertFalse(c.markdown().contains("neu"), c.markdown());
    }
}
