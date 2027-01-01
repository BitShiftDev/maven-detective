package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.ide.DataManager;
import com.intellij.ide.impl.HeadlessDataManager;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.Disposer;
import com.intellij.pom.Navigatable;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.ui.UiInterceptors;
import com.intellij.ui.components.JBList;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.util.ui.UIUtil;
import com.intellij.util.ui.tree.TreeUtil;
import io.github.bitshiftdev.mavendetective.core.diagnosis.Diagnosis;
import io.github.bitshiftdev.mavendetective.core.model.BuildFailure;
import io.github.bitshiftdev.mavendetective.idea.DependencyViews.Kind;
import org.jetbrains.annotations.NotNull;

import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.text.JTextComponent;
import java.awt.Color;
import java.awt.Component;
import java.awt.Point;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/** Der Rechtsklick gilt der Zeile unter dem Mauszeiger, nicht der zuvor gewählten. */
public class RightClickTest extends ChangeTestCase {

    /** Die Liste ist alphabetisch: a, b, lib, x. */
    private static final int A = 0;
    private static final int B = 1;
    private static final int LIB_ROW = 2;

    private DependencyViews views;

    private JBList<?> list() {
        views = page().views();
        views.switchTo(Kind.LIST);
        return (JBList<?>) views.view(Kind.LIST).view();
    }

    /** Wählt den Eintrag des Kontextmenüs und liefert den Titel des Dialogs. */
    private String dialog(String entry) {
        List<String> titles = new ArrayList<>();
        UiInterceptors.register(new UiInterceptors.UiInterceptor<>(ChangeDialog.class) {
            @Override
            protected void doIntercept(@NotNull ChangeDialog dialog) {
                titles.add(dialog.getTitle());
                dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
            }
        });
        for (AnAction action : views.actions(Kind.LIST)) {
            if (entry.equals(action.getTemplatePresentation().getText())) {
                action.actionPerformed(TestActionEvent.createTestEvent(action));
                return titles.get(0);
            }
        }
        throw new AssertionError(entry + " fehlt");
    }

    public void testAenderungenInDerListeBekommenDieAngeklickteZeile() {
        List<BiConsumer<JComponent, Point>> clicks = List.of(Clicks::right, Clicks::rightOnRelease);
        for (BiConsumer<JComponent, Point> click : clicks) {
            JBList<?> list = list();

            list.setSelectedIndex(A);
            click.accept(list, Clicks.row(list, LIB_ROW));
            assertEquals("org.lib:lib", views.selection().ga());
            assertEquals("org.lib:lib ausschließen", dialog("Ausschließen…"));

            list.setSelectedIndex(A);
            click.accept(list, Clicks.row(list, LIB_ROW));
            assertEquals("Version von org.lib:lib festlegen", dialog("Version festlegen…"));

            list.setSelectedIndex(LIB_ROW);
            click.accept(list, Clicks.row(list, B));
            assertEquals("org.b:b entfernen", dialog("Entfernen…"));
        }
    }

    public void testErklaerungGehoertZurAngeklicktenZeile() {
        DependenciesPanel page = page();
        page.views().switchTo(Kind.LIST);
        JBList<?> list = (JBList<?>) page.views().view(Kind.LIST).view();
        list.setSelectedIndex(A);
        settle(page);

        Clicks.right(list, Clicks.row(list, LIB_ROW));
        settle(page);

        contains(page.markdown(), LIB);
    }

    /** Die Erklärung lädt noch, wenn das Menü aufgeht; „Jump to Source“ steht trotzdem da und wartet auf das Ziel. */
    public void testJumpToSourceSchonBeimErstenRechtsklick() {
        HeadlessDataManager.fallbackToProductionDataManager(getTestRootDisposable());
        DependenciesPanel page = page();
        for (Kind kind : new Kind[] {Kind.LIST, Kind.TREE}) {
            page.views().switchTo(kind);
            JComponent view = page.views().view(kind).view();
            page.views().select(page.views().data().find("org.a", "a"));
            settle(page);
            int row = B;   // im Baum sind a und b zugeklappt

            Clicks.right(view, Clicks.row(view, row));
            assertEquals("org.b:b", page.views().selection().ga());
            Navigatable target = CommonDataKeys.NAVIGATABLE.getData(DataManager.getInstance().getDataContext(view));
            assertNotNull(kind.name(), target);
            assertTrue(target.canNavigateToSource());
            target.navigate(true);
            settle(page);

            Editor editor = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
            assertNotNull(kind.name(), editor);
            assertEquals(app, editor.getVirtualFile().toNioPath());
            String text = editor.getDocument().getText();
            assertEquals(text.substring(0, text.indexOf("<artifactId>b<")).split("\n").length,
                    editor.getCaretModel().getLogicalPosition().line, 1);
            FileEditorManager.getInstance(getProject()).closeFile(editor.getVirtualFile());
        }
    }

    public void testJumpToSourceOhneZielSagtEsUndBleibtDanachWeg() throws Exception {
        HeadlessDataManager.fallbackToProductionDataManager(getTestRootDisposable());
        Files.delete(repo.resolve("org/x/x/1/x-1.pom"));
        DependenciesPanel page = page();
        page.views().switchTo(Kind.LIST);
        JComponent view = page.views().view(Kind.LIST).view();

        Clicks.right(view, Clicks.row(view, LIB_ROW));
        CommonDataKeys.NAVIGATABLE.getData(DataManager.getInstance().getDataContext(view)).navigate(true);
        settle(page);

        assertEmpty(FileEditorManager.getInstance(getProject()).getOpenFiles());
        List<String> labels = new ArrayList<>();
        for (JLabel label : UIUtil.findComponentsOfType(page, JLabel.class)) {
            labels.add(label.getText());
        }
        assertContainsElements(labels, "Zu org.lib:lib ist keine Stelle in einer POM bekannt.");
        assertNull(CommonDataKeys.NAVIGATABLE.getData(DataManager.getInstance().getDataContext(view)));
    }

    public void testUnterDerLetztenZeileEndetAuchDieErklaerung() {
        DependenciesPanel page = page();
        for (Kind kind : new Kind[] {Kind.LIST, Kind.TREE, Kind.REVERSE}) {
            page.views().switchTo(kind);
            JComponent view = page.views().view(kind).view();
            page.show(app, "org.a", "a");
            settle(page);
            assertTrue(page.canCopyMarkdown());

            Clicks.right(view, Clicks.below(view));
            settle(page);

            assertFalse(kind.name(), page.canCopyMarkdown());
            assertNull(kind.name(), page.views().selection());
            contains(shown(page), "Dependency links auswählen");
            page.refresh();
            settle(page);
            assertFalse("auch nicht nach dem Neuladen", page.canCopyMarkdown());
        }
    }

    private static String shown(DependenciesPanel page) {
        StringBuilder out = new StringBuilder();
        for (JTextComponent c : UIUtil.findComponentsOfType(UIUtil.findComponentOfType(page, VersionTimeline.class), JTextComponent.class)) {
            out.append(c.getText()).append(' ');
        }
        return out.toString().replaceAll("<[^>]+>|\\s+", " ");
    }

    public void testUnterDerLetztenZeileGiltKeinEintragDerAltenAuswahl() {
        page();
        for (Kind kind : Kind.values()) {
            views = page().views();
            views.switchTo(kind);
            JComponent view = views.view(kind).view();
            views.select(views.data().find("org.lib", "lib"));

            Clicks.right(view, Clicks.below(view));

            assertNull(kind.name(), views.view(kind).selection());
            assertNull(kind.name(), views.view(kind).text());
            assertNull(kind.name(), action(views, kind, "Ausschließen"));
            assertNull(kind.name(), action(views, kind, "Version festlegen"));
        }
    }

    public void testMenuePerTastaturGiltFuerDieAuswahl() {
        JBList<?> list = list();
        list.setSelectedIndex(A);

        Clicks.menuKey(list, Clicks.row(list, LIB_ROW));
        assertEquals(A, list.getSelectedIndex());
        Clicks.menuKey(list, Clicks.below(list));
        assertEquals(A, list.getSelectedIndex());
    }

    public void testDoppelklickUnterDerLetztenZeileSpringtNicht() {
        JBList<?> list = list();
        list.setSelectedIndex(A);
        Clicks.twice(list, Clicks.below(list));
        assertEquals(Kind.LIST, views.current());

        list.setSelectedIndex(LIB_ROW);
        Clicks.twice(list, Clicks.row(list, LIB_ROW));
        assertEquals(Kind.TREE, views.current());
        assertEquals("org.lib:lib", views.selection().ga());
    }

    public void testDoppelklickImUmgekehrtenBaumSpringtWieEnter() {
        views = page().views();
        views.switchTo(Kind.REVERSE);
        Tree tree = (Tree) views.view(Kind.REVERSE).view();
        TreeUtil.expandAll(tree);
        int lib = reverseRow(tree, "org.lib:lib");
        assertTrue("eine Zeile mit Kindern", tree.isExpanded(lib));
        assertEquals("der Doppelklick klappt nicht zusätzlich", 0, tree.getToggleClickCount());
        for (int row : new int[] {lib, lib + 1}) {
            views.switchTo(Kind.REVERSE);
            tree.setSelectionRow(row);
            String chosen = views.selection().ga();
            Clicks.twice(tree, Clicks.row(tree, row));
            assertEquals(Kind.TREE, views.current());
            assertEquals(chosen, views.selection().ga());
        }
        assertEquals("nur dieser Baum", 2, ((Tree) views.view(Kind.TREE).view()).getToggleClickCount());
    }

    public void testDoppelklickAufDenPfeilImUmgekehrtenBaumKlapptNur() {
        views = page().views();
        views.switchTo(Kind.REVERSE);
        Tree tree = (Tree) views.view(Kind.REVERSE).view();
        int lib = reverseRow(tree, "org.lib:lib");
        tree.setSelectionRow(lib);
        Point arrow = Clicks.row(tree, lib);
        arrow.x = 0;
        while (!TreeUtil.isLocationInExpandControl(tree, arrow.x, arrow.y)) {
            assertTrue("kein Pfeil", ++arrow.x < tree.getWidth());
        }
        Clicks.twice(tree, arrow);
        assertEquals(Kind.REVERSE, views.current());
    }

    private static int reverseRow(Tree tree, String ga) {
        for (int i = 0; i < tree.getRowCount(); i++) {
            if (tree.getPathForRow(i).getLastPathComponent() instanceof ReverseDependencies.Item item && ga.equals(item.node().ga())) {
                return i;
            }
        }
        throw new AssertionError(ga + " fehlt");
    }

    public void testVerlaufImBuildDoctor() {
        BuildDoctorPanel panel = new BuildDoctorPanel(getProject());
        Disposer.register(getTestRootDisposable(), panel);
        JBList<BuildDoctorService.Run> history = history(panel);
        DefaultListModel<BuildDoctorService.Run> model = (DefaultListModel<BuildDoctorService.Run>) history.getModel();
        model.addElement(run("neu"));
        model.addElement(run("alt"));
        history.setSelectedIndex(0);

        Clicks.right(history, Clicks.row(history, 1));
        assertEquals("alt", history.getSelectedValue().name());
        Clicks.right(history, Clicks.below(history));
        assertTrue(history.isSelectionEmpty());
    }

    /** Nach einer gewählten Zeile zeichnete der Renderer auch die anderen blau. */
    public void testNurDieGewaehlteZeileDesVerlaufsIstBlau() {
        BuildDoctorPanel panel = new BuildDoctorPanel(getProject());
        Disposer.register(getTestRootDisposable(), panel);
        JBList<BuildDoctorService.Run> history = history(panel);
        history.setBackground(Color.WHITE);
        history.setSelectionBackground(Color.BLUE);

        for (boolean selected : new boolean[] {false, true, false}) {
            Component row = history.getCellRenderer().getListCellRendererComponent(history, run("x"), 0, selected, false);
            assertEquals(selected ? Color.BLUE : Color.WHITE, row.getBackground());
        }
    }

    private static BuildDoctorService.Run run(String name) {
        return new BuildDoctorService.Run(false, 0, new BuildDoctorService.Result(new BuildFailure(BuildFailure.Source.LOG),
                List.<Diagnosis>of(), "[ERROR] x", null, null, null, null, null), name, null);
    }

    @SuppressWarnings("unchecked")
    private static JBList<BuildDoctorService.Run> history(BuildDoctorPanel panel) {
        for (JBList<?> list : UIUtil.findComponentsOfType(panel, JBList.class)) {
            if (list.getEmptyText().getText().equals(MavenDetectiveBundle.message("doctor.history.empty"))) {
                return (JBList<BuildDoctorService.Run>) list;
            }
        }
        throw new AssertionError("Verlauf fehlt");
    }
}
