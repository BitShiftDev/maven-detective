package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ide.DataManager;
import com.intellij.ide.impl.HeadlessDataManager;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.KeepPopupOnPerform;
import com.intellij.openapi.actionSystem.PlatformDataKeys;
import com.intellij.openapi.actionSystem.ToggleAction;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.pom.Navigatable;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.SimpleColoredComponent;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBList;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.util.ui.UIUtil;
import io.github.bitshiftdev.mavendetective.core.deps.ConflictReport;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import io.github.bitshiftdev.mavendetective.idea.DependencyViews.Kind;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectivePanel;
import io.github.bitshiftdev.mavendetective.idea.ui.LazyTreeModel;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import java.awt.Component;
import java.awt.datatransfer.DataFlavor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
        DependencyViewOptions.DEFAULT.save(getProject());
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

    public void testVonEinemSprungAufgeklapptesBleibtBeimNeuladenOffenUndGewaehlt() {
        DependenciesPanel page = page();
        selectRow(tree(page, Kind.CONFLICTS), "2.0 (höher)");
        Tree tree = tree(page, Kind.TREE);   // klappt „client“ auf, um die Stelle zu zeigen
        assertReloadKeepsOpen(page, tree, "org.lib:client");
    }

    public void testVonDerAuswahlAufgeklappterKonfliktBleibtBeimNeuladenOffenUndGewaehlt() {
        DependenciesPanel page = page();
        Tree conflicts = tree(page, Kind.CONFLICTS);
        selectRow(conflicts, "riskant  org.lib:core");
        conflicts.collapsePath(conflicts.getSelectionPath());
        Tree tree = tree(page, Kind.TREE);
        tree.expandRow(0);
        selectRow(tree, "org.lib:core  2.0");
        page.views().switchTo(Kind.CONFLICTS);
        assertReloadKeepsOpen(page, conflicts, "riskant  org.lib:core");
    }

    private void assertReloadKeepsOpen(DependenciesPanel page, Tree tree, String parent) {
        selectRow(tree, parent);
        settle(page);
        List<String> open = rows(tree);
        assertTrue("aufgeklappt: " + open, tree.isExpanded(tree.getSelectionPath()));

        trees.put(files.pom("app"), DependencyViewsSample.tree());
        page.refresh();
        settle(page);

        assertEquals(open, rows(tree));
        assertTrue(text(tree, tree.getLeadSelectionRow()).startsWith(parent));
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
        assertEquals(ModuleDependencies.State.CANCELLED, page.views().data().state());
    }

    public void testAbbruchDesBaumsZeigtNichtsVomVorigenModulUndLaedtAufWunschNeu() {
        DependenciesPanel page = page();
        selectRow(tree(page, Kind.TREE), "org.lib:core  1.0");
        settle(page);
        CountDownLatch web = new CountDownLatch(1);
        slow.put(files.pom("web"), web);
        page.show(files.pom("web"), "org.web", "only");
        pressStop(page);

        Tree tree = tree(page, Kind.TREE);
        assertEquals(List.of(), rows(tree));
        String empty = tree.getEmptyText().toString();
        assertTrue(empty, empty.contains("Das Laden wurde abgebrochen."));
        assertTrue(empty, empty.contains("Neu laden"));
        assertFalse("keine Erklärung aus dem vorigen Modul", page.canCopyMarkdown());

        web.countDown();
        page.refresh();
        settle(page);
        assertTrue("der Sprung von vorhin: " + explained(page), explained(page).contains("org.web:only"));
    }

    public void testAbbruchDesNeuladensNenntDenVorigenStand() {
        DependenciesPanel page = page();
        CountDownLatch app = new CountDownLatch(1);
        slow.put(files.pom("app"), app);
        page.refresh();
        pressStop(page);
        assertEquals("Das Neuladen wurde abgebrochen. Zu sehen ist der vorige Stand.", page.views().cancelledText());

        app.countDown();
        clickReload(page);
        settle(page);
        assertEquals("", page.views().cancelledText());
        assertEquals(ModuleDependencies.State.LOADED, page.views().data().state());
    }

    public void testAbbruchDerErklaerungBietetSieErneutAn() {
        DependenciesPanel page = page();
        selectRow(tree(page, Kind.TREE), "org.lib:core  1.0");
        pressStop(page);
        assertFalse(page.canCopyMarkdown());

        // Ein weiterer Abbruch betrifft nur die Größen; der Hinweis zur Erklärung bleibt stehen
        page.views().apply(page.views().options().withSizes(true));
        pressStop(page);
        page.views().apply(page.views().options().withSizes(false));

        clickReload(page);
        settle(page);
        assertTrue(explained(page), explained(page).contains("org.lib:core"));
    }

    public void testAbbruchDerGroessenBietetSieErneutAn() {
        DependenciesPanel page = page();
        page.views().apply(page.views().options().withSizes(true));
        pressStop(page);
        assertEquals("Die Größen der JARs fehlen: Das Lesen wurde abgebrochen.", page.views().cancelledText());

        clickReload(page);
        settle(page);
        assertEquals("", page.views().cancelledText());
    }

    /** „Abbrechen“ aus der Symbolleiste der Seite; aktiv genau so lange, wie etwas lädt. */
    private static void pressStop(DependenciesPanel page) {
        AnAction stop = ActionManager.getInstance().getAction("MavenDetective.Stop");
        boolean found = false;
        for (JComponent c : UIUtil.findComponentsOfType(page, JComponent.class)) {
            found |= c instanceof ActionToolbar toolbar
                    && List.of(((DefaultActionGroup) toolbar.getActionGroup()).getChildren(ActionManager.getInstance())).contains(stop);
        }
        assertTrue("Die Symbolleiste hat keinen Knopf zum Abbrechen", found);
        AnActionEvent event = TestActionEvent.createTestEvent(stop, SimpleDataContext.getSimpleContext(DetectivePanel.KEY, page));
        stop.update(event);
        assertTrue("aktiv beim Laden", event.getPresentation().isEnabled());
        stop.actionPerformed(event);
        stop.update(event);
        assertFalse("danach nicht mehr", event.getPresentation().isEnabled());
    }

    private static void clickReload(DependenciesPanel page) {
        for (ActionLink link : UIUtil.findComponentsOfType(page, ActionLink.class)) {
            if ("Neu laden".equals(link.getText()) && link.getParent().isVisible()) {
                link.doClick();
                return;
            }
        }
        fail("kein Link zum Neuladen");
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
            assertEquals(MavenDetectiveBundle.message("empty.no.tree"), empty(page(), kind));
        }
        trees.put(files.pom("app"), tree("app"));   // die POM nennt Dependencies, der Baum keine
        for (Kind kind : Kind.values()) {
            assertEquals(MavenDetectiveBundle.message("empty.no.tree"), empty(page(), kind));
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
        assertTrue(rows.toString(), rows.contains("org.lib:client  1.0  verlangt 2.0, verdrängt"));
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

    // ---- Scope-Filter -----------------------------------------------------------------------

    private static void only(DependenciesPanel page, DependencyScope... scopes) {
        page.views().apply(new DependencyViewOptions(Set.of(scopes), page.views().options().groupIds(), page.views().options().sizes()));
    }

    private static String conflictsTitle(DependenciesPanel page) {
        return UIUtil.findComponentOfType(page, JTabbedPane.class).getTitleAt(0);
    }

    /** {@code app → a (compile) → t (test)} und je ein Eintrag in den übrigen Scopes. */
    private static DepNode scoped() {
        DepNode root = tree("app", "org.s:a:1");
        root.getChildren().get(0).add(new DepNode("org.s", "t", "jar", null, "1", "test"));
        for (String scope : List.of("runtime", "provided", "system")) {
            root.add(new DepNode("org.s", scope, "jar", null, "1", scope));
        }
        return root;
    }

    public void testFilterMenueBleibtBeimUmschaltenDerScopesOffen() {
        DefaultActionGroup filter = (DefaultActionGroup) page().views().settings().get(0);
        int scopes = 0;
        for (AnAction action : filter.getChildren(ActionManager.getInstance())) {
            if (action instanceof ToggleAction) {
                scopes++;
                assertEquals(KeepPopupOnPerform.Always, action.getTemplatePresentation().getKeepPopupOnPerform());
            }
        }
        assertEquals(DependencyScope.values().length, scopes);
    }

    public void testFilterLaesstElternStehenUndNenntDieAnderenNicht() {
        trees.put(files.pom("app"), scoped());
        DependenciesPanel page = page();
        only(page, DependencyScope.TEST);
        Tree tree = tree(page, Kind.TREE);
        assertEquals(List.of("org.s:a  1  compile"), rows(tree));
        tree.expandRow(0);
        assertEquals(List.of("org.s:a  1  compile", "org.s:t  1  test"), rows(tree));
        page.views().switchTo(Kind.LIST);
        assertEquals(1, ((JBList<?>) page.views().view(Kind.LIST).view()).getItemsCount());
        assertEquals(List.of("org.s:t  1  test"), rows(tree(page, Kind.REVERSE)));

        page.views().search("org.s:a");
        assertEquals("nur als Elternteil da, also kein Treffer", 0, tree(page, Kind.TREE).getRowCount());
        assertEquals("Der Scope-Filter blendet alle Einträge aus.", empty(page, Kind.TREE));
    }

    public void testKonfliktBleibtGanzSichtbarUndDerReiterZaehltBeides() {
        DependenciesPanel page = page();
        assertEquals("Konflikte (3)", conflictsTitle(page));
        DepNode tree = DependencyViewsSample.tree();
        // eine einzige Stelle im Scope test genügt: core bleibt mit allen Stellen
        tree.getChildren().get(0).add(new DepNode("org.lib", "mid", "jar", null, "1", "test"))
                .add(new DepNode("org.lib", "core", "jar", null, "0.9", "test").setState(DepNode.State.CONFLICT).setRelatedVersion("1.0"));
        trees.put(files.pom("app"), tree);
        page.refresh();
        settle(page);
        List<String> before = new ArrayList<>();
        for (String row : rows(tree(page, Kind.CONFLICTS))) {
            if (!row.startsWith("riskant") || row.contains("core")) {
                before.add(row);
            }
        }
        only(page, DependencyScope.TEST);
        assertEquals("Konflikte (1 von 3)", conflictsTitle(page));
        List<String> rows = rows(tree(page, Kind.CONFLICTS));
        assertTrue(rows.toString(), rows.get(0).startsWith("riskant  org.lib:core  1.0"));
        assertEquals("alle Stellen: " + rows, 4, rows.size());
        assertTrue(before.containsAll(rows));
        assertTrue(page.views().view(Kind.CONFLICTS).status().startsWith("Ohne Filter: "));
    }

    public void testAllesAusgeblendetIstNieKeineKonflikte() {
        DependenciesPanel page = page();
        page.views().apply(page.views().options().withScope(DependencyScope.TEST, false));
        assertEquals("Filter zeigt nur: compile, runtime, provided, system", page.views().filterText());
        only(page, DependencyScope.SYSTEM);
        assertEquals("Konflikte (0 von 3)", conflictsTitle(page));
        for (Kind kind : Kind.values()) {
            assertEquals("Der Scope-Filter blendet alle Einträge aus.", empty(page, kind));
            assertEquals("Filter zeigt nur: system", page.views().filterText());
        }
        only(page);
        assertEquals("Im Filter ist kein Scope gewählt.", page.views().filterText());
        page.views().search("gibt es nicht");
        assertEquals("Nichts passt zur Suche.", empty(page, Kind.TREE));
        page.views().resetFilter();
        assertEquals("", page.views().filterText());
        assertEquals("Konflikte (3)", conflictsTitle(page));
    }

    public void testSprungAufAusgeblendetesErklaertUndBietetZuruecksetzenAn() {
        DependenciesPanel page = page();
        for (Kind kind : Kind.values()) {
            UIUtil.findComponentOfType(page, SearchTextField.class).setText("client");
            only(page, DependencyScope.TEST);
            page.views().switchTo(kind);
            page.show(files.pom("app"), "org.lib", "json");
            settle(page);
            assertTrue(explained(page), explained(page).contains("org.lib:json"));
            assertEquals("Der Filter verbirgt org.lib:json.", page.views().filterText());
            page.views().resetFilter();
            assertEquals("", page.views().filterText());
            assertEquals(kind + ": nach dem Zurücksetzen auch zu sehen", "json", page.views().view(kind).selection().getArtifactId());
        }
    }

    public void testWerBringtDasMitKlapptNachDemZuruecksetzenAuf() {
        DependenciesPanel page = page();
        only(page, DependencyScope.TEST);
        page.views().showWhoBrings(page.views().data().find("org.lib", "json"));
        assertEquals("Der Filter verbirgt org.lib:json.", page.views().filterText());
        page.views().resetFilter();
        Tree tree = (Tree) page.views().view(Kind.REVERSE).view();
        assertTrue(tree.isExpanded(tree.getSelectionPath()));
    }

    public void testAuswahlUndOffeneZweigeBleibenBeiFilterGroupIdUndGroesse() {
        DependenciesPanel page = page();
        for (Kind kind : List.of(Kind.TREE, Kind.REVERSE)) {
            Tree tree = tree(page, kind);
            expand(tree, kind == Kind.TREE ? "org.lib:client" : "org.lib:json");
            tree.setSelectionRow(kind == Kind.TREE ? 1 : tree.getRowCount() - 2);
            settle(page);
            List<String> rows = rows(tree);
            int selected = tree.getLeadSelectionRow();
            page.views().apply(page.views().options().withScope(DependencyScope.RUNTIME, false));
            page.views().apply(page.views().options().withSizes(true));
            settle(page);
            assertEquals(rows.size(), tree.getRowCount());
            page.views().apply(page.views().options().withSizes(false));
            page.views().apply(page.views().options().withGroupIds(false));
            assertEquals(rows.size(), tree.getRowCount());
            only(page, DependencyScope.TEST);
            page.views().apply(DependencyViewOptions.DEFAULT);
            assertEquals(rows, rows(tree));
            assertEquals(selected, tree.getLeadSelectionRow());
        }
    }

    public void testEinstellungenUeberstehenEinenNeustart() {
        page().views().apply(new DependencyViewOptions(Set.of(DependencyScope.COMPILE, DependencyScope.TEST), false, true));
        DependencyViewOptions again = page().views().options();
        assertEquals(Set.of(DependencyScope.COMPILE, DependencyScope.TEST), again.scopes());
        assertFalse(again.groupIds());
        assertTrue(again.sizes());
    }

    // ---- groupId und Größe ------------------------------------------------------------------

    public void testOhneGroupIdBleibenGleicheNamenUnterscheidbar() {
        trees.put(files.pom("app"), tree("app", "org.b:same:1", "org.a:same:1", "org.b:other:1"));
        DependenciesPanel page = page();
        page.views().apply(page.views().options().withGroupIds(false));
        assertEquals(List.of("org.b:same  1", "org.a:same  1", "other  1"), rows(tree(page, Kind.TREE)));
        assertEquals(List.of("org.a:same  1", "org.b:same  1", "other  1"), sorted(rows(tree(page, Kind.REVERSE))));

        page.views().search("org.b:other");
        Tree tree = tree(page, Kind.TREE);
        assertEquals("Suche mit vollen Koordinaten", List.of("other  1"), rows(tree));
        tree.setSelectionRow(0);
        assertEquals("org.b:other:1", page.views().view(Kind.TREE).text());
    }

    private static List<String> sorted(List<String> rows) {
        List<String> out = new ArrayList<>(rows);
        out.sort(null);
        return out;
    }

    public void testKonflikteOhneGroupIdNennenAuchDenWegKurz() {
        DependenciesPanel page = page();
        page.views().apply(page.views().options().withGroupIds(false));
        List<String> rows = rows(tree(page, Kind.CONFLICTS));
        assertTrue(rows.toString(), rows.get(0).startsWith("riskant  core  1.0"));
        assertFalse(rows.toString(), String.join(" ", rows).contains("org.lib"));
        assertTrue(rows.toString(), rows.get(1).contains("verlangt von client:1.0"));
    }

    public void testGroesseStehtNurAufWunschUndNieAlsNull() throws Exception {
        Path jar = files.repo.resolve("org/lib/client/1.0/client-1.0.jar");
        Files.createDirectories(jar.getParent());
        Files.write(jar, new byte[2_000]);
        DependenciesPanel page = page();
        Tree tree = tree(page, Kind.TREE);
        assertEquals("org.lib:client  1.0", rows(tree).get(0));
        page.views().apply(page.views().options().withSizes(true));
        assertTrue("im Hintergrund", page.isRunning());
        int width = tree.getRowBounds(0).width;
        settle(page);
        assertTrue("die Zeile bekommt Platz für die Größe", tree.getRowBounds(0).width > width);
        expand(tree, "org.lib:client");
        List<String> rows = rows(tree);
        assertEquals("org.lib:client  1.0  " + StringUtil.formatFileSize(2_000), rows.get(0));
        assertTrue("verdrängt, also ohne Größe: " + rows, rows.contains("org.lib:core  2.0  verdrängt, es gilt 1.0"));
        assertTrue(rows.toString(), rows.contains("org.lib:core  1.0  JAR fehlt lokal"));
        assertTrue(rows(tree(page, Kind.REVERSE)).contains("org.lib:core  1.0  JAR fehlt lokal"));

        page.views().apply(page.views().options().withSizes(true).withGroupIds(false));
        page.views().apply(page.views().options().withSizes(false));
        assertFalse("nichts läuft weiter", page.isRunning());
        assertEquals("client  1.0", rows(tree(page, Kind.TREE)).get(0));
    }

    public void testOhneLesbarePomBleibtKeineMeldungZurGroesseStehen() throws Exception {
        DependenciesPanel page = page();
        page.views().switchTo(Kind.TREE);
        Files.writeString(files.pom("app"), "<project>");
        IdeCaches.clear();
        page.refresh();
        settle(page);
        assertNotNull("der Baum aus dem IDE-Modell ist trotzdem da", page.views().data().tree());
        assertNull(page.views().data().conflicts());
        page.views().apply(page.views().options().withSizes(true));
        assertNotNull(status(page, "JAR-Größen werden gelesen…"));
        settle(page);
        assertNull(status(page, "JAR-Größen werden gelesen…"));
    }

    public void testNichtLesbarePomNenntDenAltenStandUndBietetNeuLadenAn() throws Exception {
        String pom = Files.readString(files.pom("app"));
        DependenciesPanel page = page();
        for (Kind kind : Kind.values()) {
            page.views().switchTo(kind);
            assertEquals(kind.name(), "", page.views().staleText());
        }
        Files.writeString(files.pom("app"), "<project>");
        imported(page);

        assertEquals("Die POM des Moduls ist nicht lesbar.", empty(page, Kind.CONFLICTS));
        assertTrue(emptyLines(page).toString(), emptyLines(page).contains("Maven-Projekt neu laden"));
        assertEquals("die leere Ansicht sagt es schon", "", page.views().staleText());
        for (Kind kind : List.of(Kind.LIST, Kind.TREE, Kind.REVERSE)) {
            page.views().switchTo(kind);
            assertEquals(kind.name(), "Die POM ist nicht lesbar. Zu sehen ist der Stand vom letzten erfolgreichen Import.",
                    page.views().staleText());
        }
        ActionLink link = UIUtil.uiTraverser(page).filter(ActionLink.class).filter(l -> "Maven-Projekt neu laden".equals(l.getText())).first();
        assertTrue(link.getParent().isVisible());

        Files.writeString(files.pom("app"), pom);
        imported(page);
        assertEquals("", page.views().staleText());
        assertFalse(link.getParent().isVisible());
        page.views().switchTo(Kind.CONFLICTS);
        assertFalse(rows(tree(page, Kind.TREE)).isEmpty());
        assertNotNull(page.views().data().conflicts());
    }

    /** Alle Zeilen des leeren Zustands der Konflikte, auch der Link. */
    private static List<String> emptyLines(DependenciesPanel page) {
        List<String> out = new ArrayList<>();
        Tree tree = (Tree) page.views().view(Kind.CONFLICTS).view();
        for (Object line : tree.getEmptyText().getWrappedFragmentsIterable()) {
            out.add(line.toString());
        }
        return out;
    }

    private void imported(DependenciesPanel page) {
        IdeCaches.clear();
        AnalysisResults.getInstance(getProject()).imported();
        settle(page);
    }

    /** Sichtbare Statuszeile mit diesem Text; {@code null}, wenn sie nicht dasteht. */
    private static JLabel status(DependenciesPanel page, String text) {
        return UIUtil.uiTraverser(page).filter(JLabel.class).filter(l -> l.isVisible() && text.equals(l.getText())).first();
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

    /** Die IDE nennt die Module in der Reihenfolge, in der sie sie einliest; die Vorauswahl bleibt das erste davon. */
    @SuppressWarnings("unchecked")
    public void testModulListeIstSortiertDieVorauswahlBleibt() {
        for (String name : new String[] {"module10", "Zebra", "module2", "alpha"}) {
            addModule(name, tree(name));
        }
        DependenciesPanel page = page();
        ComboBox<IdeMaven.ModuleRef> box = UIUtil.findComponentOfType(page, ComboBox.class);
        List<String> shown = new ArrayList<>();
        for (int i = 0; i < box.getItemCount(); i++) {
            shown.add(box.getItemAt(i).displayName());
        }
        assertEquals(List.of("alpha", "app", "module2", "module10", "web", "Zebra"), shown);
        assertEquals("app", box.getItem().displayName());
        assertEquals("andere Seiten sehen die Reihenfolge der IDE", "app", IdeMaven.modules(getProject()).get(0).displayName());

        page.show(files.pom("module2"), "org.lib", "core");
        page.refresh();
        settle(page);
        assertEquals("module2", box.getItem().displayName());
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

    /** Der Kopf steht für das direkt deklarierte Artefakt, die Zeile darunter für eine transitive Stelle. */
    public void testAusschliessenUnterscheidetKonfliktUndStelle() {
        DependenciesPanel page = page();
        Tree tree = tree(page, Kind.CONFLICTS);
        selectRow(tree, "2.0 (höher)");
        assertTrue(excludeTexts(page).toString(), excludeTexts(page).contains("Ausschließen…"));
        assertEquals("org.lib:client", page.views().view(Kind.CONFLICTS).place().path().get(0).ga());

        tree.setSelectionRow(0);
        assertTrue(excludeTexts(page).toString(), excludeTexts(page).contains("Ausschließen… (direkte Dependency)"));
        assertNull(page.views().view(Kind.CONFLICTS).place());
    }

    private static List<String> excludeTexts(DependenciesPanel page) {
        List<String> out = new ArrayList<>();
        for (AnAction action : page.views().actions(Kind.CONFLICTS)) {
            out.add(String.valueOf(action.getTemplatePresentation().getText()));
        }
        return out;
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
