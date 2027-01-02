package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import org.jetbrains.idea.maven.execution.MavenRunner;
import org.jetbrains.idea.maven.execution.MavenRunnerSettings;
import org.jetbrains.idea.maven.project.MavenGeneralSettings;

import javax.swing.KeyStroke;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static io.github.bitshiftdev.mavendetective.idea.LaunchSwitch.OFFLINE;
import static io.github.bitshiftdev.mavendetective.idea.LaunchSwitch.SKIP_TESTS;
import static io.github.bitshiftdev.mavendetective.idea.LaunchSwitch.UPDATE_SNAPSHOTS;

/** Die Schalter im Popup, von der Taste bis zum Prozess. */
public class GoalSwitchesTest extends GoalPopupTestCase {

    private static final Map<LaunchSwitch, String> FLAGS = Map.of(SKIP_TESTS, "-DskipTests", OFFLINE, "-o", UPDATE_SNAPSHOTS, "-U");
    private static final Map<LaunchSwitch, List<String>> TEXTS = Map.of(SKIP_TESTS, List.of("Tests: on", "Tests: off"),
            OFFLINE, List.of("Online", "Offline"), UPDATE_SNAPSHOTS, List.of("Snapshots: normal", "Snapshots: update"));

    private void openIn(String module) throws Exception {
        openFor(editor(file(module + "/src/main/java/A.java")));
    }

    private void flip(LaunchSwitch s) {
        KeyStroke key = GoalPanel.SWITCHES.get(s);
        press(key, (char) (key.getKeyCode() - '@'));   // so meldet das Betriebssystem Ctrl mit einem Buchstaben
    }

    private String shown(LaunchSwitch s) {
        return panel.switches.link(s).getText();
    }

    private void configure(LaunchSwitch s, boolean on) {
        switch (s) {
            case SKIP_TESTS -> MavenRunner.getInstance(getProject()).getSettings().setSkipTests(on);
            case OFFLINE -> general().setWorkOffline(on);
            case UPDATE_SNAPSHOTS -> general().setAlwaysUpdateSnapshots(on);
        }
    }

    /** Anzeige, Befehl und Argumente sagen dasselbe, und die Einstellungen der IDE bleiben. */
    public void testJederSchalterInBeidenRichtungen() throws Exception {
        for (LaunchSwitch s : LaunchSwitch.values()) {
            for (boolean configured : new boolean[] {false, true}) {
                configure(s, configured);
                MavenGeneralSettings general = general().clone();
                MavenRunnerSettings runner = MavenRunner.getInstance(getProject()).getSettings().clone();
                for (String typed : List.of("clean verify", "clean verify " + FLAGS.get(s))) {
                    for (int presses = 0; presses < 3; presses++) {
                        openIn("core");
                        boolean on = configured || typed.endsWith(FLAGS.get(s));
                        type(typed);
                        assertEquals(typed, TEXTS.get(s).get(on ? 1 : 0), shown(s));
                        for (int i = 0; i < presses; i++) {
                            flip(s);
                            on = !on;
                            assertEquals(typed, TEXTS.get(s).get(on ? 1 : 0), shown(s));
                        }
                        assertEquals("keine Taste schreibt ins Feld", typed, panel.search.getText());
                        String command = shownCommand();
                        assertEquals(command, on, List.of(command.split(" ")).contains(FLAGS.get(s)));
                        enter();
                        assertEquals(command, nextRun().command());
                        List<String> expected = new ArrayList<>(List.of("clean", "verify", "-pl", ":core"));
                        if (on) {
                            expected.add(typed.endsWith(FLAGS.get(s)) ? 2 : 4, FLAGS.get(s));
                        }
                        List<String> arguments = arguments();
                        assertEquals(expected, arguments.subList(arguments.indexOf("clean"), arguments.size()));
                        assertEquals("nur einmal", on ? 1 : 0, Collections.frequency(arguments, FLAGS.get(s)));
                    }
                }
                assertEquals(general, general());
                assertEquals(runner, MavenRunner.getInstance(getProject()).getSettings());
                configure(s, false);
            }
        }
    }

    public void testNachDemOeffnenGiltWiederDieEinstellungUndDerFavoritBleibt() throws Exception {
        openIn("core");
        type("clean verify");
        for (LaunchSwitch s : LaunchSwitch.values()) {
            flip(s);
        }
        press(GoalPanel.FAVOURITE, (char) 4);
        assertEquals("mvn clean verify -pl :core -DskipTests -o -U", shownCommand());
        enter();
        nextRun();
        assertEquals(List.of("clean verify"), texts(ProjectGoals.of(getProject()).lists().favourites()));
        openIn("core");
        assertTrue(chosen(), chosen().startsWith("clean verify, Command, favorite"));
        assertEquals("Tests: on. Online. Snapshots: normal. Profiles: Maven decides", panel.switches.spoken());
        assertEquals("mvn clean verify -pl :core", shownCommand());
    }

    private static List<String> texts(List<SavedGoal> goals) {
        List<String> out = new ArrayList<>();
        for (SavedGoal g : goals) {
            out.add(g.value());
        }
        return out;
    }

    public void testWahlBleibtBeimWeitertippenUndGiltFuerJedenEintrag() throws Exception {
        openIn("core");
        flip(OFFLINE);
        type("ver");
        assertEquals("mvn verify -pl :core -o", shownCommand());
        tab();
        assertEquals("mvn verify -pl :core -am -o", shownCommand());
        assertTrue(spoken(), spoken().contains("Target: core with required modules. Tests: on. Offline. Snapshots: normal. Profiles: Maven decides. Command: "));
        panel.search.setText("verify -nsu");
        assertEquals("Snapshots: never update", shown(UPDATE_SNAPSHOTS));
        flip(UPDATE_SNAPSHOTS);
        assertEquals("mvn verify -pl :core -am -o -U", shownCommand());
    }

    public void testTastenVorDemErgebnisDesHintergrundsGelten() throws Exception {
        general().setAlwaysUpdateSnapshots(true);
        open(new RunGoalAction(), editor(file("core/src/main/java/A.java")));
        assertNull(panel.switches.spoken());
        flip(OFFLINE);
        flip(SKIP_TESTS);
        flip(SKIP_TESTS);
        flip(UPDATE_SNAPSHOTS);
        type("pack");
        enter();
        flip(SKIP_TESTS);   // nach dem Enter zählt nichts mehr
        started("Run", "package", "-pl", ":core", "-o");
    }

    public void testKlickStelltUm() throws Exception {
        openIn("core");
        panel.switches.link(SKIP_TESTS).doClick();
        assertEquals("Tests: off", shown(SKIP_TESTS));
        assertFalse(panel.switches.link(SKIP_TESTS).isFocusable());
    }

    public void testBeiEinerRunKonfigurationWirkenSieNicht() throws Exception {
        RunnerAndConfigurationSettings saved = configuration("verify");
        saved.setName("Nightly");
        RunManager.getInstance(getProject()).addConfiguration(saved);
        openIn("core");
        flip(SKIP_TESTS);
        type("nightly");
        assertEquals("Nightly, Run configuration", chosen());
        assertEquals("mvn verify", shownCommand());
        assertEquals(List.of("Switches and profiles do not apply to run configurations. They start as they are saved."), panel.preview.notes());
        enter();
        assertEquals("mvn verify", nextRun().command());
        assertFalse(arguments().contains("-DskipTests"));
    }

    public void testMavenConfigGiltUndDasPopupSagtEs() throws Exception {
        write(root.resolve(".mvn/maven.config"), "-o\n-DskipTests\n");
        openIn("core");
        type("verify");
        assertEquals("Tests: off. Offline. Snapshots: normal. Profiles: Maven decides", panel.switches.spoken());
        assertEquals(List.of(), panel.preview.notes());
        flip(SKIP_TESTS);
        flip(OFFLINE);
        assertEquals("Tests: on. Offline. Snapshots: normal. Profiles: Maven decides", panel.switches.spoken());
        assertEquals("mvn verify -pl :core -DskipTests=false", shownCommand());
        assertEquals(List.of("“-o” is in .mvn/maven.config. Maven always reads that, so it cannot be turned off here."), panel.preview.notes());
    }
}
