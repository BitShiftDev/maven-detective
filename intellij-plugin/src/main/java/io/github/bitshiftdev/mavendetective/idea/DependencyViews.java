package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.icons.AllIcons;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.Separator;
import com.intellij.openapi.actionSystem.ex.ActionUtil;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.DumbAwareToggleAction;
import com.intellij.openapi.project.Project;
import com.intellij.ui.DoubleClickListener;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBTabbedPane;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.util.ui.ComponentWithEmptyText;
import com.intellij.util.ui.JBUI;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.idea.ui.Mascot;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.tree.TreePath;
import java.awt.CardLayout;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Umschalter zwischen Konflikten, Liste und Baum eines Moduls mit gemeinsamer Suche und Auswahl. Weiß nichts vom
 * Tool-Window: Laden, Erklärung und Umgebung liefert der {@link Page}. Alles auf dem EDT.
 */
final class DependencyViews {

    private static final String VIEW_KEY = "MavenDetective.Dependencies.view";

    private static final String REVERSED_KEY = "MavenDetective.Dependencies.reversed";
    /** Reiter des Baums, für beide Richtungen. */
    private static final int TREE_TAB = 2;

    /** Die Ansichten in der Reihenfolge der Reiter; der umgekehrte Baum teilt sich den letzten mit dem Baum. */
    enum Kind { CONFLICTS, LIST, TREE, REVERSE }

    /** Die Seite um die Ansichten herum. */
    interface Page {

        /** Der Nutzer hat eine Dependency gewählt: ihre Version erklären. */
        void selected(@NotNull DepNode node);

        /** F4 führt ab jetzt dorthin, woher die Version von {@code node} kommt; {@code null}: nirgendwohin. */
        void locate(@Nullable DepNode node);

        /** F4 führt ab jetzt dorthin, wo die Dependency über {@code occurrence} sie verlangt. */
        void locateRequest(@NotNull DepNode occurrence);

        /** Ziel von F4 als {@code pfad:zeile}; {@code null}, solange unbekannt. */
        @Nullable String location();

        /** Leert das Suchfeld, damit ein Sprungziel sichtbar wird. */
        void clearSearch();

        /** Scroll-Bereich mit Kontextmenü, F4 und Strg+C. */
        @NotNull JComponent rows(@NotNull JComponent view, @NotNull Supplier<List<AnAction>> extra,
                                 @NotNull Supplier<@Nullable String> location, @NotNull Supplier<@Nullable String> text);

        /** Leerer Zustand; {@code reload}: mit Link, der das Maven-Projekt neu lädt. */
        <C extends JComponent & ComponentWithEmptyText> void empty(@NotNull C owner, @NotNull Mascot pose,
                                                                    @Nls @NotNull String text, boolean reload);

        void status(@Nls @Nullable String text);
    }

    private final Project project;
    private final Page page;
    private final JBTabbedPane tabs = new JBTabbedPane();
    private final Map<Kind, DependencyView> views = new EnumMap<>(Kind.class);
    /** Ansichten, die den aktuellen Stand noch nicht zeigen; sie holen ihn beim Umschalten nach. */
    private final Set<Kind> outdated = EnumSet.allOf(Kind.class);
    private ModuleDependencies data = ModuleDependencies.without(ModuleDependencies.State.LOADING);
    private final JPanel treeCards = new JPanel(new CardLayout());
    private String query = "";
    /** Der Baum steht auf dem Kopf; gilt auch, solange ein anderer Reiter offen ist. */
    private boolean reversed;
    private @Nullable DepNode selected;

    DependencyViews(@NotNull Project project, @NotNull Page page) {
        this.project = project;
        this.page = page;
        views.put(Kind.CONFLICTS, new ConflictsView(this::selected));
        views.put(Kind.LIST, new DependencyListView(this::selected));
        views.put(Kind.TREE, new DependencyTreeView(this::selected));
        views.put(Kind.REVERSE, new ReverseTreeView(this::selected));
        reversed = PropertiesComponent.getInstance(project).getBoolean(REVERSED_KEY);
        tabs.setTabComponentInsets(JBUI.emptyInsets());
        for (Kind kind : Kind.values()) {
            DependencyView view = views.get(kind);
            JComponent rows = page.rows(view.view(), () -> actions(kind), () -> location(view), view::text);
            if (kind == Kind.TREE || kind == Kind.REVERSE) {
                treeCards.add(rows, kind.name());
            } else {
                tabs.addTab(title(kind), null, rows, tooltip(kind));
            }
            if (kind != Kind.TREE) {
                installShowInTree(view.view());
            }
        }
        tabs.addTab(title(Kind.TREE), null, treeCards, tooltip(Kind.TREE));
        tabs.getAccessibleContext().setAccessibleName(MavenDetectiveBundle.message("views.switch"));
        tabs.setSelectedIndex(remembered().ordinal());
        tabs.addChangeListener(e -> {
            Kind tab = Kind.values()[tabs.getSelectedIndex()];
            PropertiesComponent.getInstance(project).setValue(VIEW_KEY, tab.name(), Kind.CONFLICTS.name());
            update();
        });
        update();
    }

    private Kind remembered() {
        String name = PropertiesComponent.getInstance(project).getValue(VIEW_KEY, Kind.CONFLICTS.name());
        for (Kind kind : Kind.values()) {
            if (kind.name().equals(name) && kind != Kind.REVERSE) {
                return kind;
            }
        }
        return Kind.CONFLICTS;
    }

    private @Nls String title(Kind kind) {
        return switch (kind) {
            case CONFLICTS -> data.conflicts() == null ? MavenDetectiveBundle.message("views.conflicts")
                    : MavenDetectiveBundle.message("views.conflicts.count", data.conflicts().getConflicts().size());
            case LIST -> MavenDetectiveBundle.message("views.list");
            case TREE, REVERSE -> MavenDetectiveBundle.message("views.tree");
        };
    }

    private static @Nls String tooltip(Kind kind) {
        return switch (kind) {
            case CONFLICTS -> MavenDetectiveBundle.message("views.conflicts.tooltip");
            case LIST -> MavenDetectiveBundle.message("views.list.tooltip");
            case TREE, REVERSE -> MavenDetectiveBundle.message("views.tree.tooltip");
        };
    }

    /** Enter und, wo er nichts auf- oder zuklappt, der Doppelklick springen zur Stelle im Baum. */
    private void installShowInTree(JComponent view) {
        view.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "md.tree");
        view.getActionMap().put("md.tree", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                DepNode node = dependency();
                if (node != null) {
                    showInTree(node);
                }
            }
        });
        new DoubleClickListener() {
            @Override
            protected boolean onDoubleClick(@NotNull MouseEvent e) {
                DepNode node = dependency();
                if (node == null || view instanceof Tree t && !isLeafAt(t, e)) {
                    return false;
                }
                showInTree(node);
                return true;
            }
        }.installOn(view);
    }

    private static boolean isLeafAt(Tree tree, MouseEvent e) {
        TreePath path = tree.getPathForLocation(e.getX(), e.getY());
        return path != null && tree.getModel().isLeaf(path.getLastPathComponent());
    }

    /** In der sichtbaren Ansicht gewählte Dependency; {@code null} ohne Auswahl und beim Modul selbst. */
    private @Nullable DepNode dependency() {
        DepNode node = views.get(current()).selection();
        return node == null || node.getParent() == null ? null : node;
    }

    /** Aktionen zur Auswahl, danach die Einstellungen der Ansichten (so auch per Tastatur erreichbar). */
    private List<AnAction> actions(Kind kind) {
        List<AnAction> out = new ArrayList<>();
        DepNode node = dependency();
        if (node != null) {
            if (kind != Kind.TREE) {
                out.add(action(MavenDetectiveBundle.message("views.show.in.tree"), () -> showInTree(node)));
            }
            out.add(action(MavenDetectiveBundle.message("views.who.brings"), () -> showWhoBrings(node)));
            out.add(Separator.getInstance());
        }
        out.addAll(settings());
        return out;
    }

    private static AnAction action(@Nls String text, Runnable run) {
        return new DumbAwareAction(text) {
            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                run.run();
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }
        };
    }

    /** Einstellungen der Ansichten für die Toolbar der Seite. */
    @NotNull List<AnAction> settings() {
        return List.of(new ReverseToggle());
    }

    /** Richtung des Baums; nur im Reiter „Baum“ zu sehen. */
    private final class ReverseToggle extends DumbAwareToggleAction {
        ReverseToggle() {
            super(MavenDetectiveBundle.message("views.reverse"), MavenDetectiveBundle.message("views.reverse.description"),
                    AllIcons.Hierarchy.Supertypes);
            getTemplatePresentation().putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR, true);
        }

        @Override
        public void update(@NotNull AnActionEvent e) {
            super.update(e);
            e.getPresentation().setEnabledAndVisible(tabs.getSelectedIndex() == TREE_TAB);
        }

        @Override
        public boolean isSelected(@NotNull AnActionEvent e) {
            return reversed;
        }

        @Override
        public void setSelected(@NotNull AnActionEvent e, boolean state) {
            switchTo(state ? Kind.REVERSE : Kind.TREE);
        }

        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.EDT;
        }
    }

    private @Nullable String location(DependencyView view) {
        return view.selection() == null ? null : page.location();
    }

    @NotNull JComponent component() {
        return tabs;
    }

    @NotNull Kind current() {
        return tabs.getSelectedIndex() == TREE_TAB && reversed ? Kind.REVERSE : Kind.values()[tabs.getSelectedIndex()];
    }

    void switchTo(@NotNull Kind kind) {
        boolean tree = kind == Kind.TREE || kind == Kind.REVERSE;
        if (tree) {
            reversed = kind == Kind.REVERSE;
            PropertiesComponent.getInstance(project).setValue(REVERSED_KEY, reversed);
        }
        int tab = tree ? TREE_TAB : kind.ordinal();
        if (tabs.getSelectedIndex() == tab) {
            update();
        } else {
            tabs.setSelectedIndex(tab);
        }
    }

    @NotNull DependencyView view(@NotNull Kind kind) {
        return views.get(kind);
    }

    void focus() {
        views.get(current()).view().requestFocusInWindow();
    }

    /** Neuer Stand; die Auswahl geht auf dasselbe Artefakt über, beim Laden bleibt sie gemerkt. */
    void show(@NotNull ModuleDependencies next) {
        data = next;
        if (selected != null && next.state() != ModuleDependencies.State.LOADING) {
            selected = next.counterpart(selected);
        }
        outdated.addAll(EnumSet.allOf(Kind.class));
        tabs.setTitleAt(Kind.CONFLICTS.ordinal(), title(Kind.CONFLICTS));
        update();
    }

    void search(@NotNull String text) {
        String q = text.trim().toLowerCase(Locale.ROOT);
        if (!q.equals(query)) {
            query = q;
            outdated.addAll(EnumSet.allOf(Kind.class));
            update();
        }
    }

    @NotNull ModuleDependencies data() {
        return data;
    }

    @Nullable DepNode selection() {
        return selected;
    }

    /** Auswahl aus dem Code (Sprung); meldet sie nicht. */
    void select(@Nullable DepNode node) {
        selected = node;
        views.get(current()).select(node);
        views.get(current()).locate(page);
    }

    /** @param node {@code null}: eine Zeile ohne Dependency, die bisherige Auswahl gilt weiter */
    private void selected(@Nullable DepNode node) {
        if (node != null) {
            selected = node;
            page.selected(node);
        }
        views.get(current()).locate(page);
    }

    void showInTree(@NotNull DepNode node) {
        selected = node;
        switchTo(Kind.TREE);
        if (views.get(Kind.TREE).selection() == null) {
            page.clearSearch();
        }
        focus();
    }

    /** Umgekehrter Baum mit {@code node} ganz oben, aufgeklappt. */
    void showWhoBrings(@NotNull DepNode node) {
        selected = node;
        switchTo(Kind.REVERSE);
        ReverseTreeView view = (ReverseTreeView) views.get(Kind.REVERSE);
        if (!view.open(node)) {
            page.clearSearch();
            view.open(node);
        }
        view.locate(page);
        focus();
    }

    private void update() {
        ((CardLayout) treeCards.getLayout()).show(treeCards, (reversed ? Kind.REVERSE : Kind.TREE).name());
        DependencyView view = views.get(current());
        if (outdated.remove(current())) {
            view.show(data, query);
            if (view.view() instanceof JBList<?> list) {
                empty(list, view);
            } else {
                empty((Tree) view.view(), view);
            }
        }
        view.select(selected);
        view.locate(page);
        page.status(view.status());
    }

    private <C extends JComponent & ComponentWithEmptyText> void empty(C owner, DependencyView view) {
        switch (data.state()) {
            case NO_PROJECT -> page.empty(owner, Mascot.ASLEEP, MavenDetectiveBundle.message("empty.no.maven.project"), true);
            case LOADING -> page.empty(owner, Mascot.THINKING, MavenDetectiveBundle.message("loading.tree"), false);
            case NOT_LOADED -> page.empty(owner, Mascot.LOOKING, MavenDetectiveBundle.message("empty.no.tree"), true);
            case EMPTY -> page.empty(owner, Mascot.HAPPY, MavenDetectiveBundle.message("views.empty.no.dependencies"), false);
            case LOADED -> {
                if (view instanceof ConflictsView && data.conflicts() == null) {
                    page.empty(owner, Mascot.SAD, MavenDetectiveBundle.message("popup.why.unreadable"), false);
                } else if (view instanceof ConflictsView && data.conflicts().getConflicts().isEmpty()) {
                    page.empty(owner, Mascot.HAPPY, MavenDetectiveBundle.message("views.empty.no.conflicts"), false);
                } else {
                    page.empty(owner, Mascot.SURPRISED, MavenDetectiveBundle.message("empty.no.match"), false);
                }
            }
        }
    }
}
