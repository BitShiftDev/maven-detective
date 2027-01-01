package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ide.DataManager;
import com.intellij.ide.impl.HeadlessDataManager;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.pom.Navigatable;
import com.intellij.testFramework.FileEditorManagerTestCase;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.ui.UiInterceptors;
import com.intellij.ui.components.JBList;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.util.ui.tree.TreeUtil;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.idea.DependencyViews.Kind;
import io.github.bitshiftdev.mavendetective.idea.ModuleDependencies.State;
import io.github.bitshiftdev.mavendetective.idea.ui.Locations;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.idea.maven.project.MavenImportListener;
import org.jetbrains.idea.maven.project.MavenSyncListener;

import javax.swing.JComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Tab „Dependencies“ in der {@code pom.xml}, mit dem echten {@code FileEditorManager}: wann er lädt und was er zeigt. */
public class DependenciesEditorTest extends FileEditorManagerTestCase {

    private ModelProject files;
    /** Module, die die IDE kennt; leer: vor dem Import. */
    private final List<IdeMaven.ModuleRef> modules = Collections.synchronizedList(new ArrayList<>());
    private final Map<Path, DepNode> trees = new HashMap<>();
    private final AtomicInteger loads = new AtomicInteger();
    private volatile CountDownLatch slow;

    @Override
    public void setUp() {
        super.setUp();
        try {
            MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.GERMAN);
            files = DependencyViewsSample.files(FileUtil.createTempDirectory("tab", null).toPath());
            trees.put(files.pom("app"), DependencyViewsSample.tree());
            trees.put(files.pom("web"), module("web", "jar", "org.web:only:1"));
            trees.put(files.pom(""), module("parent", "pom"));
            IdeMaven.useForTests(new IdeMaven.TestModel(files.root, files.repo, files.pom("app"), new ArrayList<>()),
                    getTestRootDisposable());
            IdeMaven.useTreesForTests(new IdeMaven.TestTrees(modules, this::load), getTestRootDisposable());
            MavenHelperFake.setActive(false, getTestRootDisposable());
            PropertiesComponent.getInstance(getProject()).unsetValue("MavenDetective.Dependencies.view");
            PropertiesComponent.getInstance(getProject()).unsetValue("MavenDetective.Dependencies.reversed");
            DependencyViewOptions.DEFAULT.save(getProject());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            if (slow != null) {
                slow.countDown();
            }
            MavenDetectiveBundle.useForTests(null);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    // ---- Hilfen -----------------------------------------------------------------------------

    private static DepNode module(String name, String packaging, String... gavs) {
        DepNode root = new DepNode("org.example", name, packaging, null, "1", null);
        for (String gav : gavs) {
            String[] p = gav.split(":");
            root.add(new DepNode(p[0], p[1], "jar", null, p[2], "compile"));
        }
        return root;
    }

    private DepNode load(Path pom) {
        loads.incrementAndGet();
        CountDownLatch latch = slow;
        if (latch != null) {
            try {
                latch.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        return trees.get(pom);
    }

    private void importModules(String... names) {
        for (String name : names) {
            modules.add(new IdeMaven.ModuleRef(files.pom(name), "org.example", name.isEmpty() ? "parent" : name, name));
        }
        imported();
    }

    /** Meldet einen fertigen Import so, wie es das Maven-Plugin tut. */
    private void imported() {
        loading(true);
        getProject().getMessageBus().syncPublisher(MavenImportListener.TOPIC).importFinished(List.of(), List.<Module>of());
        loading(false);
    }

    private void loading(boolean started) {
        Project project = getProject();
        MavenSyncListener publisher = project.getMessageBus().syncPublisher(MavenSyncListener.Companion.getTOPIC());
        if (started) {
            publisher.syncStarted(project);
        } else {
            publisher.syncFinished(project);
        }
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
    }

    private static VirtualFile vf(Path file) {
        VirtualFile vf = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file);
        assertNotNull(file.toString(), vf);
        return vf;
    }

    private DependenciesEditor open(String module) {
        return open(vf(files.pom(module)));
    }

    /** Öffnet die POM wie per Doppelklick; der Tab „Dependencies“ ist da, aber nicht gewählt. */
    private DependenciesEditor open(VirtualFile pom) {
        manager.openFile(pom, true);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        for (FileEditor editor : manager.getAllEditors(pom)) {
            if (editor instanceof DependenciesEditor tab) {
                return tab;
            }
        }
        throw new AssertionError("kein Tab für " + pom);
    }

    private DependenciesPanel select(DependenciesEditor tab) {
        manager.setSelectedEditor(tab.getFile(), DependenciesEditor.TYPE_ID);
        settle(tab.panel());
        return tab.panel();
    }

    private void selectText(DependenciesEditor tab) {
        manager.setSelectedEditor(tab.getFile(), "text-editor");
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
    }

    /** Nach dem Wechsel zu einer anderen Datei meldet die IDE das Abwählen erst etwas später. */
    private static void waitUntilDeselected(DependenciesEditor tab) {
        PlatformTestUtil.waitWithEventsDispatching("noch gewählt", () -> !tab.panel().isSelected(), 10);
    }

    private static void settle(DependenciesPanel page) {
        PlatformTestUtil.waitWithEventsDispatching("Seite rechnet noch", () -> !page.isRunning(), 20);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
    }

    private static State state(DependenciesPanel page) {
        return page.views().data().state();
    }

    private static String emptyText(DependenciesPanel page) {
        JComponent view = page.views().view(page.views().current()).view();
        return view instanceof JBList<?> list ? list.getEmptyText().getText() : ((Tree) view).getEmptyText().getText();
    }

    private static String shownModule(DependenciesPanel page) {
        return page.views().data().tree().getArtifactId();
    }

    private void select(DependenciesPanel page, String artifactId) {
        page.views().switchTo(Kind.TREE);
        Tree tree = (Tree) page.views().view(Kind.TREE).view();
        TreeUtil.expandAll(tree);
        for (int i = 0; i < tree.getRowCount(); i++) {
            if (tree.getPathForRow(i).getLastPathComponent() instanceof DepNode n && n.getArtifactId().equals(artifactId)) {
                tree.setSelectionRow(i);
                settle(page);
                return;
            }
        }
        throw new AssertionError(artifactId + " steht nicht im Baum");
    }

    // ---- Welche Dateien ---------------------------------------------------------------------

    public void testNurPomsDesProjektsBekommenDenTab() throws Exception {
        DependenciesEditor.Provider provider = new DependenciesEditor.Provider();
        Path other = Files.copy(files.pom("web"), files.root.resolve("web").resolve("deploy.xml"));
        assertTrue("auch vor dem Import", provider.accept(getProject(), vf(files.pom("app"))));
        assertFalse(provider.accept(getProject(), vf(other)));
        assertFalse(provider.accept(getProject(), vf(files.root)));
        assertFalse(provider.accept(getProject(), vf(files.repo.resolve("org/lib/core/1.0/core-1.0.pom"))));
        assertFalse(provider.accept(getProject(), new LightVirtualFile("pom.xml", "")));

        modules.add(new IdeMaven.ModuleRef(other, "org.example", "web", "web"));
        assertTrue("als Modul importiert", provider.accept(getProject(), vf(other)));
        assertEquals("nichts aufgelöst", 0, loads.get());
    }

    public void testEinstellungUndMavenHelperEntscheidenBeimOeffnen() {
        DetectiveSettings settings = DetectiveSettings.getInstance();
        DetectiveSettings.State before = settings.getState();
        DependenciesEditor.Provider provider = new DependenciesEditor.Provider();
        VirtualFile pom = vf(files.pom("app"));
        try {
            settings.loadState(new DetectiveSettings.State());
            assertTrue(provider.accept(getProject(), pom));
            MavenHelperFake.setActive(true, getTestRootDisposable());
            assertFalse(provider.accept(getProject(), pom));
            settings.setDependenciesTab(true);
            assertTrue(provider.accept(getProject(), pom));
            MavenHelperFake.setActive(false, getTestRootDisposable());
            settings.setDependenciesTab(false);
            assertFalse(provider.accept(getProject(), pom));
        } finally {
            settings.loadState(before);
        }
    }

    // ---- Wann er lädt -----------------------------------------------------------------------

    public void testTextBleibtVornUndDerTabLaedtErstBeimAnsehen() {
        importModules("", "app", "web");
        DependenciesEditor tab = open("app");

        FileEditor[] editors = manager.getAllEditors(tab.getFile());
        assertEquals(2, editors.length);
        assertInstanceOf(editors[0], TextEditor.class);
        assertInstanceOf(manager.getSelectedEditor(tab.getFile()), TextEditor.class);
        assertEquals("Dependencies", tab.getName());
        imported();
        settle(tab.panel());
        assertEquals("nicht gewählt: auch nach dem Import keine Rechnung", 0, loads.get());

        DependenciesPanel page = select(tab);
        assertEquals(1, loads.get());
        assertEquals("app", shownModule(page));

        selectText(tab);
        select(tab);
        assertEquals("nichts Neues, nichts zu laden", 1, loads.get());
    }

    public void testNachDemImportLaedtNurDerSichtbareTab() {
        importModules("", "app", "web");
        DependenciesEditor app = open("app");
        select(app);
        DependenciesEditor web = open("web");
        select(web);
        selectText(web);
        waitUntilDeselected(app);
        waitUntilDeselected(web);
        assertEquals(2, loads.get());

        imported();
        settle(app.panel());
        settle(web.panel());
        assertEquals("app liegt hinter web, web zeigt den Text", 2, loads.get());

        select(web);
        assertEquals(3, loads.get());
        imported();
        settle(web.panel());
        assertEquals(4, loads.get());
        open("app");
        PlatformTestUtil.waitWithEventsDispatching("beim Ansehen nachholen", () -> loads.get() == 5, 10);
        settle(app.panel());
        assertEquals(State.LOADED, state(app.panel()));
    }

    public void testSchliessenBeendetDieRechnungUndGibtDieSeiteFrei() {
        importModules("", "app");
        DependenciesEditor tab = open("app");
        slow = new CountDownLatch(1);
        manager.setSelectedEditor(tab.getFile(), DependenciesEditor.TYPE_ID);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        assertTrue(tab.panel().isRunning());

        manager.closeFile(tab.getFile());
        slow.countDown();
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();

        assertTrue(Disposer.isDisposed(tab.panel()));
        assertEquals(State.LOADING, state(tab.panel()));
        int before = loads.get();
        imported();
        assertEquals(before, loads.get());
    }

    // ---- Ohne Modul -------------------------------------------------------------------------

    public void testVorDemImportGeoeffnetLaedtDanachVonSelbst() {
        DependenciesPanel page = select(open("app"));
        assertEquals("Das Maven-Projekt ist noch nicht geladen.", emptyText(page));
        loading(true);
        assertFalse("keine Ladeanzeige ohne eigene Rechnung", page.isRunning());

        importModules("", "app");
        settle(page);

        assertEquals(State.LOADED, state(page));
        assertEquals("app", shownModule(page));
    }

    /** Das Maven-Plugin kennt die Module schon, während es noch ihre Dependencies auflöst. */
    public void testWaehrendDesImportsHeisstEsNichtGescheitert() {
        DepNode tree = trees.remove(files.pom("app"));
        loading(true);
        modules.add(new IdeMaven.ModuleRef(files.pom("app"), "org.example", "app", "app"));
        DependenciesPanel page = select(open("app"));
        // Den Dienst, der den Beginn merkt, gibt es erst seit dem Öffnen des Tabs
        loading(true);
        page.refresh();
        settle(page);
        assertEquals("Das Maven-Projekt ist noch nicht geladen.", emptyText(page));

        loading(false);
        settle(page);
        assertEquals(MavenDetectiveBundle.message("empty.no.tree"), emptyText(page));

        trees.put(files.pom("app"), tree);
        imported();
        settle(page);
        assertEquals(State.LOADED, state(page));
    }

    public void testGescheiterterImportStehtDaUndEinSpaetererLaedt() {
        DependenciesPanel page = select(open("app"));
        loading(true);
        loading(false);
        assertEquals("Das Maven-Projekt ließ sich nicht laden.", emptyText(page));

        importModules("", "app");
        settle(page);
        assertEquals(State.LOADED, state(page));
    }

    public void testNichtLesbarePomNenntDenAltenStandBisZumNeuladen() throws Exception {
        importModules("", "app");
        String pom = Files.readString(files.pom("app"));
        DependenciesPanel page = select(open("app"));
        page.views().switchTo(Kind.LIST);
        assertEquals("", page.views().staleText());

        Files.writeString(files.pom("app"), "<project>");
        IdeCaches.clear();
        imported();
        settle(page);
        assertEquals("Die POM ist nicht lesbar. Zu sehen ist der Stand vom letzten erfolgreichen Import.", page.views().staleText());

        Files.writeString(files.pom("app"), pom);
        IdeCaches.clear();
        imported();
        settle(page);
        assertEquals("", page.views().staleText());
    }

    public void testPomOhneModulSagtDas() {
        importModules("", "app");
        DependenciesPanel page = select(open("web"));
        assertEquals("Diese POM gehört zu keinem geladenen Maven-Modul.", emptyText(page));

        importModules("web");
        settle(page);
        assertEquals("web", shownModule(page));
    }

    // ---- Module -----------------------------------------------------------------------------

    public void testJederTabZeigtSeinModulUndStoertDieAnderenNicht() {
        importModules("", "app", "web");
        DependenciesPanel toolWindow = new DependenciesPanel(getProject());
        Disposer.register(getTestRootDisposable(), toolWindow);
        toolWindow.show(files.pom("web"), "org.web", "only");
        settle(toolWindow);

        DependenciesPanel app = select(open("app"));
        select(app, "util");
        DependenciesPanel parent = select(open(""));
        DependenciesPanel web = select(open("web"));
        web.views().switchTo(Kind.LIST);
        web.views().search("only");

        assertEquals("app", shownModule(app));
        assertEquals("Parent ohne Dependencies", State.EMPTY, state(parent));
        assertEquals("Dieses Modul hat keine Dependencies.", emptyText(parent));
        assertEquals("web", shownModule(web));
        assertEquals("web", shownModule(toolWindow));
        assertEquals("util", app.views().selection().getArtifactId());
        assertNull(web.views().selection());
        assertEquals(Kind.TREE, app.views().current());
        assertEquals("only", toolWindow.views().selection().getArtifactId());
        assertTrue(app.isInEditor());
        assertFalse(toolWindow.isInEditor());
    }

    public void testPomMitAnderemNamen() throws Exception {
        Path other = Files.copy(files.pom("web"), files.root.resolve("web").resolve("deploy.xml"));
        trees.put(other, module("web", "jar", "org.web:only:1"));
        modules.add(new IdeMaven.ModuleRef(other, "org.example", "web", "web"));
        assertEquals("web", shownModule(select(open(vf(other)))));
    }

    // ---- Aktionen und Sprünge ---------------------------------------------------------------

    public void testNachEinerAenderungBleibenTabAnsichtUndAuswahl() {
        importModules("", "app", "web");
        PomChanges.setPreviewEnabled(false);
        try {
            DependenciesEditor tab = open("app");
            DependenciesPanel page = select(tab);
            select(page, "json");
            Document document = FileDocumentManager.getInstance().getDocument(tab.getFile());
            String before = document.getText();

            exclude(page);

            assertEquals(1, StringUtil.getOccurrenceCount(document.getText(), "<exclusion>"));
            assertSame("der Tab bleibt gewählt", tab, manager.getSelectedEditor(tab.getFile()));
            int loaded = loads.get();
            imported();
            settle(page);
            assertEquals(loaded + 1, loads.get());
            assertEquals(Kind.TREE, page.views().current());
            assertEquals("json", page.views().selection().getArtifactId());

            selectText(tab);
            FileEditor text = manager.getSelectedEditor(tab.getFile());
            UndoManager undo = UndoManager.getInstance(getProject());
            assertTrue(undo.isUndoAvailable(text));
            undo.undo(text);
            assertEquals("ein Schritt", before, document.getText());
            assertFalse(undo.isUndoAvailable(text));
        } finally {
            PomChanges.setPreviewEnabled(true);
        }
    }

    /** Wählt „Ausschließen…“ im Kontextmenü des Tabs und bestätigt den Dialog, sobald die Wirkung feststeht. */
    private void exclude(DependenciesPanel page) {
        UiInterceptors.register(new UiInterceptors.UiInterceptor<>(ChangeDialog.class) {
            @Override
            protected void doIntercept(@NotNull ChangeDialog dialog) {
                PlatformTestUtil.waitWithEventsDispatching("Dialog rechnet noch", dialog::isOKActionEnabled, 20);
                dialog.close(DialogWrapper.OK_EXIT_CODE);
            }
        });
        for (AnAction action : page.views().actions(page.views().current())) {
            String text = action.getTemplatePresentation().getText();
            if (text != null && text.startsWith("Ausschließen")) {
                action.actionPerformed(TestActionEvent.createTestEvent(action));
                return;
            }
        }
        throw new AssertionError("„Ausschließen…“ fehlt");
    }

    public void testF4WechseltZumTextDerRichtigenPom() {
        HeadlessDataManager.fallbackToProductionDataManager(getTestRootDisposable());
        importModules("", "app", "web");
        DependenciesEditor web = open("web");
        select(web);
        DependenciesEditor tab = open("app");
        DependenciesPanel page = select(tab);

        select(page, "client");
        jump(page);
        assertTextAt(tab.getFile(), "client");

        select(tab);
        select(page, "core");   // im Baum zuerst unter client, dessen POM verlangt es
        jump(page);
        assertTextAt(vf(files.repo.resolve("org/lib/client/1.0/client-1.0.pom")), "core");

        // auch eine POM, die zuletzt ihren Tab „Dependencies“ zeigte, öffnet sich im Text
        Locations.navigatable(getProject(), web.getFile().getPath() + ":11").navigate(true);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        assertTextAt(web.getFile(), "only");
    }

    private void jump(DependenciesPanel page) {
        JComponent view = page.views().view(page.views().current()).view();
        Navigatable target = CommonDataKeys.NAVIGATABLE.getData(DataManager.getInstance().getDataContext(view));
        assertNotNull(target);
        target.navigate(true);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
    }

    private void assertTextAt(VirtualFile pom, String artifactId) {
        assertEquals(pom, manager.getSelectedFiles()[0]);
        TextEditor text = assertInstanceOf(manager.getSelectedEditor(pom), TextEditor.class);
        Document document = text.getEditor().getDocument();
        int caret = text.getEditor().getCaretModel().getOffset();
        int start = document.getText().lastIndexOf("<dependency>", caret);
        String declaration = document.getText().substring(start, document.getText().indexOf("</dependency>", caret));
        assertTrue(declaration, declaration.contains("<artifactId>" + artifactId + "</artifactId>"));
    }

    // ---- Datei verschwindet -----------------------------------------------------------------

    public void testGeloeschtePomHinterlaesstKeinenFehler() throws Exception {
        importModules("", "app");
        DependenciesEditor tab = open("app");
        select(tab);
        VirtualFile pom = tab.getFile();

        WriteAction.runAndWait(() -> pom.delete(this));
        tab.panel().refresh();
        imported();
        settle(tab.panel());

        assertFalse(tab.isValid());
        manager.closeFile(pom);   // in der laufenden IDE schließt die Plattform den Editor beim Löschen selbst
        assertTrue(Disposer.isDisposed(tab.panel()));
    }

    public void testUmbenanntePomGehoertZuKeinemModulMehr() throws Exception {
        importModules("", "app");
        DependenciesEditor tab = open("app");
        DependenciesPanel page = select(tab);
        select(page, "util");
        VirtualFile pom = tab.getFile();

        WriteAction.runAndWait(() -> pom.rename(this, "old.xml"));
        settle(page);

        assertFalse(page.canCopyMarkdown());
        assertEquals("Diese POM gehört zu keinem geladenen Maven-Modul.", emptyText(page));
    }
}
