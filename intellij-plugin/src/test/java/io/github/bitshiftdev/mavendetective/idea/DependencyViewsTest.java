package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ide.DataManager;
import com.intellij.ide.impl.HeadlessDataManager;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.PlatformDataKeys;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.pom.Navigatable;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.SimpleColoredComponent;
import com.intellij.ui.components.JBList;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.util.ui.UIUtil;
import io.github.bitshiftdev.mavendetective.core.deps.ConflictReport;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import io.github.bitshiftdev.mavendetective.idea.DependencyViews.Kind;
import io.github.bitshiftdev.mavendetective.idea.ui.LazyTreeModel;

import javax.swing.JTabbedPane;
import java.awt.Component;
import java.awt.datatransfer.DataFlavor;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Seite „Warum diese Version?“ mit den Ansichten Konflikte, Liste und Baum: gegen Bäume wie aus dem IDE-Modell. */
public class DependencyViewsTest extends BasePlatformTestCase {

    private ModelProject files;
    private final Map<Path, DepNode> trees = new HashMap<>();
    private final Map<Path, CountDownLatch> slow = new HashMap<>();
    private final List<IdeMaven.ModuleRef> modules = new ArrayList<>();

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.GERMAN);
        files = DependencyViewsSample.files(FileUtil.createTempDirectory("views", null).toPath());
        addModule("app", DependencyViewsSample.tree());
        addModule("web", tree("web", "org.web:only:1"));
        IdeMaven.useForTests(new IdeMaven.TestModel(files.root, files.repo, files.pom("app"), new ArrayList<>()), getTestRootDisposable());
        IdeMaven.useTreesForTests(new IdeMaven.TestTrees(modules, this::load), getTestRootDisposable());
        PropertiesComponent.getInstance(getProject()).unsetValue("MavenDetective.Dependencies.view");
        PropertiesComponent.getInstance(getProject()).unsetValue("MavenDetective.Dependencies.reversed");
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            slow.values().forEach(CountDownLatch::countDown);
            MavenDetectiveBundle.useForTests(null);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    private void addModule(String name, DepNode tree) {
        trees.put(files.pom(name), tree);
        modules.add(new IdeMaven.ModuleRef(files.pom(name), "org.example", name, name));
    }

    private DepNode load(Path pom) {
        CountDownLatch latch = slow.get(pom);
        if (latch != null) {
            try {
                latch.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        return trees.get(pom);
    }

    private static DepNode tree(String module, String... gavs) {
        DepNode root = new DepNode("org.example", module, "jar", null, "1", null);
        for (String gav : gavs) {
            String[] p = gav.split(":");
            root.add(new DepNode(p[0], p[1], "jar", null, p[2], "compile"));
        }
        return root;
    }

    private DependenciesPanel page() {
        DependenciesPanel page = new DependenciesPanel(getProject());
        Disposer.register(getTestRootDisposable(), page);
        settle(page);
        return page;
    }

    private static void settle(DependenciesPanel page) {
        PlatformTestUtil.waitWithEventsDispatching("Seite rechnet noch", () -> !page.isRunning(), 20);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
    }

    private static Tree tree(DependenciesPanel page, Kind kind) {
        page.views().switchTo(kind);
        return (Tree) page.views().view(kind).view();
    }

    private static String text(Tree tree, int row) {
        Object value = tree.getPathForRow(row).getLastPathComponent();
        Component c = tree.getCellRenderer().getTreeCellRendererComponent(tree, value, false, tree.isExpanded(row), false, row, false);
        return ((SimpleColoredComponent) c).getCharSequence(false).toString();
    }

    private static List<String> rows(Tree tree) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < tree.getRowCount(); i++) {
            out.add(text(tree, i));
        }
        return out;
    }

    private static void selectRow(Tree tree, String start) {
        List<String> rows = rows(tree);
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).startsWith(start)) {
                tree.setSelectionRow(i);
                return;
            }
        }
        fail(start + " nicht in " + rows);
    }

    private static String explained(DependenciesPanel page) {
        return page.markdown() == null ? "" : page.markdown();
    }

    // ---- Ergebnis ---------------------------------------------------------------------------

    public void testKonflikteStimmenMitDemKernUeberein() {
        PomLocator locator = files.locator();
        ModuleConflicts expected = ModuleConflicts.of(locator, locator.load(files.pom("app")), DependencyViewsSample.tree());
        assertTrue(expected.count(ModuleConflicts.Kind.RISKY) > 0);
        assertTrue(expected.count(ModuleConflicts.Kind.MANAGED) > 0);
        assertTrue(expected.count(ModuleConflicts.Kind.HARMLESS) > 0);

        Tree tree = tree(page(), Kind.CONFLICTS);
        LazyTreeModel model = (LazyTreeModel) tree.getModel();
        List<?> heads = model.children(model.getRoot());

        assertEquals(expected.getConflicts().size(), heads.size());
        for (int i = 0; i < heads.size(); i++) {
            ModuleConflicts.Conflict want = expected.getConflicts().get(i);
            ModuleConflicts.Conflict shown = ((ConflictsView.Head) heads.get(i)).conflict();
            assertEquals(want.getLabel(), shown.getLabel());
            assertEquals(want.getKind(), shown.getKind());
            assertEquals(want.getVersion(), shown.getVersion());
            String hint = null;
            int places = 0;
            for (Object row : model.children(heads.get(i))) {
                if (row instanceof ConflictsView.Hint h) {
                    hint = h.text();
                } else {
                    places++;
                }
            }
            assertEquals(ConflictReport.hint(want), hint);
            assertEquals(want.getOccurrences().size(), places);
        }
        assertEquals(ModuleConflicts.Kind.HARMLESS, ((ConflictsView.Head) heads.get(heads.size() - 1)).conflict().getKind());
    }

    public void testKonfliktzeilenNennenEinteilungArtefaktVersionUndStellen() {
        List<String> rows = rows(tree(page(), Kind.CONFLICTS));
        assertTrue(rows.toString(), rows.get(0).startsWith("riskant  org.lib:core  1.0"));
        assertTrue(rows.toString(), rows.get(1).contains("2.0 (höher)") && rows.get(1).contains("org.lib:client:1.0"));
        assertTrue(rows.toString(), rows.get(rows.size() - 1).startsWith("harmlos"));
        assertTrue(rows.toString(), rows.stream().anyMatch(r -> r.startsWith("vom Projekt festgelegt") && r.contains("unter der verlangten Version")));
    }

    public void testBaumNenntVerdraengteDoppelteUndFestgelegteInWorten() {
        Tree tree = tree(page(), Kind.TREE);
        for (int i = 0; i < tree.getRowCount(); i++) {
            tree.expandRow(i);
        }
        String all = String.join("\n", rows(tree));
        assertTrue(all, all.contains("org.lib:core  2.0  verdrängt, es gilt 1.0"));
        assertTrue(all, all.contains("doppelt"));
        assertTrue(all, all.contains("dependencyManagement, verlangt war 3.0"));
        assertTrue("eigener Eintrag für den Classifier: " + all, all.contains("org.lib:core:jar:tests"));
    }

    // ---- Auswahl ----------------------------------------------------------------------------

    public void testAuswahlBleibtBeimWechselDerAnsicht() {
        DependenciesPanel page = page();
        selectRow(tree(page, Kind.CONFLICTS), "riskant  org.lib:core");
        settle(page);
        assertTrue(explained(page), explained(page).contains("org.lib:core"));

        page.views().switchTo(Kind.LIST);
        JBList<?> list = (JBList<?>) page.views().view(Kind.LIST).view();
        assertEquals("org.lib:core", ((ModuleDependencies.Entry) list.getSelectedValue()).node().ga());

        Tree tree = tree(page, Kind.TREE);
        assertEquals("1.0", ((DepNode) tree.getSelectionPath().getLastPathComponent()).getVersion());
        page.views().switchTo(Kind.CONFLICTS);
        assertTrue(((Tree) page.views().view(Kind.CONFLICTS).view()).getSelectionPath().getLastPathComponent() instanceof ConflictsView.Head);
    }

    public void testVerdraengteStelleIstAuchImBaumGewaehlt() {
        DependenciesPanel page = page();
        selectRow(tree(page, Kind.CONFLICTS), "2.0 (höher)");
        settle(page);
        DepNode n = (DepNode) tree(page, Kind.TREE).getSelectionPath().getLastPathComponent();
        assertEquals("2.0", n.getVersion());
        assertEquals(DepNode.State.CONFLICT, n.getState());
    }

    public void testAuswahlUeberstehtDenImportUndEndetMitDemArtefakt() {
        DependenciesPanel page = page();
        selectRow(tree(page, Kind.TREE), "org.lib:core  1.0");
        settle(page);

        trees.put(files.pom("app"), DependencyViewsSample.tree());
        AnalysisResults.getInstance(getProject()).imported();
        settle(page);
        assertEquals(Kind.TREE, page.views().current());
        assertEquals("core", page.views().selection().getArtifactId());
        assertTrue(explained(page), explained(page).contains("org.lib:core"));

        trees.put(files.pom("app"), tree("app", "org.other:other:1"));
        AnalysisResults.getInstance(getProject()).imported();
        settle(page);
        assertNull(page.views().selection());
        assertFalse("keine Erklärung zu einem Artefakt, das es nicht mehr gibt", page.canCopyMarkdown());
    }

    public void testGewaehlteAnsichtWirdGemerkt() {
        assertEquals(Kind.CONFLICTS, page().views().current());
        page().views().switchTo(Kind.TREE);
        assertEquals(Kind.TREE, page().views().current());
    }

    public void testAufgeklapptesBleibtNachSucheUndImport() {
        DependenciesPanel page = page();
        Tree tree = tree(page, Kind.TREE);
        int closed = tree.getRowCount();
        tree.expandRow(0);
        List<String> open = rows(tree);
        assertTrue(open.size() > closed);

        page.views().search("core");
        page.views().search("");
        assertEquals(open, rows(tree));

        trees.put(files.pom("app"), DependencyViewsSample.tree());
        AnalysisResults.getInstance(getProject()).imported();
        settle(page);
        assertEquals(open, rows(tree));
    }

    // ---- Hintergrund ------------------------------------------------------------------------

    public void testSchnellerModulwechselZeigtNieDasVorigeModul() {
        DependenciesPanel page = page();
        CountDownLatch app = new CountDownLatch(1);
        slow.put(files.pom("app"), app);
        page.show(files.pom("web"), "org.web", "only");
        settle(page);
        page.show(files.pom("app"), "org.lib", "core");
        assertEquals("beim Laden steht nichts vom vorigen Modul da", ModuleDependencies.State.LOADING, page.views().data().state());
        assertFalse(page.canCopyMarkdown());

        page.show(files.pom("web"), "org.web", "only");
        settle(page);
        app.countDown();
        // Die verworfene Rechnung meldet sich erst jetzt zurück
        long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
        while (System.nanoTime() < until) {
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        }
        assertEquals("web", page.views().data().tree().getArtifactId());
        assertTrue(explained(page), explained(page).contains("org.web:only"));
    }

    public void testAbbrechenLaesstKeineLadeanzeigeStehen() {
        DependenciesPanel page = page();
        slow.put(files.pom("web"), new CountDownLatch(1));
        page.show(files.pom("web"), "org.web", "only");
        assertTrue(page.isRunning());
        page.cancelRunning();
        assertFalse(page.isRunning());
        assertEquals(ModuleDependencies.State.NOT_LOADED, page.views().data().state());
    }

    // ---- Große Bäume ------------------------------------------------------------------------

    public void testGrosserBaumEntstehtErstBeimAufklappen() {
        DepNode root = tree("app");
        int nodes = 0;
        for (int i = 0; i < 20; i++) {
            DepNode a = root.add(new DepNode("org.big", "a" + i, "jar", null, "1", "compile"));
            for (int j = 0; j < 20; j++) {
                DepNode b = a.add(new DepNode("org.big", "b" + i + "-" + j, "jar", null, "1", "compile"));
                for (int k = 0; k < 15; k++) {
                    b.add(new DepNode("org.big", "leaf" + i + "-" + j + "-" + k, "jar", null, "1", "compile"));
                    nodes++;
                }
            }
        }
        assertTrue(nodes >= 5_000);
        trees.put(files.pom("app"), root);
        DependenciesPanel page = page();
        Tree tree = tree(page, Kind.TREE);

        assertEquals("nur die direkten Dependencies", 20, tree.getRowCount());
        assertEquals("nur die Kinder der Wurzel erfragt", 1, ((LazyTreeModel) tree.getModel()).loadedNodes());
        tree.expandRow(3);
        assertEquals(40, tree.getRowCount());
        assertEquals(2, ((LazyTreeModel) tree.getModel()).loadedNodes());

        page.views().search("leaf");
        // 200 Treffer liegen unter a0 (15 je b): 20 + 14 aufgeklappte b
        assertEquals("höchstens 200 Treffer aufgeklappt, volle Zweige zu Ende", 20 + 20 + 14 * 15, tree.getRowCount());
        String status = page.views().view(Kind.TREE).status();
        assertTrue(status, status.contains("200") && status.contains("6.000"));
    }

    // ---- Leere Zustände ---------------------------------------------------------------------

    private static String empty(DependenciesPanel page, Kind kind) {
        page.views().switchTo(kind);
        return page.views().view(kind).view() instanceof JBList<?> l ? l.getEmptyText().getText() : ((Tree) page.views().view(kind).view()).getEmptyText().getText();
    }

    public void testJederLeereZustandHatSeinenText() {
        trees.put(files.pom("app"), null);
        for (Kind kind : Kind.values()) {
            assertEquals("Für dieses Modul liegt kein aufgelöster Baum vor.", empty(page(), kind));
        }
        trees.put(files.pom("app"), tree("app"));   // die POM nennt Dependencies, der Baum keine
        for (Kind kind : Kind.values()) {
            assertEquals("Für dieses Modul liegt kein aufgelöster Baum vor.", empty(page(), kind));
        }
        trees.put(files.pom("app"), tree("app", "org.a:a:1"));
        assertEquals("Keine Versionskonflikte in diesem Modul.", empty(page(), Kind.CONFLICTS));

        trees.put(files.pom("app"), DependencyViewsSample.tree());
        DependenciesPanel searched = page();
        searched.views().search("gibt es nicht");
        for (Kind kind : Kind.values()) {
            assertEquals("Nichts passt zur Suche.", empty(searched, kind));
        }
        modules.clear();
        for (Kind kind : Kind.values()) {
            assertEquals("Kein Maven-Projekt gefunden.", empty(page(), kind));
        }
    }

    public void testSucheWirktInAllenAnsichten() {
        DependenciesPanel page = page();
        page.views().search("CLIENT");
        assertEquals(0, tree(page, Kind.CONFLICTS).getRowCount());
        page.views().switchTo(Kind.LIST);
        assertEquals(1, ((JBList<?>) page.views().view(Kind.LIST).view()).getItemsCount());
        assertTrue(rows(tree(page, Kind.TREE)).get(0).startsWith("org.lib:client"));
    }

    // ---- Umgekehrter Baum -------------------------------------------------------------------

    public void testUmgekehrterBaumNenntAlleDieEsMitbringen() {
        Tree tree = tree(page(), Kind.REVERSE);
        List<String> top = rows(tree);
        assertEquals("je Artefakt und Classifier eine Zeile: " + top, 5, top.size());
        expand(tree, "org.lib:core  1.0");
        expand(tree, "org.lib:json");
        List<String> rows = rows(tree);
        assertTrue(rows.toString(), rows.contains("org.lib:client  1.0  verlangt 2.0, verdrängt, es gilt 1.0"));
        assertTrue(rows.toString(), rows.contains("org.example:app  dieses Modul"));
        assertTrue(rows.toString(), rows.contains("org.lib:client  1.0  verlangt 3.0, dependencyManagement setzt 2.5"));
        assertTrue("auch über die doppelte Stelle: " + rows,
                rows.contains("org.lib:util  5.0  verlangt 3.0, dependencyManagement setzt 2.5"));
    }

    private static void expand(Tree tree, String start) {
        List<String> rows = rows(tree);
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).startsWith(start)) {
                tree.expandRow(i);
                return;
            }
        }
        fail(start + " nicht in " + rows);
    }

    public void testWerBringtDasMitSpringtAusJederAnsichtUndKlapptAuf() {
        for (Kind kind : Kind.values()) {
            DependenciesPanel page = page();
            page.views().search("json");
            page.views().switchTo(kind);
            page.views().showWhoBrings(page.views().data().find("org.lib", "json"));
            assertEquals(Kind.REVERSE, page.views().current());
            Tree tree = (Tree) page.views().view(Kind.REVERSE).view();
            assertTrue(tree.isExpanded(tree.getSelectionPath()));
            assertEquals(2, tree.getModel().getChildCount(tree.getSelectionPath().getLastPathComponent()));
        }
    }

    public void testZeileTiefImZweigBleibtGewaehltUndF4FuehrtZurForderung() {
        HeadlessDataManager.fallbackToProductionDataManager(getTestRootDisposable());
        DependenciesPanel page = page();
        Tree tree = tree(page, Kind.REVERSE);
        expand(tree, "org.lib:json");
        selectRow(tree, "org.lib:client  1.0  verlangt 3.0");
        settle(page);
        assertTrue(explained(page), explained(page).contains("org.lib:client"));
        Navigatable target = CommonDataKeys.NAVIGATABLE.getData(DataManager.getInstance().getDataContext(tree));
        assertTrue("" + target, target instanceof OpenFileDescriptor d && d.getFile().getName().equals("client-1.0.pom"));

        trees.put(files.pom("app"), DependencyViewsSample.tree());
        AnalysisResults.getInstance(getProject()).imported();
        settle(page);
        assertEquals("dieselbe Zeile unter json, nicht client ganz oben", 3, tree.getSelectionPath().getPathCount());
    }

    public void testModulzeileLaesstDieErklaerungStehen() {
        DependenciesPanel page = page();
        page.show(files.pom("app"), "org.lib", "client");
        settle(page);
        page.views().showWhoBrings(page.views().selection());
        selectRow((Tree) page.views().view(Kind.REVERSE).view(), "org.example:app");
        settle(page);
        assertTrue(explained(page), explained(page).contains("org.lib:client"));
        assertEquals("client", page.views().selection().getArtifactId());
    }

    public void testRichtungWirdGemerktUndGiltBeimWechselDesReiters() {
        DependenciesPanel page = page();
        page.views().switchTo(Kind.REVERSE);
        page.views().switchTo(Kind.LIST);
        UIUtil.findComponentOfType(page, JTabbedPane.class).setSelectedIndex(2);
        assertEquals(Kind.REVERSE, page.views().current());
        assertEquals(Kind.REVERSE, page().views().current());
    }

    public void testSucheImUmgekehrtenBaumNenntDieObergrenze() {
        DepNode root = tree("app");
        for (int i = 0; i < 300; i++) {
            root.add(new DepNode("org.big", "a" + i, "jar", null, "1", "compile"));
        }
        trees.put(files.pom("app"), root);
        DependenciesPanel page = page();
        Tree tree = tree(page, Kind.REVERSE);
        assertEquals(300, tree.getRowCount());
        page.views().search("org.big");
        assertEquals("200 Treffer zeigen, wer sie mitbringt", 500, tree.getRowCount());
        String status = page.views().view(Kind.REVERSE).status();
        assertTrue(status, status.contains("200") && status.contains("300"));
    }

    // ---- Sprünge und Bedienung --------------------------------------------------------------

    public void testSprungErklaertInJederAnsichtAuchOhneEintragImBaum() {
        DependenciesPanel page = page();
        for (Kind kind : Kind.values()) {
            page.views().switchTo(kind);
            page.show(files.pom("app"), "org.lib", "client");
            settle(page);
            assertEquals("client", page.views().selection().getArtifactId());
            assertTrue(explained(page), explained(page).contains("org.lib:client"));

            page.show(files.pom("app"), "org.none", "none");
            settle(page);
            assertNull(page.views().selection());
            assertTrue(explained(page), explained(page).contains("org.none:none"));
        }
    }

    public void testImportWaehrendEinesSprungsVerschlucktIhnNicht() {
        DependenciesPanel page = page();
        page.show(files.pom("web"), "org.web", "only");
        AnalysisResults.getInstance(getProject()).imported();
        settle(page);
        assertTrue(explained(page), explained(page).contains("org.web:only"));
    }

    public void testF4KopierenUndKontextmenueInAllenAnsichten() throws Exception {
        HeadlessDataManager.fallbackToProductionDataManager(getTestRootDisposable());
        DependenciesPanel page = page();
        page.show(files.pom("app"), "org.lib", "core");
        settle(page);
        for (Kind kind : Kind.values()) {
            page.views().switchTo(kind);
            Component view = page.views().view(kind).view();
            var context = DataManager.getInstance().getDataContext(view);
            Navigatable target = CommonDataKeys.NAVIGATABLE.getData(context);
            assertTrue(kind + ": " + target, target instanceof OpenFileDescriptor d && d.getFile().getPath().endsWith("app/pom.xml"));
            PlatformDataKeys.COPY_PROVIDER.getData(context).performCopy(context);
            assertEquals(kind.name(), "org.lib:core:1.0", CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor));
            assertTrue(kind.name(), view.getMouseListeners().length > 0);
        }
    }

    public void testImBaumZeigenSpringtZurStelle() {
        DependenciesPanel page = page();
        selectRow(tree(page, Kind.CONFLICTS), "2.0 (höher)");
        page.views().view(Kind.CONFLICTS).view().getActionMap().get("md.tree").actionPerformed(null);
        assertEquals(Kind.TREE, page.views().current());
        assertEquals("2.0", ((DepNode) ((Tree) page.views().view(Kind.TREE).view()).getSelectionPath().getLastPathComponent()).getVersion());
    }

    public void testUmschalterIstPerTastaturErreichbarUndErklaertSich() {
        JTabbedPane tabs = UIUtil.findComponentOfType(page(), JTabbedPane.class);
        assertTrue(tabs.isFocusable());
        assertEquals("Konflikte (3)", tabs.getTitleAt(0));
        assertTrue(tabs.getToolTipTextAt(0).contains("innerhalb des gewählten Moduls"));
        for (int i = 0; i < tabs.getTabCount(); i++) {
            assertNotNull(tabs.getTitleAt(i), tabs.getToolTipTextAt(i));
        }
    }
}
