package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.ui.UiInterceptors;
import com.intellij.util.ui.UIUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.idea.maven.model.MavenExplicitProfiles;
import org.jetbrains.idea.maven.project.BundledMaven3;
import org.jetbrains.idea.maven.project.MavenInSpecificPath;
import org.jetbrains.idea.maven.project.MavenProjectsManager;
import org.jetbrains.idea.maven.server.MavenDistributionsCache;

import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Die Auswahl der Profile im Popup, von der Taste bis zum Prozess. */
public class GoalProfilesTest extends GoalPopupTestCase {

    private static final String OPTIONAL = "Only Maven 4 understands ?maybe. Maven 3 ignores the profile.";

    private ProfileChooser chooser;
    private JBPopup chooserPopup;

    @Override
    protected void tearDown() throws Exception {
        try {
            MavenProjectsManager.getInstance(getProject()).setExplicitProfiles(MavenExplicitProfiles.NONE);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    /** Die POM im Root hat diese Profile; ohne eigene ist es nur {@code extra} aus der Vorlage. */
    private void profiles(String... ids) throws Exception {
        StringBuilder profiles = new StringBuilder("<profiles>");
        for (String id : ids) {
            profiles.append("<profile><id>").append(id).append("</id></profile>");
        }
        write(pom(""), Files.readString(pom("")).replaceAll("<profiles>.*</profiles>", "")
                .replace("</project>", (ids.length == 0 ? "" : profiles + "</profiles>") + "</project>"));
        sync(7);
    }

    private void imported(List<String> on, List<String> off) {
        MavenProjectsManager.getInstance(getProject()).setExplicitProfiles(new MavenExplicitProfiles(on, off));
    }

    private void openIn(String module) throws Exception {
        openFor(editor(file(module + "/src/main/java/A.java")));
    }

    private void openChooser() {
        UiInterceptors.register(new UiInterceptors.UiInterceptor<>(JBPopup.class) {
            @Override
            protected void doIntercept(@NotNull JBPopup component) {
                chooserPopup = component;
                chooser = UIUtil.findComponentOfType(component.getContent(), ProfileChooser.class);
            }
        });
        press(GoalPanel.PROFILES, (char) 16);
        assertNotNull(chooser);
    }

    private void pressInChooser(KeyStroke key) {
        SwingUtilities.processKeyBindings(new KeyEvent(chooser.list, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), key.getModifiers(),
                key.getKeyCode(), KeyEvent.CHAR_UNDEFINED));
    }

    /** Stellt das Profil so oft um. */
    private void change(String profile, int times) {
        chooser.list.setSelectedValue(profile, true);
        for (int i = 0; i < times; i++) {
            pressInChooser(ProfileChooser.CHANGE);
        }
    }

    private List<String> rows() {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < chooser.list.getModel().getSize(); i++) {
            out.add(chooser.spoken(chooser.list.getModel().getElementAt(i)));
        }
        return out;
    }

    private String shownProfiles() {
        return panel.switches.profiles.getText();
    }

    /** Profile am Prozess, {@code !} davor: aus. */
    private List<String> startedProfiles() throws Exception {
        String command = shownCommand();
        enter();
        assertEquals(command, nextRun().command());
        List<String> out = new ArrayList<>();
        List<String> arguments = arguments();
        for (int i = 0; i < arguments.size(); i++) {
            if (arguments.get(i).equals("-P")) {
                out.addAll(List.of(arguments.get(i + 1).split(",")));
            } else if (arguments.get(i).startsWith("-P")) {
                out.addAll(List.of(arguments.get(i).substring(2).split(",")));
            }
        }
        return out;
    }

    /** Aus dem Import, aus dem Befehl und aus keinem von beiden, jeweils in jedem Zustand. */
    public void testJederZustandEinesProfils() throws Exception {
        profiles("a", "b", "c");
        imported(List.of("a"), List.of("b"));
        Map<String, String[]> cases = new LinkedHashMap<>();
        cases.put("clean verify", new String[] {"a", "!b", ""});
        cases.put("clean verify -P!a,b -Pc", new String[] {"!a", "b", "c"});
        for (Map.Entry<String, String[]> e : cases.entrySet()) {
            for (int profile = 0; profile < 3; profile++) {
                for (int presses = 0; presses < 4; presses++) {
                    openIn("core");
                    type(e.getKey());
                    String id = List.of("a", "b", "c").get(profile);
                    List<String> cycle = List.of("", id, "!" + id);
                    String[] expected = e.getValue().clone();
                    openChooser();
                    change(id, presses);
                    expected[profile] = cycle.get((cycle.indexOf(expected[profile]) + presses) % 3);
                    List<String> wanted = new ArrayList<>(List.of(expected));
                    wanted.removeIf(String::isEmpty);
                    List<String> started = startedProfiles();
                    started.sort(null);
                    wanted.sort(null);
                    assertEquals(e.getKey() + " " + id + " " + presses, wanted, started);
                }
            }
        }
        assertEquals(List.of("a"), new ArrayList<>(MavenProjectsManager.getInstance(getProject()).getExplicitProfiles().getEnabledProfiles()));
    }

    public void testAuswahlZeigtWasGiltUndFuehrtZurueckInsSuchfeld() throws Exception {
        profiles("ci", "dev", "slow");
        imported(List.of("dev"), List.of());
        openIn("core");
        assertEquals("Profiles: dev", shownProfiles());
        type("verify -P!ci,?fehlt");
        assertEquals("Profiles: dev, ?fehlt, !ci", shownProfiles());
        assertTrue(spoken(), spoken().contains("Profiles: dev on, ?fehlt on, ci off. Command: "));
        openChooser();
        assertEquals(List.of("ci, off", "dev, on", "slow, Maven decides", "fehlt, on"), rows());
        assertEquals("ci", chooser.list.getSelectedValue());
        change("dev", 2);
        assertEquals("Profiles: ?fehlt, !ci", shownProfiles());
        assertEquals("mvn verify -pl :core -P?fehlt,!ci", shownCommand());
        assertEquals("verify -P!ci,?fehlt", panel.search.getText());
        pressInChooser(ProfileChooser.DONE);
        assertTrue(chooserPopup.isDisposed());
        assertFalse(popup.isDisposed());

        openChooser();
        assertEquals(List.of("ci, off", "dev, Maven decides", "slow, Maven decides", "fehlt, on"), rows());
        press(GoalPanel.CLOSE, KeyEvent.CHAR_UNDEFINED);
        openIn("core");
        assertEquals("Profiles: dev", shownProfiles());
    }

    public void testEinLangerNameLaesstDenZustandImBild() throws Exception {
        profiles("kurz", "lang-" + "x".repeat(200));
        openIn("a");
        openChooser();
        chooser.setSize(chooser.getPreferredSize());
        UIUtil.layoutRecursively(chooser);
        assertTrue(chooser.list.getWidth() > 0);
        assertTrue(chooser.list.getWidth() + " in " + chooser.getWidth(), chooser.list.getWidth() <= chooser.getWidth());
    }

    /** Der Klick geht durch bis zur Liste: Die Plattform schließt die Auswahl und reicht ihn weiter. */
    public void testKlickDerDieAuswahlSchliesstStartetNichts() throws Exception {
        openIn("core");
        type("ver");
        panel.setSize(panel.getPreferredSize());
        UIUtil.layoutRecursively(panel);
        openChooser();
        chooserPopup.cancel();
        click();
        assertFalse(popup.isDisposed());
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        click();
        assertTrue(popup.isDisposed());
        nextRun();
    }

    /** Gedrückt ist die rechte Taste: Bei der linken fragt Swing nach dem Bildschirm, den es hier nicht gibt. */
    private void click() {
        mouse(MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON3);
        mouse(MouseEvent.MOUSE_CLICKED, MouseEvent.BUTTON1);
    }

    private void mouse(int id, int button) {
        panel.list.dispatchEvent(new MouseEvent(panel.list, id, System.currentTimeMillis(), 0, 5, 5, 1, false, button));
    }

    public void testUnbekanntesProfilStartetMitHinweis() throws Exception {
        openIn("core");
        type("clean verify -Pextra,nope,?maybe");
        assertEquals(List.of("Unknown profile: nope. Maven 3 only warns, Maven 4 stops.", OPTIONAL), panel.preview.notes());
        assertTrue(spoken(), spoken().endsWith("Unknown profile: nope. Maven 3 only warns, Maven 4 stops. " + OPTIONAL));
        assertEquals(List.of("extra", "nope", "?maybe"), startedProfiles());
        openIn("core");
        type("clean verify -Pextra");
        assertEquals(List.of(), panel.preview.notes());
    }

    private static String missing(String ids) {
        return "No module of this run has the profile " + ids + ". Maven 3 only warns, Maven 4 stops.";
    }

    private static String profile(String id, String content) {
        return "<profiles><profile><id>" + id + "</id>" + content + "</profile></profiles>";
    }

    /** Schreibt etwas vor das Ende der POM. */
    private void extend(String module, String content) throws Exception {
        write(pom(module), Files.readString(pom(module)).replace("</project>", content + "</project>"));
    }

    /** {@code app} braucht {@code core}, {@code g1} nur mit dem Profil {@code it}. Ein Profil kommt aus der settings.xml, eines vom externen Parent. */
    private void profilesInModules() throws Exception {
        String core = "<dependencies><dependency><groupId>test</groupId><artifactId>core</artifactId><version>1.0</version></dependency></dependencies>";
        Path repository = root.resolve("repo");
        Path settings = root.resolve("my-settings.xml");
        write(settings, "<settings><localRepository>" + repository + "</localRepository>" + profile("nursettings", "") + "</settings>");
        Path parent = repository.resolve("ext/parent/1.0/parent-1.0.pom");
        Files.createDirectories(parent.getParent());
        Files.writeString(parent, "<project><modelVersion>4.0.0</modelVersion><groupId>ext</groupId><artifactId>parent</artifactId>"
                + "<version>1.0</version><packaging>pom</packaging>" + profile("nurext", "") + "</project>");
        general().setUserSettingsFile(settings.toString());
        write(pom(""), Files.readString(pom("")).replace("<groupId>test</groupId>",
                "<parent><groupId>ext</groupId><artifactId>parent</artifactId><version>1.0</version><relativePath/></parent><groupId>test</groupId>"));
        extend("core", profile("nurcore", ""));
        extend("app", core + profile("nurapp", ""));
        extend("group/g1", profile("it", core));
    }

    /** Das falsche Maven kann kein Modell lesen; die IDE kennt dann nur, was in der POM selbst steht. Hier liest es ein echtes. */
    private void syncWithMaven() {
        general().setMavenHomeType(BundledMaven3.INSTANCE);
        sync(7);
        general().setMavenHomeType(new MavenInSpecificPath(maven.toString()));
        MavenDistributionsCache.getInstance(getProject()).cleanCaches();
    }

    /** Welche Profile der externe Parent hat, ist dann offen. Ein falscher Hinweis wäre schlimmer als ein fehlender. */
    public void testParentNichtLesbarKeinHinweis() throws Exception {
        profilesInModules();
        Files.delete(root.resolve("repo/ext/parent/1.0/parent-1.0.pom"));
        sync(7);
        openIn("app");
        type("validate -Pnurcore");
        assertEquals("mvn validate -pl :app -Pnurcore", shownCommand());
        assertEquals(List.of(), panel.preview.notes());
    }

    /** Ein Profil, das kein gebautes Modul kennt, lässt Maven 4 abbrechen. Mit dem Ziel wechselt auch der Hinweis. */
    public void testProfilEinesAnderenModuls() throws Exception {
        profilesInModules();
        sync(7);
        openIn("app");
        type("validate -Pnurcore");
        assertEquals("mvn validate -pl :app -Pnurcore", shownCommand());
        assertEquals(List.of(missing("nurcore")), panel.preview.notes());
        assertTrue(spoken(), spoken().endsWith(missing("nurcore")));
        List<List<String>> notes = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            tab();
            notes.add(panel.preview.notes());
        }
        // mit benötigten, mit abhängigen, ganzer Build und wieder nur das Modul
        assertEquals(List.of(List.of(), List.of(missing("nurcore")), List.of(), List.of(missing("nurcore"))), notes);

        openChooser();
        assertTrue(rows().toString(), rows().containsAll(List.of("nurcore, on", "nurapp, Maven decides")));
        change("nurcore", 1);
        assertEquals("auch ausgeschaltet", List.of(missing("nurcore")), panel.preview.notes());
        change("nurcore", 1);
        assertEquals(List.of(), panel.preview.notes());
        change("nurcore", 1);
        pressInChooser(ProfileChooser.DONE);
        assertEquals(List.of("nurcore"), startedProfiles());
    }

    public void testGetippteAuswahlUndGeerbteProfile() throws Exception {
        profilesInModules();
        syncWithMaven();
        openIn("app");
        for (String fine : List.of("-Pnurapp", "-Pnurext", "-Pnursettings", "-Pextra", "-Pnurcore -pl :core", "-Pnurcore -am",
                "-Pnurcore -pl !:app", "-Pnurcore -f core", "-Pnurcore -pl :g1 -am", "-Pnurcore -s other.xml", "-P?maybe -pl :app", "-P!?maybe")) {
            panel.search.setText("");
            type("validate " + fine);
            assertEquals(fine, fine.contains("?") ? List.of(OPTIONAL) : List.of(), panel.preview.notes());
        }
        panel.search.setText("");
        type("validate -N -Pnurext,nurcore,nurapp");
        assertEquals(List.of(missing("nurcore")), panel.preview.notes());
        panel.search.setText("");
        type("validate -pl :core -amd -Pnurcore,nurapp,it");
        assertEquals(List.of(), panel.preview.notes());
        panel.search.setText("");
        type("validate -f core -P!nurapp");
        assertEquals(List.of(missing("nurapp")), panel.preview.notes());
    }

    public void testOhneProfileUndMitFuenfzig() throws Exception {
        profiles();
        openIn("core");
        assertEquals("Profiles: none", shownProfiles());
        openChooser();
        assertEquals(List.of(), rows());
        assertEquals("The project has no profiles.", chooser.list.getEmptyText().getText());
        pressInChooser(ProfileChooser.CHANGE);
        pressInChooser(ProfileChooser.DONE);

        String[] many = new String[50];
        for (int i = 0; i < many.length; i++) {
            many[i] = "profile-" + (i + 10);
        }
        profiles(many);
        openIn("core");
        int width = panel.getPreferredSize().width;
        openChooser();
        assertEquals(50, rows().size());
        assertEquals(10, chooser.list.getVisibleRowCount());
        for (String id : many) {
            change(id, 1);
        }
        assertEquals("Das Popup wird nicht breiter", width, panel.getPreferredSize().width);
        assertEquals(50, startedProfiles().size());
    }
}
