package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;

import java.awt.event.KeyEvent;
import java.nio.file.Files;
import java.util.List;

/** Favoriten und zuletzt benutzte Goals im Popup. */
public class GoalFavouriteTest extends GoalPluginTestCase {

    private static final List<String> COMMON = List.of("clean", "validate", "compile", "test", "package", "verify", "install", "deploy", "site");

    private void openInApp() throws Exception {
        openFor(editor(file("app/src/main/java/A.java")));
    }

    private void favourite() {
        press(GoalPanel.FAVOURITE, KeyEvent.CHAR_UNDEFINED);
    }

    private String spoken() {
        return panel.search.getAccessibleContext().getAccessibleDescription();
    }

    public void testTasteSetztUndEntferntJedeArtVonEintrag() throws Exception {
        install("stamp-maven-plugin", "1.0", "stamp", "set");
        use("app", "stamp-maven-plugin", "1.0");
        sync(7);
        RunnerAndConfigurationSettings settings = configuration("verify");
        settings.setName("Nachtlauf");
        RunManager.getInstance(getProject()).addConfiguration(settings);
        openInApp();
        for (String text : List.of("stamp:set", "nacht", "verify")) {
            panel.search.setText(text);
            favourite();
            assertEquals("schreibt nichts", text, panel.search.getText());
            assertTrue(spoken(), spoken().contains(", favorite. "));
        }
        panel.search.setText("");
        assertEquals(List.of("stamp:set", "Nachtlauf", "verify", "clean"), names().subList(0, 4));
        down();
        favourite();
        assertEquals("gewählt bleibt der Eintrag", "Nachtlauf", panel.list.getSelectedValue().entry().name());
        assertEquals(List.of("stamp:set", "verify", "Nachtlauf", "clean"), names().subList(0, 4));
        assertFalse(popup.isDisposed());

        press(GoalPanel.CLOSE, (char) 27);
        openInApp();
        assertEquals(List.of("stamp:set", "verify", "Nachtlauf", "clean"), names().subList(0, 4));
        enter();
        started("Run", STAMP + ":1.0:set", "-pl", ":app", "-o");
    }

    public void testFehlendesPluginWirdKeinFavorit() throws Exception {
        use("app", "stamp-maven-plugin", "1.0");
        sync(7);
        openInApp();
        type("stamp");
        favourite();
        assertEquals(GoalMemory.Lists.EMPTY, ProjectGoals.of(getProject()).lists());
    }

    public void testJederStartStehtDanachObenOhneSeinZiel() throws Exception {
        install("stamp-maven-plugin", "1.0", "stamp", "set");
        use("app", "stamp-maven-plugin", "1.0");
        sync(7);
        for (String text : List.of("process-classes", "stamp:set", "verify", "process-classes")) {
            openInApp();
            tab();
            type(text);
            enter();
            nextRun();
        }
        openInApp();
        assertEquals("Target: app", target());
        assertEquals(List.of("process-classes", "verify", "stamp:set", "clean"), names().subList(0, 4));
        assertTrue(spoken(), spoken().startsWith("process-classes, Phase, used recently. "));
    }

    public void testWasNichtStartetIstNichtBenutzt() throws Exception {
        openFor(editor(outsideOfEveryModule()));
        enter();
        settled();
        assertEquals(GoalMemory.Lists.EMPTY, ProjectGoals.of(getProject()).lists());
    }

    /** Die Version kommt erst mit den Modulen; wer vorher drückt, startet trotzdem die richtige. */
    public void testFruehesEnterAufEinemGemerktenPluginGoal() throws Exception {
        install("stamp-maven-plugin", "2.0", "stamp", "set");
        use("app", "stamp-maven-plugin", "2.0");
        sync(7);
        ProjectGoals.of(getProject()).toggleFavourite(SavedGoal.pluginGoal(new PluginId("org.demo", "stamp-maven-plugin", "1.0"), "set", "stamp:set"));
        open(new RunGoalAction(), editor(file("app/src/main/java/A.java")));
        assertEquals("stamp:set", names().get(0));
        enter();
        started("Run", STAMP + ":2.0:set", "-pl", ":app", "-o");
    }

    public void testDerGrundSchiebtDieListeNichtWeg() throws Exception {
        sync(7);
        ProjectGoals.of(getProject()).toggleFavourite(SavedGoal.phase("verify"));
        ProjectGoals.of(getProject()).toggleFavourite(SavedGoal.pluginGoal(new PluginId("org.demo", "stamp-maven-plugin", "1.0"),
                "set", "stamp:set"));
        openFor(editor(file("core/src/main/java/A.java")));
        panel.setSize(panel.getPreferredSize());
        panel.addNotify();   // ohne das ordnet Swing nichts an
        panel.validate();
        down();
        assertEquals("The selection does not use the plugin stamp-maven-plugin.", reason());
        assertTrue(panel.notice.getHeight() > 0 && panel.notice.getHeight() < panel.getHeight() / 4);
        assertEquals("die erste Zeile bleibt zu sehen", 0, panel.list.getVisibleRect().y);
    }

    public void testPluginDasDemModulFehltStehtGrauDaUndNenntDenGrund() throws Exception {
        install("stamp-maven-plugin", "1.0", "stamp", "set");
        use("app", "stamp-maven-plugin", "1.0");
        sync(7);
        ProjectGoals.of(getProject()).toggleFavourite(SavedGoal.pluginGoal(new PluginId("org.demo", "stamp-maven-plugin", "1.0"), "set", "stamp:set"));
        openFor(editor(file("core/src/main/java/A.java")));
        assertEquals("stamp:set", names().get(0));
        assertEquals("The selection does not use the plugin stamp-maven-plugin.", reason());
        assertEquals("stamp:set, Not available here, favorite. Target: core. The selection does not use the plugin stamp-maven-plugin.", spoken());
        enter();
        settled();
        assertFalse(popup.isDisposed());
        assertEquals(List.of(), lines);

        favourite();
        assertEquals("lässt sich entfernen", COMMON, names());
        assertEquals("clean", panel.list.getSelectedValue().entry().name());
        assertNull(reason());
    }

    /** Die Beschreibung ist gelesen: Ein zweites Öffnen fragt die Datei nicht mehr. */
    public void testBeschreibungenWerdenNichtBeiJedemOeffnenGelesen() throws Exception {
        var jar = install("stamp-maven-plugin", "1.0", "stamp", "set");
        use("app", "stamp-maven-plugin", "1.0");
        sync(7);
        openInApp();
        press(GoalPanel.CLOSE, (char) 27);
        Files.writeString(jar, "kein Archiv");
        openInApp();
        type("stamp");
        assertEquals(List.of("stamp:set"), names());
    }
}
