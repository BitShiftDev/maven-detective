package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.util.ui.UIUtil;

import java.awt.Component;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Befehl und Ordner unter der Liste: Was dasteht, startet. */
public class GoalPreviewTest extends GoalPluginTestCase {

    private RunnerAndConfigurationSettings saved(String name, String directory, String... goals) {
        RunnerAndConfigurationSettings settings = configuration(goals);
        settings.setName(name);
        parameters(settings).setWorkingDirPath(root.resolve(directory).toString());
        RunManager.getInstance(getProject()).addConfiguration(settings);
        return settings;
    }

    private void openIn(String module) throws Exception {
        openFor(editor(file(module + "/src/main/java/A.java")));
    }

    /** Startet, was gewählt ist, und vergleicht die Zeile im Popup mit dem Verlauf und dem Ordner des Prozesses. */
    private String startAsShown() throws IOException {
        String command = shownCommand();
        String folder = panel.preview.folder.getToolTipText();
        assertNotNull(spoken(), command);
        enter();
        assertEquals(command, nextRun().command());
        assertEquals(folder, directory());
        return command;
    }

    public void testJedeArtVonEintragFuerJedesZiel() throws Exception {
        install("stamp-maven-plugin", "1.0", "stamp", "set");
        use("app", "stamp-maven-plugin", "1.0");
        sync(7);
        saved("Nachtlauf", "group", "clean", "verify", "-Pnightly", "-Dname=a b");
        String set = STAMP + ":1.0:set";
        String[][] expected = {
                {"verify", "mvn verify%s -o"}, {"stamp:set", "mvn " + set + "%s -o"},
                {"clean stamp:set \"-Dname=a b\" -Pci", "mvn clean " + set + " \"-Dname=a b\"%s -o -Pci"},
                {"verify -pl :core", "mvn verify -pl :core -o"}};
        for (String target : List.of(" -pl :app", " -pl :app -am", " -pl :app -amd", "")) {
            int tabs = List.of(" -pl :app", " -pl :app -am", " -pl :app -amd", "").indexOf(target);
            for (String[] e : expected) {
                openIn("app");
                for (int n = 0; n < tabs; n++) {
                    tab();
                }
                panel.search.setText(e[0]);
                assertEquals(e[1].formatted(target), startAsShown());
            }
            openIn("app");
            for (int n = 0; n < tabs; n++) {
                tab();
            }
            type("nacht");
            assertTrue(shownFolder(), shownFolder().endsWith("/group"));
            assertEquals("mvn clean verify -Pnightly \"-Dname=a b\"", startAsShown());
        }
    }

    public void testSchalterUndProfileDerIdeStehenDa() throws Exception {
        sync(7);
        general().setAlwaysUpdateSnapshots(true);
        general().setThreads("2");
        openIn("core");
        type("verify");
        assertEquals("mvn verify -pl :core -o -U -T 2", startAsShown());
        saved("Nachtlauf", "", "verify");
        openIn("core");
        type("nacht");
        startAsShown();
    }

    /** Die Zeile ist so breit wie das Popup; ganz steht der Befehl im Tooltip, mit Stellen zum Umbrechen. */
    public void testLangerBefehlMachtDasPopupNichtGroesser() throws Exception {
        sync(7);
        openIn("core");
        var before = panel.getPreferredSize();
        List<String> modules = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            modules.add(":some-long-module-name-" + i);
        }
        panel.search.setText("verify -pl " + String.join(",", modules));
        assertEquals("mvn verify -pl " + String.join(",", modules) + " -o", shownCommand());
        assertEquals(before, panel.getPreferredSize());
        String tooltip = panel.preview.command.getToolTipText();
        assertTrue(tooltip, tooltip.contains("name-0,\u200b:some") && tooltip.contains("name-49 -o"));
        panel.search.setText(panel.search.getText() + " cle");
        panel.setSize(panel.getPreferredSize());
        UIUtil.layoutRecursively(panel);
        assertTrue(panel.preview.command.getWidth() < panel.preview.command.getPreferredSize().width);
        assertTrue(panel.preview.folder.getWidth() >= panel.preview.folder.getPreferredSize().width);
        assertEquals("auch die Liste rollt nicht zur Seite", panel.list.getParent().getWidth(), panel.list.getWidth());
        assertTrue(panel.hits.getSize() > 1);
        for (int i = 0; i < panel.hits.getSize(); i++) {
            Component row = panel.list.getCellRenderer().getListCellRendererComponent(panel.list, panel.hits.getElementAt(i), i, false, false);
            assertTrue(row.getPreferredSize() + " in " + panel.list.getSize(), row.getPreferredSize().width <= panel.list.getWidth());
        }
    }

    public void testGrundStehtAnDerStelleDesBefehls() throws Exception {
        sync(7);
        openIn("core");
        panel.search.setText("verify -pl");
        assertEquals("“-pl” needs a value.", reason());
        assertNull(shownCommand());
        panel.search.setText("verify");
        assertNull(reason());
        assertEquals("mvn verify -pl :core -o", shownCommand());
    }

    public void testGeheimnisStehtNurImSuchfeld() throws Exception {
        sync(7);
        openIn("core");
        panel.search.setText("deploy -Dtoken=hunter2");
        assertEquals("mvn deploy -Dtoken=*** -pl :core -o", shownCommand());
        assertFalse(spoken(), spoken().contains("hunter2"));
        assertFalse(panel.preview.command.getToolTipText().contains("hunter2"));
        enter();
        started("Run", "deploy", "-Dtoken=hunter2", "-pl", ":core", "-o");
        assertEquals("core: deploy -Dtoken=***", service.getHistory().get(0).name());
    }

    /** Zwischen Anzeige und Enter geändert: Erst steht der neue Befehl da, dann startet er. */
    public void testGeaenderteRunKonfigurationStartetErstNachZweitemEnter() throws Exception {
        sync(7);
        RunnerAndConfigurationSettings settings = saved("Nachtlauf", "", "verify");
        openIn("core");
        type("nacht");
        assertEquals("mvn verify", shownCommand());
        parameters(settings).setGoals(List.of("clean", "deploy"));
        enter();
        settled();
        assertFalse(popup.isDisposed());
        assertEquals(List.of(), lines);
        assertEquals("mvn clean deploy", shownCommand());
        assertEquals("The run configuration has just changed. Press Enter again to start it like this.", panel.preview.hint.getText());
        assertEquals("mvn clean deploy", startAsShown());
    }

    /** Die Einstellung der IDE ändert sich, während das Popup offen ist: Es startet trotzdem, was dasteht. */
    public void testAngezeigterPlanStartetAuchNachEinerAnderenEinstellung() throws Exception {
        sync(7);
        openIn("core");
        type("verify");
        general().setAlwaysUpdateSnapshots(true);
        assertEquals("mvn verify -pl :core -o", startAsShown());
    }
}
