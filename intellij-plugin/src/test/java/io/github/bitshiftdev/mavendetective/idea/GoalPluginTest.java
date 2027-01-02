package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.wm.ToolWindowId;

import java.util.List;

/** Goals von Plugins im Popup, bis zum Prozess. */
public class GoalPluginTest extends GoalPluginTestCase {

    private static final String SET = STAMP + ":1.0:set";

    public void testPluginNurImUntermodulStartetFuerJedesZiel() throws Exception {
        install("stamp-maven-plugin", "1.0", "stamp", "set", "show-all");
        use("app", "stamp-maven-plugin", "1.0");
        sync(7);
        String[][] expected = {{"Target: app", SET, "-pl", ":app", "-o"},
                {"Target: app with required modules", SET, "-pl", ":app", "-am", "-o"},
                {"Target: app with dependent modules", SET, "-pl", ":app", "-amd", "-o"},
                {"Target: root, all modules", SET, "-o"}};
        for (int i = 0; i < expected.length; i++) {
            openFor(editor(file("app/src/main/java/A.java")));
            assertEquals("ohne Suchtext erst, wenn es benutzt ist", i > 0, names().contains("stamp:set"));
            type("stamp:set");
            for (int n = 0; n < i; n++) {
                tab();
            }
            assertEquals(expected[i][0], target());
            assertEquals(List.of("stamp:set"), names());
            enter();
            started("Run", List.of(expected[i]).subList(1, expected[i].length).toArray(new String[0]));
            BuildDoctorService.Run finished = service.getHistory().get(0);
            assertEquals(expected[i][0].substring("Target: ".length()) + ": stamp:set", finished.name());
            assertTrue(finished.command(), finished.command().contains(SET));
        }
    }

    public void testZweiModuleAufEinmal() throws Exception {
        install("stamp-maven-plugin", "1.0", "stamp", "set");
        use("app", "stamp-maven-plugin", "1.0");
        sync(7);
        openFor(selected(ToolWindowId.PROJECT_VIEW, pomFile("core"), pomFile("app")));
        type("stamp");
        assertEquals(List.of("stamp:set"), names());
        enter();
        started("Run", SET, "-pl", ":core,:app", "-o");
    }

    public void testNurPluginsDerGewaehltenModule() throws Exception {
        install("stamp-maven-plugin", "1.0", "stamp", "set");
        use("app", "stamp-maven-plugin", "1.0");
        sync(7);
        openFor(editor(file("core/src/main/java/A.java")));
        type("stamp");
        assertEquals(List.of(), names());
    }

    public void testVerschiedeneVersionenStehenEinzelnDa() throws Exception {
        install("stamp-maven-plugin", "1.0", "stamp", "set");
        install("stamp-maven-plugin", "2.0", "stamp", "set");
        use("app", "stamp-maven-plugin", "1.0");
        use("core", "stamp-maven-plugin", "2.0");
        sync(7);
        openFor(selected(ToolWindowId.PROJECT_VIEW, pomFile("core"), pomFile("app")));
        type("stamp");
        assertEquals(List.of("stamp:set", "stamp:set"), names());
        down();
        assertEquals("stamp:set, Plugin “stamp 1.0”. Target: core, app. Tests: on. Offline. Snapshots: normal. Profiles: Maven decides. Command: mvn org.demo:stamp-maven-plugin:1.0:set -pl :core,:app -o. Folder: " + shownFolder(), spoken());
        enter();
        started("Run", SET, "-pl", ":core,:app", "-o");
    }

    /** Ohne Modul bestimmt der gewählte Build, welche Plugins es gibt. */
    public void testPluginsDesGewaehltenBuilds() throws Exception {
        install("stamp-maven-plugin", "1.0", "stamp", "set");
        use("outside", "stamp-maven-plugin", "1.0");
        sync(7);
        openFor(editor(outsideOfEveryModule()));
        type("stamp");
        assertEquals(List.of("stamp:set"), names());
        tab();
        assertEquals("Target: root, all modules", target());
        assertEquals(List.of(), names());
        tab();
        assertEquals("Target: outside", target());
        assertEquals(List.of("stamp:set"), names());
    }

    /** Die POM nennt keine Version: Es gilt die, die Maven gewählt hat. */
    public void testPluginOhneVersion() throws Exception {
        install("stamp-maven-plugin", "1.0", "stamp", "set");
        use("app", "stamp-maven-plugin", null);
        sync(7);
        openFor(editor(file("app/src/main/java/A.java")));
        type("stamp");
        assertEquals(List.of("stamp:set"), names());
        enter();
        started("Run", SET, "-pl", ":app", "-o");
    }
}
