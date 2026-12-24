package io.github.bitshiftdev.mavendetective.core.check;

import io.github.bitshiftdev.mavendetective.core.BuildDoctor;
import io.github.bitshiftdev.mavendetective.core.base.Text;
import io.github.bitshiftdev.mavendetective.core.diagnosis.Confidence;
import io.github.bitshiftdev.mavendetective.core.diagnosis.Diagnosis;
import io.github.bitshiftdev.mavendetective.core.diagnosis.Evidence;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.env.Environment;
import io.github.bitshiftdev.mavendetective.core.io.EventLog;
import io.github.bitshiftdev.mavendetective.core.io.MavenLogParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Prüfungen gegen echte Dateien in temporären Verzeichnissen. */
class ChecksTest {

    private final BuildDoctor doctor = BuildDoctor.withDefaults();

    private Path home;
    private Path repo;
    private Path project;

    private Environment env(Map<String, String> vars, Boolean offline) throws IOException {
        home = Files.createTempDirectory("md-home");
        repo = home.resolve(".m2/repository");
        Files.createDirectories(repo);
        project = Files.createTempDirectory("md-project");
        return Environment.builder().userHome(home).projectDirectory(project).env(vars).offline(offline).build();
    }

    private Diagnosis diagnose(Environment env, String log) {
        return doctor.diagnose(MavenLogParser.parse(log), env).get(0);
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void lastUpdatedFilesAreFoundAndOfferedForDeletion() throws Exception {
        Environment env = env(new HashMap<>(), null);
        Path marker = repo.resolve("org/webjars/bootstrap-icons/1.11.9/bootstrap-icons-1.11.9.jar.lastUpdated");
        write(marker, "#cached");
        Diagnosis d = diagnose(env, "[ERROR] Failed to execute goal on project web: Could not resolve dependencies for project com.acme:web:jar:1.0: "
                + "The following artifacts could not be resolved: org.webjars:bootstrap-icons:jar:1.11.9 (absent): org.webjars:bootstrap-icons:jar:1.11.9 was not found in https://repo.maven.apache.org/maven2 during a previous attempt. "
                + "This failure was cached in the local repository and resolution is not reattempted until the update interval of central has elapsed or updates are forced");
        assertEquals("artifact-not-resolvable", d.getRuleId());
        assertEquals(Confidence.CERTAIN, d.getConfidence());
        assertTrue(d.getCause().contains("gecacht"), d.getCause());
        FixAction fix = d.getPrimaryFix();
        assertEquals(FixAction.DELETE_FILES, fix.getType());
        assertEquals(marker.toString(), fix.param("files"));
        assertEquals("-U", fix.param("args"));
    }

    private static final String VERSION_MISSING = "[ERROR] [ERROR] Some problems were encountered while processing the POMs:\n"
            + "[ERROR] 'build.plugins.plugin.version' for org.apache.maven.plugins:maven-surefire-plugin is missing. @ line 9, column 15\n"
            + "[ERROR] The build could not read 1 project -> [Help 1]";

    /** Review #11: nur das Plugin ohne eigene {@code <version>} zählt – nicht Dependencies oder Konfiguration mit gleicher artifactId. */
    @Test
    void pluginVersionPointsToThePluginWithoutVersion() throws Exception {
        Environment env = env(new HashMap<>(), null);
        write(project.resolve("pom.xml"), "<project><groupId>com.acme</groupId><artifactId>root</artifactId><version>1.0</version>\n"
                + "<build><pluginManagement><plugins>\n"
                + "<!-- <plugin><artifactId>maven-surefire-plugin</artifactId></plugin> -->\n"
                + "<plugin><artifactId>other</artifactId>\n"
                + "<dependencies><dependency><groupId>org.apache.maven.plugins</groupId><artifactId>maven-surefire-plugin</artifactId>"
                + "<version>3.0</version></dependency></dependencies></plugin>\n"
                + "</plugins></pluginManagement><plugins>\n"
                + "<plugin>\n"
                + "<artifactId>maven-surefire-plugin</artifactId>\n"
                + "<configuration><version>x</version></configuration>\n"
                + "</plugin>\n"
                + "</plugins></build></project>");
        Diagnosis d = diagnose(env, VERSION_MISSING);
        assertEquals("plugin-missing", d.getRuleId());
        FixAction fix = null;
        for (FixAction f : d.getFixes()) {
            if (FixAction.INSERT_PLUGIN_VERSION.equals(f.getType())) {
                fix = f;
            }
        }
        assertTrue(fix != null, d.getFixes().toString());
        assertEquals("8", fix.param("line"), "Zeile der artifactId im Plugin ohne <version>");
    }

    @Test
    void pluginVersionIsNotConfirmedWhenTheVersionIsThere() throws Exception {
        Environment env = env(new HashMap<>(), null);
        write(project.resolve("pom.xml"), "<project><groupId>com.acme</groupId><artifactId>root</artifactId><version>1.0</version>\n"
                + "<build><plugins><plugin><groupId>org.apache.maven.plugins</groupId>\n"
                + "<artifactId>maven-surefire-plugin</artifactId><version>3.2.5</version></plugin></plugins></build></project>");
        Diagnosis d = diagnose(env, VERSION_MISSING);
        assertEquals("plugin-missing", d.getRuleId());
        for (FixAction f : d.getFixes()) {
            assertTrue(!FixAction.INSERT_PLUGIN_VERSION.equals(f.getType()), f.toString());
        }

        // Prefix-Fehler: das Plugin steht mit Version da – kein „Version einfügen“
        write(project.resolve("pom.xml"), "<project><groupId>com.acme</groupId><artifactId>root</artifactId><version>1.0</version>\n"
                + "<build><plugins><plugin><groupId>org.springframework.boot</groupId>\n"
                + "<artifactId>spring-boot-maven-plugin</artifactId><version>3.3.5</version></plugin></plugins></build></project>");
        d = diagnose(env, "[ERROR] No plugin found for prefix 'spring-boot' in the current project and in the plugin groups "
                + "[org.apache.maven.plugins, org.codehaus.mojo] available from the repositories -> [Help 1]");
        for (FixAction f : d.getFixes()) {
            assertTrue(!FixAction.INSERT_PLUGIN_VERSION.equals(f.getType()), f.toString());
        }
    }

    /** Review #12/#13: Text-Log aus der IDE – settings.xml und lokales Repository der IDE gelten, nicht ~/.m2. */
    @Test
    void environmentTakesTheIdeSettingsForTextLogs() throws Exception {
        Path dir = Files.createTempDirectory("md-ide");
        Path settings = dir.resolve("corp-settings.xml");
        write(settings, "<settings><localRepository>" + dir.resolve("m2") + "</localRepository>"
                + "<servers><server><id>nexus</id></server></servers></settings>");
        io.github.bitshiftdev.mavendetective.core.model.BuildFailure failure = MavenLogParser.parse("[ERROR] boom");
        io.github.bitshiftdev.mavendetective.core.env.BuildSetup ide = new io.github.bitshiftdev.mavendetective.core.env.BuildSetup("IDE");
        ide.setUserSettings(settings.toString());
        ide.setJavaVersion("21.0.2");
        Environment e = Environment.forBuild(failure, dir, ide);
        assertEquals(settings, e.getUserSettingsFile());
        assertEquals(dir.resolve("m2"), e.getLocalRepository(), "<localRepository> aus der settings.xml der IDE");
        assertEquals("21.0.2", e.getRunnerJavaVersion());

        ide.setLocalRepository(dir.resolve("ide-repo").toString());
        assertEquals(dir.resolve("ide-repo"), Environment.forBuild(failure, dir, ide).getLocalRepository(), "Repository der IDE gewinnt");

        failure.getSession().setLocalRepository(dir.resolve("from-run").toString());
        assertEquals(dir.resolve("from-run"), Environment.forBuild(failure, dir, ide).getLocalRepository(), "Angabe des Laufs gewinnt");
    }

    @Test
    void offlineModeWinsOverOtherCauses() throws Exception {
        Environment env = env(new HashMap<>(), Boolean.TRUE);
        Diagnosis d = diagnose(env, "[ERROR] Failed to execute goal on project web: Could not resolve dependencies for project com.acme:web:jar:1.0: "
                + "The following artifacts could not be resolved: a:b:jar:1 (absent): Cannot access central (https://repo.maven.apache.org/maven2) in offline mode and the artifact a:b:jar:1 has not been downloaded from it before.");
        assertTrue(d.getCause().startsWith("Maven läuft im Offline-Modus"), d.getCause());
        assertEquals("-o --offline", d.getPrimaryFix().param("removeArgs"));
    }

    @Test
    void reactorSiblingSuggestsAlsoMake() throws Exception {
        Environment env = env(new HashMap<>(), null);
        write(project.resolve("pom.xml"), "<project><groupId>com.acme</groupId><artifactId>root</artifactId><version>1.0-SNAPSHOT</version><packaging>pom</packaging><modules><module>core</module></modules></project>");
        write(project.resolve("core/pom.xml"), "<project><parent><groupId>com.acme</groupId><artifactId>root</artifactId><version>1.0-SNAPSHOT</version></parent><artifactId>core</artifactId></project>");
        Diagnosis d = diagnose(env, "[ERROR] Failed to execute goal on project web: Could not resolve dependencies for project com.acme:web:jar:1.0-SNAPSHOT: "
                + "The following artifacts could not be resolved: com.acme:core:jar:1.0-SNAPSHOT (absent): Could not find artifact com.acme:core:jar:1.0-SNAPSHOT");
        assertTrue(d.getCause().contains("Modul dieses Projekts (core)"), d.getCause());
        assertEquals("-am", d.getPrimaryFix().param("args"));
    }

    @Test
    void reactorSiblingWithOtherPackagingNamesMissingType() throws Exception {
        Environment env = env(new HashMap<>(), null);
        write(project.resolve("pom.xml"), "<project><groupId>com.acme</groupId><artifactId>root</artifactId><version>1.0</version><packaging>pom</packaging>"
                + "<modules><module>web</module><module>app</module></modules></project>");
        write(project.resolve("web/pom.xml"), "<project><parent><groupId>com.acme</groupId><artifactId>root</artifactId><version>1.0</version></parent>\n"
                + "<artifactId>web</artifactId>\n<packaging>war</packaging>\n</project>");
        write(project.resolve("app/pom.xml"), "<project><parent><groupId>com.acme</groupId><artifactId>root</artifactId><version>1.0</version></parent>\n"
                + "<artifactId>app</artifactId>\n<packaging>ear</packaging>\n<dependencies>\n<dependency>\n<groupId>com.acme</groupId>\n"
                + "<artifactId>web</artifactId>\n<version>1.0</version>\n</dependency>\n</dependencies>\n</project>");
        Diagnosis d = diagnose(env, "[ERROR] Failed to execute goal on project app: Could not resolve dependencies for project com.acme:app:ear:1.0\n"
                + "[ERROR] dependency: com.acme:web:jar:1.0 (compile)\n"
                + "[ERROR] \tCould not find artifact com.acme:web:jar:1.0 in central (https://repo.maven.apache.org/maven2)");
        assertEquals("artifact-not-resolvable", d.getRuleId());
        assertTrue(d.getCause().contains("packaging war") && d.getCause().contains("<type>war</type>"), d.getCause());
        assertEquals(FixAction.OPEN_FILE, d.getPrimaryFix().getType());
        assertEquals(project.resolve("app/pom.xml").toString(), d.getPrimaryFix().param("file"));
        assertEquals("5", d.getPrimaryFix().param("line"));
    }

    @Test
    void earModuleMissingFromDependenciesPointsToEarPom() throws Exception {
        Environment env = env(new HashMap<>(), null);
        write(project.resolve("pom.xml"), "<project><groupId>com.acme</groupId><artifactId>root</artifactId><version>1.0</version><packaging>pom</packaging>"
                + "<modules><module>web</module><module>app</module></modules></project>");
        write(project.resolve("web/pom.xml"), "<project><parent><groupId>com.acme</groupId><artifactId>root</artifactId><version>1.0</version></parent>"
                + "<artifactId>web</artifactId><packaging>war</packaging></project>");
        write(project.resolve("app/pom.xml"), "<project><parent><groupId>com.acme</groupId><artifactId>root</artifactId><version>1.0</version></parent>\n"
                + "<artifactId>app</artifactId>\n<packaging>ear</packaging>\n<build><plugins><plugin>\n<artifactId>maven-ear-plugin</artifactId>\n"
                + "<configuration><modules><webModule>\n<groupId>com.acme</groupId>\n<artifactId>web</artifactId>\n</webModule></modules></configuration>\n"
                + "</plugin></plugins></build>\n</project>");
        Diagnosis d = diagnose(env, "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-ear-plugin:3.3.0:generate-application-xml "
                + "(default-generate-application-xml) on project app: Artifact[war:com.acme:web] is not a dependency of the project. -> [Help 1]");
        assertEquals("javaee-packaging", d.getRuleId());
        assertEquals(Confidence.CERTAIN, d.getConfidence());
        assertTrue(d.getCause().contains("als war-Modul eingetragen"), d.getCause());
        boolean entry = false;
        for (Evidence e : d.getEvidence()) {
            entry |= e.getText().startsWith("Im maven-ear-plugin als war-Modul") && e.getLine() == 8;
        }
        assertTrue(entry, String.valueOf(d.getEvidence()));
    }

    @Test
    void jakartaImportWithJavaxApiIsNamespaceMismatch() throws Exception {
        Environment env = env(new HashMap<>(), null);
        write(project.resolve("pom.xml"), "<project><groupId>com.acme</groupId><artifactId>web</artifactId><version>1.0</version>\n<dependencies><dependency>\n"
                + "<groupId>javax</groupId>\n<artifactId>javaee-api</artifactId>\n<version>8.0.1</version><scope>provided</scope></dependency></dependencies></project>");
        Diagnosis d = diagnose(env, "[ERROR] /src/main/java/com/acme/S.java:[3,28] package jakarta.servlet.http does not exist");
        assertEquals("compile-missing-dependency", d.getRuleId());
        assertEquals(Confidence.CERTAIN, d.getConfidence());
        assertTrue(d.getCause().contains("alte Java-EE-API"), d.getCause());
        assertEquals("4", d.getPrimaryFix().param("line"));
    }

    @Test
    void javaxPackageRemovedFromJdkIsExplained() throws Exception {
        Environment env = env(new HashMap<>(), null);
        write(project.resolve("pom.xml"), "<project><groupId>com.acme</groupId><artifactId>svc</artifactId><version>1.0</version></project>");
        Diagnosis d = diagnose(env, "[ERROR] /src/main/java/com/acme/S.java:[3,28] package javax.xml.bind.annotation does not exist");
        assertTrue(d.getCause().contains("mit Java 11 entfernt"), d.getCause());
    }

    @Test
    void serverIdMissingPointsToSettingsAndSimilarId() throws Exception {
        Environment env = env(new HashMap<>(), null);
        write(home.resolve(".m2/settings.xml"), "<settings>\n  <servers>\n    <server><id>Nexus</id><username>u</username></server>\n  </servers>\n</settings>\n");
        Diagnosis d = diagnose(env, "[ERROR] Could not transfer artifact a:b:pom:1 from/to nexus (https://nexus.acme.example/repo): status code: 401, reason phrase: Unauthorized (401)");
        assertEquals("repository-access-denied", d.getRuleId());
        assertEquals(Confidence.CERTAIN, d.getConfidence());
        assertTrue(d.getCause().contains("keinen <server> mit der ID 'nexus'"), d.getCause());
        assertTrue(d.getEvidence().stream().anyMatch(e -> e.getText().contains("Ähnliche ID gefunden: 'Nexus'")));
        assertEquals("2", d.getPrimaryFix().param("line"));
    }

    @Test
    void serverIdPresentMeansWrongCredentials() throws Exception {
        Environment env = env(new HashMap<>(), null);
        write(home.resolve(".m2/settings.xml"), "<settings><servers><server><id>nexus</id></server></servers></settings>");
        Diagnosis d = diagnose(env, "[ERROR] Could not transfer artifact a:b:pom:1 from/to nexus (https://nexus.acme.example/repo): status code: 401, reason phrase: Unauthorized (401)");
        assertEquals(Confidence.LIKELY, d.getConfidence());
        assertTrue(d.getCause().contains("lehnt sie aber ab"), d.getCause());
    }

    @Test
    void forbiddenOnCentralBlamesProxy() throws Exception {
        Environment env = env(new HashMap<>(), null);
        Diagnosis d = diagnose(env, "[ERROR] Could not transfer artifact a:b:pom:1 from/to central (https://repo.maven.apache.org/maven2): status code: 403, reason phrase: Forbidden (403)");
        assertTrue(d.getCause().startsWith("Maven Central antwortet mit 403"), d.getCause());
    }

    @Test
    void httpRepositoryInProjectPomGetsReplaceFix() throws Exception {
        Environment env = env(new HashMap<>(), null);
        write(project.resolve("pom.xml"), "<project>\n<repositories>\n<repository><id>old</id><url>http://repo.example.org/m2</url></repository>\n</repositories>\n</project>\n");
        Diagnosis d = diagnose(env, "[ERROR] Could not transfer artifact a:b:pom:1 from/to maven-default-http-blocker (http://0.0.0.0/): "
                + "Blocked mirror for repositories: [old (http://repo.example.org/m2, default, releases+snapshots)]");
        assertEquals("http-repository-blocked", d.getRuleId());
        FixAction fix = d.getPrimaryFix();
        assertEquals(FixAction.REPLACE_URL, fix.getType());
        assertEquals("http://repo.example.org/m2", fix.param("search"));
        assertEquals("https://repo.example.org/m2", fix.param("replace"));
        // geht in der IDE über PomEditor (Vorschau, Undo) und ersetzt genau die <url>
        assertTrue(io.github.bitshiftdev.mavendetective.core.deps.PomEditor.isPomFix(fix.getType()));
    }

    @Test
    void corruptJarIsConfirmedByOpeningIt() throws Exception {
        Environment env = env(new HashMap<>(), null);
        Path jar = repo.resolve("com/x/lib/1.0/lib-1.0.jar");
        write(jar, "not a zip");
        Diagnosis d = diagnose(env, "[ERROR] error reading " + jar + "; zip END header not found");
        assertEquals("corrupt-jar", d.getRuleId());
        assertEquals(Confidence.CERTAIN, d.getConfidence());
        assertEquals(jar.toString(), d.getPrimaryFix().param("files"));
    }

    /** Review #37: Pfade mit Leerzeichen bleiben ganz (Projekt, Repository und Modul). */
    @Test
    void pathsWithSpacesAreKeptWhole() throws Exception {
        Environment env = env(new HashMap<>(), null);
        Path dir = project.resolve("Max Mustermann/OneDrive - Acme");
        Path jar = dir.resolve("repo/com/x/lib/1.0/lib-1.0.jar");
        write(jar, "not a zip");
        Diagnosis d = diagnose(env, "[ERROR] error reading " + jar + "; zip END header not found");
        assertEquals("corrupt-jar", d.getRuleId());
        assertEquals(jar.toString(), d.getPrimaryFix().param("files"));
        d = diagnose(env, "[ERROR] Failed to execute goal x on project y: Execution failed: invalid LOC header (bad signature) in " + jar);
        assertEquals(jar.toString(), d.getPrimaryFix().param("files"));

        Path source = dir.resolve("app/src/main/java/A.java");
        write(source, "class A {}");
        d = diagnose(env, "[ERROR] COMPILATION ERROR :\n[ERROR] " + source + ":[3,8] package org.x does not exist");
        assertTrue(d.getFixes().stream().anyMatch(f -> source.toString().equals(f.param("file"))), d.getFixes().toString());

        write(dir.resolve("pom.xml"), "<project>\n  <modules>\n    <module>servcie</module>\n  </modules>\n</project>\n");
        Files.createDirectories(dir.resolve("service"));
        d = diagnose(env, "[ERROR] Child module " + dir.resolve("servcie") + " of " + dir.resolve("pom.xml") + " does not exist");
        assertEquals("reactor-problem", d.getRuleId());
        assertTrue(d.getEvidence().stream().anyMatch(e -> e.getText().contains("'service'")), d.getEvidence().toString());
    }

    @Test
    void missingChildModuleSuggestsSimilarDirectory() throws Exception {
        Environment env = env(new HashMap<>(), null);
        write(project.resolve("pom.xml"), "<project>\n  <modules>\n    <module>servcie</module>\n  </modules>\n</project>\n");
        Files.createDirectories(project.resolve("service"));
        Diagnosis d = diagnose(env, "[ERROR] Child module " + project.resolve("servcie") + " of " + project.resolve("pom.xml") + " does not exist");
        assertEquals("reactor-problem", d.getRuleId());
        assertTrue(d.getEvidence().stream().anyMatch(e -> e.getText().contains("'service'")), d.getEvidence().toString());
        assertEquals("3", d.getPrimaryFix().param("line"));
    }

    /** Maven 4 meldet „Child subproject <name> of <verzeichnis>“ – in den Events ohne POM und Zeile. */
    @Test
    void missingChildSubprojectFromMaven4() throws Exception {
        Environment env = env(new HashMap<>(), null);
        Path pom = project.resolve("pom.xml");
        write(pom, "<project>\n  <subprojects>\n    <subproject>servcie</subproject>\n  </subprojects>\n</project>\n");
        Files.createDirectories(project.resolve("service"));
        String message = "Child subproject servcie of " + project + " does not exist";
        Diagnosis fromEvents = doctor.diagnose(EventLog.read(new StringReader(buildError(pom, message))), env).get(0);
        Diagnosis fromLog = diagnose(env, "[ERROR] Encountered 1 problem(s) while processing the POMs\n"
                + "[ERROR]     " + message + " @ fixture:reactor:1.0, " + pom);
        for (Diagnosis d : new Diagnosis[] {fromEvents, fromLog}) {
            assertEquals("reactor-problem", d.getRuleId());
            assertTrue(d.getCause().contains(pom.toString()) && d.getCause().contains("servcie"), d.getCause());
            assertTrue(d.getEvidence().stream().anyMatch(e -> e.getText().contains("'service'")), d.getEvidence().toString());
            assertEquals(pom.toString(), d.getPrimaryFix().param("file"));
            assertEquals("3", d.getPrimaryFix().param("line"));
        }
    }

    /** Maven 4 schreibt „Unable to read model:“ vor die Meldung, in den Events ohne „@ Ort“. */
    @Test
    void malformedAndNonParseablePomFromMaven4Events() throws Exception {
        Environment env = env(new HashMap<>(), null);
        Path pom = project.resolve("pom.xml");
        Diagnosis d = doctor.diagnose(EventLog.read(new StringReader(buildError(pom, "Malformed POM " + pom
                + ": Unable to read model: Unrecognised tag: '{http://maven.apache.org/POM/4.0.0}versoin'"))), env).get(0);
        assertEquals("invalid-pom", d.getRuleId());
        assertEquals(Confidence.CERTAIN, d.getConfidence());
        assertTrue(d.getCause().contains("Unrecognised tag: '{http://maven.apache.org/POM/4.0.0}versoin'."), d.getCause());
        d = doctor.diagnose(EventLog.read(new StringReader(buildError(pom, "Non-parseable POM " + pom
                + ": Unable to read model: Unexpected close tag </dependencies>; expected </dependency>.\n at [row,col,system-id]: [3,40]"))), env).get(0);
        assertEquals("invalid-pom", d.getRuleId());
        assertTrue(d.getCause().contains("expected </dependency>."), d.getCause());
        assertTrue(!d.getCause().contains(".."), d.getCause());
    }

    /** buildError-Event wie von Maven 4: POM-Problem ohne Zeile und Spalte. */
    private static String buildError(Path pom, String message) {
        return "{\"type\":\"buildError\",\"chain\":[{\"class\":\"org.apache.maven.project.ProjectBuildingException\","
                + "\"message\":\"Encountered 1 problem(s) while processing the POMs\"}],\"problems\":[{\"source\":"
                + json(pom.toString()) + ",\"line\":-1,\"column\":-1,\"severity\":\"ERROR\",\"message\":" + json(message) + "}]}\n";
    }

    private static String json(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    @Test
    void parentRelativePathPointingToWrongPom() throws Exception {
        Environment env = env(new HashMap<>(), null);
        write(project.resolve("pom.xml"), "<project><groupId>com.acme</groupId><artifactId>parent</artifactId><version>2.0</version><packaging>pom</packaging></project>");
        write(project.resolve("app/pom.xml"), "<project>\n<parent>\n<groupId>com.acme</groupId><artifactId>parent</artifactId><version>1.0</version>\n</parent>\n<artifactId>app</artifactId></project>");
        Diagnosis d = diagnose(env, "[ERROR] The project com.acme:app:1.0 (" + project.resolve("app/pom.xml") + ") has 1 error\n"
                + "[ERROR] Non-resolvable parent POM for com.acme:app:1.0: The following artifacts could not be resolved: com.acme:parent:pom:1.0 (absent): Could not find artifact com.acme:parent:pom:1.0 and 'parent.relativePath' points at wrong local POM @ line 2, column 9");
        assertEquals("invalid-pom", d.getRuleId());
        assertTrue(d.getCause().contains("com.acme:parent:2.0"), d.getCause());
        assertEquals(Confidence.CERTAIN, d.getConfidence());
    }

    @Test
    void knownPluginPrefixNamesThePlugin() throws Exception {
        Environment env = env(new HashMap<>(), null);
        Diagnosis d = diagnose(env, "[ERROR] No plugin found for prefix 'spring-boot' in the current project and in the plugin groups [org.apache.maven.plugins, org.codehaus.mojo]");
        assertTrue(d.getCause().contains("org.springframework.boot:spring-boot-maven-plugin"), d.getCause());
        Diagnosis typo = diagnose(env, "[ERROR] No plugin found for prefix 'dependncy' in the current project");
        assertTrue(typo.getEvidence().stream().map(Evidence::getText).anyMatch(t -> t.contains("'dependency'")));
    }

    @Test
    void memoryForMavenJvmGoesToJvmConfig() throws Exception {
        Map<String, String> vars = new HashMap<>();
        vars.put("MAVEN_OPTS", "-Xmx768m");
        Environment env = env(vars, null);
        Diagnosis d = diagnose(env, "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.13.0:compile (default-compile) on project m: Fatal error compiling: java.lang.OutOfMemoryError: Java heap space");
        assertEquals(FixAction.SET_JVM_OPTION, d.getPrimaryFix().getType());
        assertEquals("-Xmx1536m", d.getPrimaryFix().param("option"));
        assertEquals("-Xmx2g", "-Xmx" + RuntimeChecks.MemorySettings.doubled("1g"));
        assertEquals("-Xmx1g", "-Xmx" + RuntimeChecks.MemorySettings.doubled("512m"));
    }

    @Test
    void jdkMismatchUsesRunnerFromLogHeader() throws Exception {
        Environment env = Environment.builder().userHome(Files.createTempDirectory("h")).runnerJavaVersion("17.0.2").build();
        Diagnosis d = diagnose(env, "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.13.0:compile (default-compile) on project g: Fatal error compiling: error: invalid target release: 21");
        assertEquals("Das Projekt verlangt Java 21, Maven läuft aber mit JDK 17.", d.getCause());
        assertEquals(FixAction.SWITCH_JDK, d.getPrimaryFix().getType());
        assertEquals("21", d.getPrimaryFix().param("required"));
    }

    @Test
    void coordinatesAndJavaVersions() {
        Coordinates c = Coordinates.parse("com.acme:lib:jar:tests:1.0,");
        assertEquals("tests", c.classifier);
        assertEquals("lib-1.0-tests.jar", c.fileName());
        assertEquals(null, Coordinates.parse("not coordinates"));
        // Review #68: nur Punkte führen aus dem lokalen Repository hinaus
        assertNull(Coordinates.parse("com.acme:..:1.0"));
        assertNull(Coordinates.parse("com.acme:lib:.."));
        assertNull(Coordinates.parse("..:lib:1.0"));
        assertNull(Coordinates.parse("com..acme:lib:1.0"));
        assertEquals(8, Text.javaFeatureVersion("1.8.0_392"));
        assertEquals(25, Text.javaFeatureVersion("25-ea"));
        assertEquals(21, Text.javaForClassVersion(65));
    }

    /** Review #7: eine sehr lange Zeile ohne Leerzeichen darf die Diagnose nicht aufhalten. */
    @Test
    void longLinesDoNotSlowDownTheDiagnosis() throws Exception {
        Environment env = env(new HashMap<>(), null);
        StringBuilder blob = new StringBuilder();
        for (int i = 0; i < 6000; i++) {
            blob.append("/opt/x").append(i % 10).append("abc");
        }
        String log = "[ERROR] Failed to execute goal on project web: Could not resolve dependencies for project com.acme:web:jar:1.0: "
                + "The following artifacts could not be resolved: org.acme:lib:jar:1.0 (absent): Could not transfer artifact org.acme:lib:jar:1.0 "
                + "from/to central (https://repo.maven.apache.org/maven2): " + blob + "\n"
                + blob + "\n"
                + "[ERROR] error reading " + blob + "; zip END header not found\n";
        long start = System.nanoTime();
        doctor.diagnose(MavenLogParser.parse(log), env);
        long millis = (System.nanoTime() - start) / 1_000_000L;
        assertTrue(millis < 2000, "Diagnose dauerte " + millis + " ms");
    }

    /** Review #4: Netzwerkpfade aus dem Log werden nie geöffnet. */
    @Test
    void uncPathsFromTheLogAreNeverOpened() throws Exception {
        Environment env = env(new HashMap<>(), null);
        Diagnosis d = diagnose(env, "[ERROR] error reading \\\\attacker.example\\share\\evil.jar; zip END header not found");
        assertEquals("corrupt-jar", d.getRuleId());
        for (FixAction f : d.getFixes()) {
            assertTrue(!FixAction.DELETE_FILES.equals(f.getType()) && !FixAction.OPEN_FILE.equals(f.getType()), f.getType());
        }
        for (Evidence e : d.getEvidence()) {
            assertTrue(e.getFile() == null || !e.getFile().contains("attacker"), e.getFile());
        }
        assertNull(Text.localPath("\\\\attacker\\share\\x.jar"));
        assertNull(Text.localPath("//attacker/share/x.jar"));
        assertNull(Text.localPath("\\\\?\\UNC\\attacker\\share"));
        assertEquals(java.nio.file.Paths.get("/home/dev/x.jar"), Text.localPath("/home/dev/x.jar"));
        assertEquals(java.nio.file.Paths.get("pom.xml"), Text.localPath("pom.xml"));
    }

    /**
     * CI Windows: {@code a:} ist dort laufwerksrelativ, {@code toAbsolutePath()} wirft für ein fehlendes
     * Laufwerk {@code java.io.IOError} – ein Error, den BuildDoctor nicht abfängt; die Diagnose bräche ab.
     */
    @Test
    void driveRelativePathsFromTheLogAreNotLocalPaths() {
        assertNull(Text.localPath("a:"));
        assertNull(Text.localPath(" a: "));
        assertNull(Text.localPath("C:pom.xml"));
        assertNull(Text.localPath("z:..\\x.jar"));
        assertEquals(java.nio.file.Paths.get("C:/dev/pom.xml"), Text.localPath("C:/dev/pom.xml"));
        assertEquals(java.nio.file.Paths.get("C:\\dev\\pom.xml"), Text.localPath("C:\\dev\\pom.xml"));
    }

    /** Review #9: 403 und ZipException aus Tests sind keine Maven-Probleme. */
    @Test
    void failuresFromTestsDoNotBecomeRepositoryOrJarProblems() throws Exception {
        Environment env = env(new HashMap<>(), null);
        String log = String.join("\n",
                "[ERROR] Tests run: 2, Failures: 0, Errors: 2, Skipped: 0, Time elapsed: 0.1 s <<< FAILURE! -- in a.ApiIT",
                "[ERROR] a.ApiIT.read -- Time elapsed: 0.1 s <<< ERROR!",
                "org.springframework.web.reactive.function.client.WebClientResponseException$Forbidden: 403 Forbidden from GET http://localhost:8080/api",
                "[ERROR] a.ApiIT.unzip -- Time elapsed: 0.1 s <<< ERROR!",
                "java.util.zip.ZipException: invalid LOC header (bad signature)",
                "[INFO]",
                "[ERROR] Errors: ",
                "[ERROR]   ApiIT.read:12 » Forbidden 403 Forbidden from GET http://localhost:8080/api",
                "[ERROR]   ApiIT.unzip:20 » Zip invalid LOC header (bad signature)",
                "[ERROR] Tests run: 2, Failures: 0, Errors: 2, Skipped: 0",
                "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-failsafe-plugin:3.5.2:verify (default) on project a: There are test failures.");
        List<Diagnosis> all = doctor.diagnose(MavenLogParser.parse(log), env);
        assertEquals("test-failures", all.get(0).getRuleId());
        for (Diagnosis d : all) {
            assertTrue(!d.getRuleId().equals("repository-access-denied") && !d.getRuleId().equals("corrupt-jar"), d.getRuleId());
        }
    }
}
