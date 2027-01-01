package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.notification.Notification;
import com.intellij.notification.Notifications;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.impl.text.TextEditorProvider;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.util.ui.UIUtil;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.idea.DependencyViews.Kind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.text.BadLocationException;
import javax.swing.text.JTextComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** „Ausschließen“ vom Kontextmenü bis zur geschriebenen POM: {@code app → a → x → lib} und {@code app → b → x}. */
public class ExcludeTest extends PomFixtureTestCase {

    private static final String LIB = "org.lib:lib";

    private final List<String> opened = new ArrayList<>();
    private final List<String> notifications = new ArrayList<>();
    private Path app;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.GERMAN);
        repoPom("org.a", "a", "1", "org.x:x:1");
        repoPom("org.b", "b", "1", "org.x:x:1");
        repoPom("org.x", "x", "1", "org.lib:lib:1");
        repoPom("org.lib", "lib", "1");
        app = root.resolve("app").resolve("pom.xml");
        parent("");
        module(ModelProject.dep("org.a:a:1") + ModelProject.dep("org.b:b:1"));
        List<IdeMaven.ModuleRef> modules = List.of(new IdeMaven.ModuleRef(app, "org.example", "app", "app"),
                new IdeMaven.ModuleRef(root.resolve("pom.xml"), "org.example", "parent", "parent"));
        IdeMaven.useTreesForTests(new IdeMaven.TestTrees(modules, pom -> tree()), getTestRootDisposable());
        getProject().getMessageBus().connect(getTestRootDisposable()).subscribe(Notifications.TOPIC, new Notifications() {
            @Override
            public void notify(@NotNull Notification notification) {
                notifications.add(notification.getContent());
            }
        });
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            MavenDetectiveBundle.useForTests(null);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    private void parent(String dependencies) throws Exception {
        write(root.resolve("pom.xml"), """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>org.example</groupId>
                  <artifactId>parent</artifactId>
                  <version>1</version>
                  <packaging>pom</packaging>
                  <modules><module>app</module></modules>
                  <dependencies>
                %s  </dependencies>
                </project>
                """.formatted(dependencies));
    }

    private void module(String dependencies) throws Exception {
        write(app, """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <parent>
                    <groupId>org.example</groupId>
                    <artifactId>parent</artifactId>
                    <version>1</version>
                  </parent>
                  <artifactId>app</artifactId>
                  <dependencies>
                %s  </dependencies>
                </project>
                """.formatted(dependencies));
    }

    /** Baum wie aus dem IDE-Modell. */
    private static DepNode tree() {
        DepNode module = new DepNode("org.example", "app", "jar", null, "1", null);
        module.add(node("org.a", "a")).add(node("org.x", "x")).add(node("org.lib", "lib"));
        module.add(node("org.b", "b")).add(node("org.x", "x").setState(DepNode.State.DUPLICATE));
        return module;
    }

    private static DepNode node(String groupId, String artifactId) {
        return new DepNode(groupId, artifactId, "jar", null, "1", "compile");
    }

    private ExcludePanel panel(@Nullable DepNode direct) {
        ExcludePanel panel = new ExcludePanel(getProject(), new ExcludePanel.Request(app, LIB, direct), opened::add, () -> { });
        Disposer.register(getTestRootDisposable(), panel);
        settle(panel);
        return panel;
    }

    private static void settle(ExcludePanel panel) {
        PlatformTestUtil.waitWithEventsDispatching("Dialog rechnet noch", () -> !panel.isRunning(), 20);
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

    private static String text(ExcludePanel panel) {
        StringBuilder out = new StringBuilder();
        for (JTextComponent c : UIUtil.findComponentsOfType(panel.component(), JTextComponent.class)) {
            try {
                out.append(c.getDocument().getText(0, c.getDocument().getLength())).append('\n');
            } catch (BadLocationException e) {
                throw new IllegalStateException(e);
            }
        }
        return out.toString().replaceAll("\\s+", " ");
    }

    private static void contains(String text, String part) {
        assertTrue(part + " fehlt in: " + text, text.contains(part));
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

        assertEquals(2, FixRunner.editPoms(getProject(), panel(null).change(), "Test"));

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

        assertEquals(2, FixRunner.editPoms(getProject(), panel(null).change(), "Test"));

        String after = Files.readString(app, StandardCharsets.UTF_8);
        assertEquals(StringUtil.getOccurrenceCount(after, "\n"), StringUtil.getOccurrenceCount(after, "\r\n"));
        assertEquals(2, StringUtil.getOccurrenceCount(after, "<exclusion>"));
    }

    public void testGeaendertePomWirdNichtUeberschrieben() throws Exception {
        SimulatedChange change = panel(null).change();
        write(app, Files.readString(app).replace("<artifactId>b</artifactId>", "<artifactId>b</artifactId><!-- neu -->"));

        assertEquals(0, FixRunner.editPoms(getProject(), change, "Test"));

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
        assertEquals(1, FixRunner.editPoms(getProject(), panel.change(), "Test"));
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
        DependenciesPanel page = new DependenciesPanel(getProject());
        Disposer.register(getTestRootDisposable(), page);
        settle(page);
        DependencyViews views = page.views();
        for (Kind kind : List.of(Kind.LIST, Kind.TREE, Kind.REVERSE)) {
            views.switchTo(kind);
            views.select(views.data().find("org.lib", "lib"));
            assertEquals(kind.name(), "Ausschließen… true", excludeAction(views, kind));
            views.select(views.data().find("org.a", "a"));
            assertEquals(kind.name(), "Ausschließen… (direkte Dependency) false", excludeAction(views, kind));
        }
    }

    public void testNachDemAusschliessenBleibtDerNaechsteEintragGewaehlt() {
        DependenciesPanel page = new DependenciesPanel(getProject());
        Disposer.register(getTestRootDisposable(), page);
        settle(page);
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

    private static void settle(DependenciesPanel page) {
        PlatformTestUtil.waitWithEventsDispatching("Seite rechnet noch", () -> !page.isRunning(), 20);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
    }

    private static String excludeAction(DependencyViews views, Kind kind) {
        for (AnAction action : views.actions(kind)) {
            String text = action.getTemplatePresentation().getText();
            if (text != null && text.startsWith("Ausschließen")) {
                AnActionEvent event = TestActionEvent.createTestEvent(action);
                action.update(event);
                return text + " " + event.getPresentation().isEnabled();
            }
        }
        return null;
    }

    private static VirtualFile vf(Path file) {
        return com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file);
    }
}
