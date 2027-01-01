package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.ui.ComboBox;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBList;
import com.intellij.util.ui.UIUtil;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.idea.DependencyViews.Kind;

import java.awt.Component;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** „Entfernen“ und „Version festlegen“ vom Kontextmenü bis zur geschriebenen POM. */
public class RemoveAndSetVersionTest extends ChangeTestCase {

    private RemovePanel removal(DepNode dependency) {
        return settled(new RemovePanel(getProject(), new ChangePanel.Target(app, dependency.ga()), dependency, host()));
    }

    private VersionPanel version() {
        return settled(new VersionPanel(getProject(), new ChangePanel.Target(app, LIB), host()));
    }

    private static void type(VersionPanel panel, String version) {
        panel.versions().getEditor().setItem(version);
        settle(panel);
    }

    private static List<String> offered(VersionPanel panel) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < panel.versions().getItemCount(); i++) {
            out.add(panel.versions().getItemAt(i));
        }
        return out;
    }

    /** {@code app → a → x → lib:1} und {@code app → b → lib:2}: Maven nimmt die nähere 2. */
    private void conflict() throws Exception {
        repoPom("org.b", "b", "1", "org.lib:lib:2");
        repoPom("org.lib", "lib", "2");
    }

    public void testEntfernenNenntStelleUndNeuenWeg() throws Exception {
        module(ModelProject.dep("org.a:a:1") + ModelProject.dep("org.lib:lib:2"));
        repoPom("org.lib", "lib", "2");

        RemovePanel panel = removal(new DepNode("org.lib", "lib", "jar", null, "2", "compile"));

        contains(text(panel), "org.lib:lib steht in app/pom.xml, Zeile ");
        contains(text(panel), "org.lib:lib wechselt von 2 auf 1, über org.a:a:1");
        assertFalse(text(panel), text(panel).contains("dependencyManagement"));
        assertEquals(1, FixRunner.editPoms(getProject(), panel.change(), "Test", FixRunner.Then.SHOW_CHANGE));
        assertFalse(Files.readString(app).contains("<artifactId>lib</artifactId>"));
        contains(Files.readString(app), "<artifactId>a</artifactId>");
        assertEquals(List.of(vf(app)), reimported);
    }

    /** Bliebe eine stehen, gälte danach sie. */
    public void testDoppeltDeklarierteDependencyVerschwindetGanz() throws Exception {
        repoPom("org.b", "b", "2");
        module(ModelProject.dep("org.b:b:2") + ModelProject.dep("org.a:a:1") + ModelProject.dep("org.b:b:1"));

        RemovePanel panel = removal(tree().getChildren().get(1));

        contains(text(panel), "org.b:b:1 fällt weg.");
        assertEquals(2, FixRunner.editPoms(getProject(), panel.change(), "Test", FixRunner.Then.SHOW_CHANGE));
        assertFalse(Files.readString(app).contains("<artifactId>b</artifactId>"));
        contains(Files.readString(app), "<artifactId>a</artifactId>");
    }

    public void testEintragImDependencyManagementBleibtStehen() throws Exception {
        String managed = "<dependencyManagement><dependencies>" + ModelProject.dep("org.b:b:1") + "</dependencies></dependencyManagement>";
        write(app, Files.readString(app).replace("</project>", managed + "</project>"));

        RemovePanel panel = removal(tree().getChildren().get(1));

        contains(text(panel), "Der Eintrag im dependencyManagement bleibt stehen.");
        assertEquals(1, FixRunner.editPoms(getProject(), panel.change(), "Test", FixRunner.Then.SHOW_CHANGE));
        contains(Files.readString(app), managed);
    }

    public void testEntfernenImParentNenntJedesModul() throws Exception {
        parent(ModelProject.dep("org.a:a:1"));
        module("");

        RemovePanel panel = removal(tree().getChildren().get(0));

        contains(text(panel), "org.a:a steht in " + root.getFileName() + "/pom.xml, Zeile ");
        contains(text(panel), "Modul app org.a:a:1 fällt weg.");
        contains(text(panel), "Modul parent org.a:a:1 fällt weg.");
    }

    public void testImProfilWirdNichtsEntferntSondernDieStelleGeoeffnet() throws Exception {
        module("");
        write(app, Files.readString(app).replace("</project>", """
                  <profiles><profile><id>extra</id><activation><activeByDefault>true</activeByDefault></activation>
                  <dependencies>
                %s  </dependencies></profile></profiles>
                </project>""".formatted(ModelProject.dep("org.a:a:1"))));

        RemovePanel panel = removal(tree().getChildren().get(0));

        contains(text(panel), "Steht im Profil extra von app.");
        assertNull(panel.change());
        UIUtil.findComponentOfType(panel.component(), ActionLink.class).doClick();
        contains(opened.toString(), "app/pom.xml:");
    }

    public void testWasNichtInDenPomsStehtEndetMitMeldung() {
        RemovePanel panel = removal(node("org.gone", "gone"));
        contains(text(panel), "In den POMs von app findet sich keine direkte Dependency org.gone:gone.");
        assertNull(panel.change());
    }

    public void testVersionenZurAuswahlUndStelleMitGrund() throws Exception {
        conflict();

        VersionPanel panel = version();

        assertEquals(List.of("2", "1"), offered(panel));
        contains(text(panel), "Für org.lib:lib gilt in app heute Version 2.");
        contains(text(panel), "Version 2 gilt schon.");
        assertNull(panel.change());

        type(panel, "1");

        contains(text(panel), "<dependencyManagement> mit org.lib:lib:1 angelegt (" + root.getFileName() + "/pom.xml:");
        contains(text(panel), "Kommt nur transitiv");
        contains(text(panel), "org.b:b:1 verlangt aber 2");
        assertTrue("unter der verlangten Version erscheint die Vorschau immer", panel.change().needsPreview());
        assertEquals(1, FixRunner.editPoms(getProject(), panel.change(), "Test", FixRunner.Then.SHOW_CHANGE));
        contains(Files.readString(root.resolve("pom.xml")), "<dependencyManagement>");
        assertEquals(List.of(vf(root.resolve("pom.xml"))), reimported);
    }

    public void testFreieEingabe() throws Exception {
        conflict();
        repoPom("org.lib", "lib", "3");
        VersionPanel panel = version();

        panel.versions().getEditor().setItem("3");
        assertNull("solange getippt wird, lässt sich nichts anwenden", panel.change());
        assertTrue(panel.isRunning());
        settle(panel);
        contains(text(panel), "org.lib:lib wechselt von 2 auf 3");
        assertFalse(panel.change().needsPreview());

        for (String wrong : List.of("", "[1,2)", "${lib.version}", "1 2", "<b>")) {
            type(panel, wrong);
            contains(text(panel), "Bitte eine feste Version eingeben");
            assertNull(wrong, panel.change());
        }
    }

    /** {@code b} verlangt 4, direkt steht 2: Eine höhere Version löst den Konflikt nicht, macht ihn aber nicht neu. */
    public void testBestehenderKonfliktGiltNichtAlsNeu() throws Exception {
        repoPom("org.b", "b", "1", "org.lib:lib:4");
        for (String v : List.of("2", "3", "4")) {
            repoPom("org.lib", "lib", v);
        }
        module(ModelProject.dep("org.b:b:1") + ModelProject.dep("org.lib:lib:2"));
        VersionPanel panel = version();

        type(panel, "3");
        contains(text(panel), "• Der Konflikt bleibt bestehen: org.lib:lib: org.b:b:1 verlangt 4, im Classpath landet 3");
        assertFalse(panel.change().needsPreview());

        type(panel, "1");
        contains(text(panel), "Bestehender Konflikt verschärft sich (bisher 4 verlangt, 2 im Classpath): org.lib:lib: org.b:b:1 verlangt 4");
        assertFalse(text(panel), text(panel).contains("Neuer"));
        assertTrue(panel.change().needsPreview());

        type(panel, "4");
        assertFalse(text(panel), text(panel).contains("Konflikt"));
    }

    public void testVersionImProfilNenntUndOeffnetDieStelle() throws Exception {
        module("");
        profile("<dependencies>\n<dependency>\n<groupId>org.lib</groupId><artifactId>lib</artifactId><version>1</version></dependency></dependencies>");

        assertBlocked("Steht im Profil extra von app. Profile werden nicht automatisch geändert.", "<dependency>");
    }

    public void testListeDerVersionenIstSoBreitWieIhrLaengsterEintrag() throws Exception {
        String longName = "ein-artefakt-mit-einem-ausgesprochen-langen-namen";
        repoPom("org.b", longName, "1.0.0-SNAPSHOT", "org.lib:lib:1.5");
        repoPom("org.lib", "lib", "1.5");
        module(ModelProject.dep("org.a:a:1") + ModelProject.dep("org.b:" + longName + ":1.0.0-SNAPSHOT"));
        ComboBox<String> versions = version().versions();

        int widest = 0;
        for (int i = 0; i < versions.getItemCount(); i++) {
            Component row = versions.getRenderer().getListCellRendererComponent(new JBList<>(), versions.getItemAt(i), i, false, false);
            widest = Math.max(widest, row.getPreferredSize().width);
        }

        assertTrue("breiter als das Feld: " + widest, widest > versions.getPreferredSize().width);
        assertTrue(versions.getMinimumPopupWidth() + " < " + widest, versions.getMinimumPopupWidth() >= widest);
    }

    public void testPropertyImProfilNenntUndOeffnetDieStelle() throws Exception {
        module(ModelProject.dep("org.lib:lib:${lib.version}"));
        profile("<properties>\n<lib.version>1</lib.version></properties>");

        assertBlocked("Die Version kommt aus ${lib.version} im Profil extra von app.", "<lib.version>");
    }

    public void testManagementImProfilNenntUndOeffnetDieStelle() throws Exception {
        profile("<dependencyManagement><dependencies>\n<dependency><groupId>org.lib</groupId><artifactId>lib</artifactId>\n"
                + "<version>1</version></dependency></dependencies></dependencyManagement>");

        assertBlocked("Die Version kommt aus dem dependencyManagement im Profil extra von app.", "<dependency><groupId>org.lib");
    }

    private void profile(String content) throws Exception {
        write(app, Files.readString(app).replace("</project>", """
                  <profiles><profile><id>extra</id><activation><activeByDefault>true</activeByDefault></activation>
                  %s</profile></profiles>
                </project>""".formatted(content)));
    }

    /** Der Link führt zu der Zeile, in der {@code place} zuletzt steht; nach einer anderen Eingabe ist er weg. */
    private void assertBlocked(String reason, String place) throws Exception {
        repoPom("org.lib", "lib", "2");
        VersionPanel panel = version();
        type(panel, "2");

        contains(text(panel), reason);
        contains(text(panel), "An dieser Stelle ändert das Plugin nichts.");
        assertFalse(text(panel), text(panel).contains(root.toString()));
        assertNull(panel.change());
        UIUtil.findComponentOfType(panel.component(), ActionLink.class).doClick();
        String pom = Files.readString(app);
        long line = pom.substring(0, pom.lastIndexOf(place)).lines().count() + (pom.charAt(pom.lastIndexOf(place) - 1) == '\n' ? 1 : 0);
        assertEquals(List.of(app + ":" + line), opened);

        type(panel, "1");
        assertFalse(text(panel), text(panel).contains(reason));
        assertNull(UIUtil.findComponentOfType(panel.component(), ActionLink.class));
    }

    public void testVersionOhneLokalePomIstUnvollstaendig() {
        VersionPanel panel = version();
        type(panel, "9");
        contains(text(panel), "Lokal fehlt 1 POM: org.lib:lib:9.");
        assertTrue(panel.change().needsPreview());
    }

    /** Das gehobene BOM fehlt lokal: Was danach gilt, ist offen, und die Vorschau erscheint immer. */
    public void testFehlendesBomLaesstDieVersionOffen() throws Exception {
        bom("2", "2");
        VersionPanel panel = version();
        type(panel, "3");

        contains(text(panel), "Ob für org.lib:lib danach Version 3 gilt, ist offen");
        contains(text(panel), "Lokal fehlt 1 POM: org.lib:lib-bom:3.");
        assertTrue(panel.change().needsPreview());
    }

    public void testBomOhneDieGewaehlteVersionFuehrtZumEigenenEintrag() throws Exception {
        bom("2", "2");
        bom("3", "2");
        repoPom("org.lib", "lib", "3");
        VersionPanel panel = version();
        type(panel, "3");

        contains(text(panel), "allein brächte org.lib:lib nicht auf Version 3");
        contains(text(panel), "org.lib:lib wechselt von 2 auf 3");
        assertEquals(1, FixRunner.editPoms(getProject(), panel.change(), "Test", FixRunner.Then.SHOW_CHANGE));
        assertTrue(Files.readString(app).contains("<artifactId>lib-bom</artifactId><version>2</version>"));
    }

    /** {@code app} importiert {@code lib-bom:2}; im Repository liegt das BOM {@code version} und verwaltet {@code lib}. */
    private void bom(String version, String lib) throws Exception {
        repoPom("org.lib", "lib", lib);
        write(repo.resolve("org/lib/lib-bom/" + version + "/lib-bom-" + version + ".pom"), """
                <project><modelVersion>4.0.0</modelVersion><groupId>org.lib</groupId><artifactId>lib-bom</artifactId>
                <version>%s</version><packaging>pom</packaging>
                <dependencyManagement><dependencies>%s</dependencies></dependencyManagement></project>
                """.formatted(version, ModelProject.dep("org.lib:lib:" + lib)));
        if (!Files.readString(app).contains("lib-bom")) {
            write(app, Files.readString(app).replace("</project>", """
                    <dependencyManagement><dependencies><dependency><groupId>org.lib</groupId>
                    <artifactId>lib-bom</artifactId><version>2</version><type>pom</type><scope>import</scope>
                    </dependency></dependencies></dependencyManagement></project>"""));
        }
    }

    public void testKontextmenueZeigtWasZurZeilePasst() {
        DependencyViews views = page().views();
        for (Kind kind : List.of(Kind.LIST, Kind.TREE, Kind.REVERSE)) {
            views.switchTo(kind);
            views.select(views.data().find("org.lib", "lib"));
            assertEquals(kind.name(), "Entfernen… (transitive Dependency) false", action(views, kind, "Entfernen"));
            assertEquals(kind.name(), "Version festlegen… true", action(views, kind, "Version festlegen"));
            views.select(views.data().find("org.a", "a"));
            assertEquals(kind.name(), "Entfernen… true", action(views, kind, "Entfernen"));
        }
    }

    public void testVariantenLassenSichNichtFestlegen() {
        tree = new DepNode("org.example", "app", "jar", null, "1", null);
        tree.add(new DepNode("org.lib", "lib", "jar", "tests", "1", "test"));
        DependencyViews views = page().views();
        views.switchTo(Kind.TREE);
        views.select(views.data().find("org.lib", "lib"));
        assertEquals("Version festlegen… (nur für JARs ohne Classifier) false", action(views, Kind.TREE, "Version festlegen"));
    }
}
