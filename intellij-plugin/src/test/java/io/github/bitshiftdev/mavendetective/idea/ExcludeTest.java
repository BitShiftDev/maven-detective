package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.impl.text.TextEditorProvider;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.util.ui.UIUtil;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.idea.DependencyViews.Kind;
import org.jetbrains.annotations.Nullable;

import javax.swing.JTree;
import javax.swing.tree.TreePath;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** „Ausschließen“ vom Kontextmenü bis zur geschriebenen POM: {@code app → a → x → lib} und {@code app → b → x}. */
public class ExcludeTest extends ChangeTestCase {

    private ExcludePanel panel(@Nullable DepNode direct) {
        return settled(new ExcludePanel(getProject(), new ChangePanel.Target(app, LIB), direct, host()));
    }

    private static List<String> checked(ExcludePanel panel) {
        List<String> out = new ArrayList<>();
        for (JBCheckBox box : panel.boxes().values()) {
            if (box.isSelected()) {
                out.add(box.getText());
            }
        }
        return out;
    }

    public void testVorgewaehltIstDerWegDerZeileSonstAlle() {
        assertEquals(List.of("org.a:a:1", "org.b:b:1"), checked(panel(null)));
        assertEquals(List.of("org.b:b:1"), checked(panel(tree().getChildren().get(1))));
    }

    public void testWirkungFolgtDerAuswahl() {
        ExcludePanel panel = panel(tree().getChildren().get(1));
        contains(text(panel), "Im Classpath ändert sich nichts. org.lib:lib bleibt in Version 1, über org.a:a:1");
        contains(text(panel), "Nicht ausgeschlossen bei org.a:a.");

        JBCheckBox first = panel.boxes().values().iterator().next();
        first.doClick();
        assertNull("solange gerechnet wird, lässt sich nichts anwenden", panel.change());
        settle(panel);

        contains(text(panel), "org.lib:lib:1 fällt weg.");
        assertFalse(text(panel), text(panel).contains("Nicht ausgeschlossen"));
        assertEquals(2, panel.change().fixes().size());

        panel.boxes().values().forEach(box -> box.setSelected(false));
        first.doClick();
        first.doClick();
        settle(panel);
        contains(text(panel), "Nichts gewählt.");
        assertNull(panel.change());
    }

    public void testSchreibtInEinemSchrittUndMeldetDieWirkungOhneVorschau() throws Exception {
        myFixture.configureFromExistingVirtualFile(vf(app));
        String before = myFixture.getEditor().getDocument().getText();

        assertEquals(2, FixRunner.editPoms(getProject(), panel(null).change(), "Test", FixRunner.Then.SHOW_CHANGE));

        String after = myFixture.getEditor().getDocument().getText();
        assertEquals(2, StringUtil.getOccurrenceCount(after, "<exclusion>"));
        assertEquals(List.of(vf(app)), reimported);
        contains(notifications.toString(), "org.lib:lib:1 fällt weg.");
        FileEditor editor = TextEditorProvider.getInstance().getTextEditor(myFixture.getEditor());
        UndoManager undo = UndoManager.getInstance(getProject());
        undo.undo(editor);
        assertEquals(before, myFixture.getEditor().getDocument().getText());
        assertFalse(undo.isUndoAvailable(editor));
    }

    public void testZeilenendenBleiben() throws Exception {
        write(app, Files.readString(app).replace("\n", "\r\n"));

        assertEquals(2, FixRunner.editPoms(getProject(), panel(null).change(), "Test", FixRunner.Then.SHOW_CHANGE));

        String after = Files.readString(app, StandardCharsets.UTF_8);
        assertEquals(StringUtil.getOccurrenceCount(after, "\n"), StringUtil.getOccurrenceCount(after, "\r\n"));
        assertEquals(2, StringUtil.getOccurrenceCount(after, "<exclusion>"));
    }

    public void testGeaendertePomWirdNichtUeberschrieben() throws Exception {
        SimulatedChange change = panel(null).change();
        write(app, Files.readString(app).replace("<artifactId>b</artifactId>", "<artifactId>b</artifactId><!-- neu -->"));

        assertEquals(0, FixRunner.editPoms(getProject(), change, "Test", FixRunner.Then.SHOW_CHANGE));

        assertFalse(Files.readString(app).contains("<exclusion>"));
        contains(notifications.toString(), "seit der Vorschau geändert");
    }

    /** Im Test bestätigt sich jeder Dialog selbst; dass die Vorschau erschien, zeigt die Meldung ohne die Wirkung. */
    public void testUnvollstaendigesErgebnisZeigtDieVorschauTrotzAbschaltung() throws Exception {
        module(ModelProject.dep("org.a:a:1") + ModelProject.dep("org.gone:gone:1"));
        ExcludePanel panel = panel(null);

        contains(text(panel), "Lokal fehlt 1 POM: org.gone:gone:1.");
        contains(text(panel), "Vielleicht gibt es weitere Wege");
        assertTrue(panel.change().needsPreview());
        assertEquals(1, FixRunner.editPoms(getProject(), panel.change(), "Test", FixRunner.Then.SHOW_CHANGE));
        assertFalse(notifications.toString(), notifications.toString().contains("fällt weg"));
    }

    public void testFesterWegNenntGrundUndOeffnetDieStelle() throws Exception {
        write(app, Files.readString(app).replace("</project>", """
                  <profiles><profile><id>extra</id><activation><activeByDefault>true</activeByDefault></activation>
                  <dependencies>
                %s  </dependencies></profile></profiles>
                </project>""".formatted(ModelProject.dep("org.c:c:1"))));
        repoPom("org.c", "c", "1", "org.lib:lib:1");

        ExcludePanel panel = panel(null);

        assertEquals(List.of("org.a:a:1", "org.b:b:1"), checked(panel));
        contains(text(panel), "Steht im Profil extra von app.");
        UIUtil.findComponentOfType(panel.component(), ActionLink.class).doClick();
        assertEquals(1, opened.size());
        contains(opened.get(0), "app/pom.xml:");
    }

    public void testAenderungImParentNenntDiePomUndDieModule() throws Exception {
        parent(ModelProject.dep("org.a:a:1"));
        module(ModelProject.dep("org.lib:other:1"));
        repoPom("org.lib", "other", "1");

        ExcludePanel panel = panel(null);

        contains(text(panel), "(deklariert in " + root.getFileName() + "/pom.xml)");
        contains(text(panel), "Modul app org.lib:lib:1 fällt weg.");
        contains(text(panel), "Modul parent org.lib:lib:1 fällt weg.");
    }

    public void testUnlesbarePomEndetNichtStumm() throws Exception {
        write(app, "<project>");
        ExcludePanel panel = panel(null);
        contains(text(panel), "Die POM dieses Moduls ist nicht lesbar.");
        assertNull(panel.change());
    }

    public void testKontextmenueJederAnsichtKenntDieAktion() {
        DependenciesPanel page = page();
        DependencyViews views = page.views();
        for (Kind kind : List.of(Kind.LIST, Kind.TREE, Kind.REVERSE)) {
            views.switchTo(kind);
            views.select(views.data().find("org.lib", "lib"));
            assertEquals(kind.name(), "Ausschließen… true", action(views, kind, "Ausschließen"));
            views.select(views.data().find("org.a", "a"));
            assertEquals(kind.name(), "Ausschließen… (direkte Dependency) false", action(views, kind, "Ausschließen"));
        }
    }

    /** {@code x} unter {@code lib} kommt über a und, als Duplikat, über b: Die Zeile steht für beide Wege. */
    public void testImUmgekehrtenBaumStehtEineZeileFuerAlleWege() {
        DependencyViews views = page().views();
        JTree reverse = reverse(views, "org.x:x");
        assertNull(views.view(Kind.REVERSE).place());

        reverse.setSelectionPath(reverse.getSelectionPath().pathByAddingChild(
                reverse.getModel().getChild(reverse.getLastSelectedPathComponent(), 0)));
        assertEquals("org.a:a", views.view(Kind.REVERSE).place().ga());
    }

    public void testImUmgekehrtenBaumIstEinEinzigerWegEindeutig() {
        tree = new DepNode("org.example", "app", "jar", null, "1", null);
        tree.add(node("org.a", "a")).add(node("org.x", "x")).add(node("org.lib", "lib"));
        DependencyViews views = page().views();
        reverse(views, "org.x:x");
        assertEquals("org.a:a", views.view(Kind.REVERSE).place().path().get(0).ga());
    }

    /** Wählt im umgekehrten Baum die Zeile {@code by} unter {@code lib}. */
    private static JTree reverse(DependencyViews views, String by) {
        views.switchTo(Kind.REVERSE);
        views.select(views.data().find("org.lib", "lib"));
        JTree tree = (JTree) views.view(Kind.REVERSE).view();
        TreePath lib = tree.getSelectionPath();
        tree.setSelectionPath(lib.pathByAddingChild(tree.getModel().getChild(lib.getLastPathComponent(), 0)));
        assertEquals(by, views.view(Kind.REVERSE).selection().ga());
        return tree;
    }

    public void testNachDemAusschliessenBleibtDerNaechsteEintragGewaehlt() {
        DependenciesPanel page = page();
        DependencyViews views = page.views();
        views.switchTo(Kind.TREE);
        views.select(views.data().find("org.lib", "lib"));

        DepNode without = new DepNode("org.example", "app", "jar", null, "1", null);
        without.add(node("org.a", "a")).add(node("org.x", "x"));
        IdeMaven.useTreesForTests(new IdeMaven.TestTrees(List.of(new IdeMaven.ModuleRef(app, "org.example", "app", "app")), pom -> without),
                getTestRootDisposable());
        page.refresh();
        settle(page);

        assertEquals(Kind.TREE, views.current());
        assertEquals("org.x:x", views.selection().ga());
    }
}
