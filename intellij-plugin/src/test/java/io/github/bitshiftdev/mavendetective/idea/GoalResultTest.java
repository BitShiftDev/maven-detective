package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.testFramework.PlatformTestUtil;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Das letzte Ergebnis am Eintrag, vom Prozess bis ins Popup. */
public class GoalResultTest extends GoalPopupTestCase {

    private void openIn(String module) throws Exception {
        openFor(editor(file(module + "/src/main/java/A.java")));
    }

    private void close() {
        press(GoalPanel.CLOSE, (char) 27);
    }

    /** Dauer hängt am Rechner: Sie wird zu {@code n s}. */
    private static String withoutDuration(String text) {
        return text.replaceAll("(< )?\\d+ s$", "n s");
    }

    private void finish(int code) throws Exception {
        exitCode(code);
        enter();
        nextRun();
    }

    public void testErgebnisGehoertZuZielUndModul() throws Exception {
        openIn("core");
        type("verify");
        assertEquals("verify, Phase", chosen());
        finish(0);
        openIn("core");
        type("verify");
        tab();
        tab();
        tab();
        assertEquals("Target: root, all modules", target());
        finish(1);

        openIn("core");
        type("verify");
        assertEquals("verify, Phase, used recently, last run green, n s", withoutDuration(chosen()));
        assertTrue(spoken(), spoken().contains("last run green, "));
        tab();
        assertEquals("verify, Phase, used recently", chosen());
        tab();
        tab();
        assertEquals("verify, Phase, used recently, last run red, n s", withoutDuration(chosen()));
        assertTrue(spoken(), spoken().contains("last run red, "));
        close();
        openIn("app");
        type("verify");
        assertEquals("verify, Phase, used recently", chosen());
        press(GoalPanel.PREVIOUS_TARGET, '\t');
        assertEquals("der ganze Build ist derselbe", "verify, Phase, used recently, last run red, n s", withoutDuration(chosen()));
    }

    public void testAbgebrochenerLaufAendertNichts() throws Exception {
        openIn("core");
        type("verify");
        finish(0);
        String before = ProjectGoals.results(getProject()).all().toString();
        Files.writeString(maven.resolve("bin/mvn"), "#!/bin/sh\necho läuft > '" + maven + "/running'\nexec sleep 60\n");
        openIn("core");
        type("verify");
        enter();
        PlatformTestUtil.waitWithEventsDispatching("Start", () -> Files.exists(maven.resolve("running")), 30);
        handlers.get(handlers.size() - 1).destroyProcess();
        PlatformTestUtil.waitWithEventsDispatching("Abbruch", () -> handlers.get(handlers.size() - 1).isProcessTerminated()
                && !service.isRunning(), 30);
        assertEquals(before, ProjectGoals.results(getProject()).all().toString());
    }

    /** Endet ein Lauf, solange das Popup wieder offen ist, erfährt man es dort. */
    public void testErgebnisKommtInsOffenePopup() throws Exception {
        openIn("core");
        type("verify");
        enter();
        openIn("core");
        type("verify");
        nextRun();
        assertEquals("verify, Phase, used recently, last run red, n s", withoutDuration(chosen()));
        assertTrue(spoken(), spoken().contains("last run red, "));
    }

    private RunnerAndConfigurationSettings nightly() {
        RunnerAndConfigurationSettings settings = configuration("clean", "verify");
        settings.setName("Nightly");
        RunManager.getInstance(getProject()).addConfiguration(settings);
        return settings;
    }

    /** Auch gestartet über die IDE, und für jedes Ziel gleich. */
    public void testRunKonfiguration() throws Exception {
        RunnerAndConfigurationSettings settings = nightly();
        exitCode(0);
        start(settings);
        openIn("core");
        type("nightly");
        assertEquals("Nightly, Run configuration, last run green, n s", withoutDuration(chosen()));
        tab();
        assertEquals("Nightly, Run configuration, last run green, n s", withoutDuration(chosen()));
        finish(1);
        openIn("app");
        type("nightly");
        assertEquals("Nightly, Run configuration, used recently, last run red, n s", withoutDuration(chosen()));
    }

    public void testNeuBauenNachEinemFixZaehlt() throws Exception {
        openIn("core");
        type("verify");
        finish(1);
        for (String[] changed : new String[][] {{}, {"args", "-U"}}) {
            exitCode(0);
            fix("Fix", changed);
            assertEquals(List.of(true), greens());
            exitCode(1);
            fix("Fix", changed);
            assertEquals(List.of(false), greens());
        }
        assertTrue(arguments().contains("-U"));
        assertEquals("core: verify", service.getHistory().get(0).name());
    }

    public void testNeuBauenEinerRunKonfigurationZaehltFuerSie() throws Exception {
        RunnerAndConfigurationSettings settings = nightly();
        start(settings);
        exitCode(0);
        fix("Fix", "args", "-U");
        assertEquals(List.of(true), greens());
        assertEquals("Maven.Nightly", ProjectGoals.results(getProject()).all().get(0).run().goal().value());
        assertFalse("der Name nennt wie bisher die Goals", "Nightly".equals(service.getHistory().get(0).name()));
    }

    /** Was nicht aus dem Popup kommt und niemand gespeichert hat, gehört zu keinem Eintrag. */
    public void testAndereLaeufeZaehlenNicht() throws Exception {
        start(configuration("verify"));
        assertEquals(List.of(), greens());
    }

    private List<Boolean> greens() {
        List<Boolean> out = new ArrayList<>();
        for (GoalResults.Result r : ProjectGoals.results(getProject()).all()) {
            out.add(r.green());
        }
        return out;
    }
}
