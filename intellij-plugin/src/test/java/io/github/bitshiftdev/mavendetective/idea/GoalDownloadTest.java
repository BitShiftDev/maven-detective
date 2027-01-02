package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.testFramework.PlatformTestUtil;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Plugin, das im lokalen Repository fehlt: Erst der Nutzer verlangt den Download, und er kann ihn abbrechen. */
public class GoalDownloadTest extends GoalPluginTestCase {

    private static final String MISSING = "stamp-maven-plugin";

    /** Maven lädt mit diesem Skript; {@code $repo} ist das lokale Repository, {@code $remote} ein fertiges daneben. */
    private void downloadsWith(String script) throws IOException {
        Path mvn = maven.resolve("bin/mvn");
        String run = Files.readString(mvn).replace("#!/bin/sh\n", "");
        Files.writeString(mvn, """
                #!/bin/sh
                case "$*" in *maven-dependency-plugin*)
                  printf '%%s\\n' "$@" > '%s'
                  repo='%s'; remote='%s'
                  %s
                esac
                """.formatted(downloadArguments(), repo, remote(), script) + run);
    }

    private Path downloadArguments() {
        return maven.resolve("download");
    }

    private Path remote() {
        return root.resolve("ready");
    }

    /** Plugin in {@code app}, das Maven laden könnte. */
    private void missingPlugin(String version) throws IOException {
        Files.createDirectories(repo);
        install(MISSING, "1.0", "stamp", "set", "show");
        Files.createDirectories(remote());
        Files.move(repo.resolve("org"), remote().resolve("org"));
        use("app", MISSING, version);
        sync(7);
    }

    private void search(String text) throws Exception {
        openFor(editor(file("app/src/main/java/A.java")));
        type(text);
    }

    private void downloaded() {
        PlatformTestUtil.waitWithEventsDispatching("Download", () -> !panel.isDownloading(), 30);
    }

    public void testOhneEnterKeinProzess() throws Exception {
        downloadsWith("exit 1");
        missingPlugin("1.0");
        search("stamp");
        assertEquals(List.of(MISSING), names());
        assertEquals("Plugin stamp-maven-plugin 1.0 is not downloaded, Enter: Download. Target: app. "
                        + "Tests: on. Offline. Snapshots: normal. Profiles: Maven decides",
                panel.search.getAccessibleContext().getAccessibleDescription());
        down();
        tab();
        press(GoalPanel.CLOSE, (char) 27);
        settled();
        assertTrue(popup.isDisposed());
        assertFalse(Files.exists(downloadArguments()));
        assertEquals(List.of(), lines);
    }

    public void testNachDemLadenStehenDieGoalsDa() throws Exception {
        downloadsWith("cp -r \"$remote/org\" \"$repo/\"; exit 0");
        missingPlugin("1.0");
        search("stamp-maven-plugin");
        enter();
        assertTrue(panel.isDownloading());
        assertEquals("Downloading plugin stamp-maven-plugin…", reason());
        assertTrue(panel.cancelLink.isVisible());
        downloaded();
        assertNull(reason());
        assertFalse(panel.cancelLink.isVisible());
        assertEquals("stamp-maven-plugin", panel.search.getText());
        assertEquals(List.of("stamp:set", "stamp:show"), names());
        List<String> arguments = Files.readAllLines(downloadArguments());
        assertTrue(arguments.toString(), arguments.containsAll(List.of("-Dartifact=" + STAMP + ":1.0", "-Dmaven.repo.local=" + repo)));
        enter();
        started("Run", STAMP + ":1.0:set", "-pl", ":app", "-o");
    }

    public void testOhneVersionKommtDieNeueste() throws Exception {
        downloadsWith("cp -r \"$remote/org\" \"$repo/\"; exit 0");
        missingPlugin(null);
        search("stamp");
        assertEquals("Plugin stamp-maven-plugin is not downloaded, Enter: Download. Target: app. "
                        + "Tests: on. Offline. Snapshots: normal. Profiles: Maven decides",
                panel.search.getAccessibleContext().getAccessibleDescription());
        enter();
        downloaded();
        assertTrue(Files.readAllLines(downloadArguments()).contains("-Dartifact=" + STAMP + ":RELEASE"));
        enter();
        started("Run", STAMP + ":1.0:set", "-pl", ":app", "-o");
    }

    public void testFehlerStehtImPopupUndEinZweiterVersuchGeht() throws Exception {
        downloadsWith("echo '[ERROR] BUILD FAILURE'; "
                + "echo '[ERROR] Failed to execute goal org.apache.maven.plugins:maven-dependency-plugin:3.8.1:get (default-cli) "
                + "on project fetch: No route to https://user:geheim@repo.example.com -> [Help 1]'; "
                + "echo '[ERROR] Re-run Maven using the -X switch to enable full debug logging.'; exit 1");
        missingPlugin("1.0");
        search("stamp");
        enter();
        downloaded();
        String error = reason();
        assertNotNull(error);
        assertTrue(error, error.startsWith("Plugin stamp-maven-plugin could not be downloaded: No route to https://"));
        assertFalse(error, error.contains("geheim"));
        assertFalse(popup.isDisposed());
        assertEquals(List.of(MISSING), names());

        type("x");
        assertNull("gehört nur zu diesem Plugin", reason());
        panel.search.setText("stamp");
        assertEquals(error, reason());

        Files.writeString(maven.resolve("bin/mvn"), "#!/bin/sh\ncp -r '" + remote().resolve("org") + "' '" + repo + "/'\n");
        enter();
        downloaded();
        assertNull(reason());
        assertEquals(List.of("stamp:set", "stamp:show"), names());
    }

    public void testGeladenesOhneBeschreibungSagtDas() throws Exception {
        downloadsWith("exit 0");
        missingPlugin("1.0");
        search("stamp");
        enter();
        downloaded();
        assertEquals("Plugin stamp-maven-plugin is in the local repository now, but does not describe its goals.", reason());
    }

    public void testEscBrichtDenDownloadAbUndErstDanachSchliesstEs() throws Exception {
        downloadsWith("echo $$ > \"$repo/pid\"; sleep 60; exit 0");
        missingPlugin("1.0");
        search("stamp");
        enter();
        ProcessHandle process = process();
        press(GoalPanel.CLOSE, (char) 27);
        assertFalse(panel.isDownloading());
        assertNull(reason());
        assertFalse(popup.isDisposed());
        assertEnds(process);
        assertEquals(List.of(MISSING), names());
        press(GoalPanel.CLOSE, (char) 27);
        assertTrue(popup.isDisposed());
    }

    public void testSchliessenBeendetDenDownload() throws Exception {
        downloadsWith("echo $$ > \"$repo/pid\"; sleep 60; exit 0");
        missingPlugin("1.0");
        search("stamp");
        enter();
        ProcessHandle process = process();
        popup.cancel();
        assertEnds(process);
    }

    private ProcessHandle process() throws IOException {
        Path pid = repo.resolve("pid");
        PlatformTestUtil.waitWithEventsDispatching("Maven", () -> {
            try {
                return Files.exists(pid) && !Files.readString(pid).isBlank();
            } catch (IOException e) {
                return false;
            }
        }, 30);
        return ProcessHandle.of(Long.parseLong(Files.readString(pid).trim())).orElseThrow();
    }

    private static void assertEnds(ProcessHandle process) {
        PlatformTestUtil.waitWithEventsDispatching("Maven läuft noch", () -> !process.isAlive(), 10);
    }
}
