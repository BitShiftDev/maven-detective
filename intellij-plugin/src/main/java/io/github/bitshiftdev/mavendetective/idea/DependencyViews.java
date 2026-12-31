package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAwareAction;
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
import javax.swing.KeyStroke;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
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

    /** Reihenfolge der Reiter. */
    enum Kind { CONFLICTS, LIST, TREE }

    /** Die Seite um die Ansichten herum. */
    interface Page {

        /** Der Nutzer hat eine Dependency gewählt: ihre Version erklären. */
        void selected(@NotNull DepNode node);

        /** Woher die Version von {@code node} kommt, als {@code pfad:zeile}; {@code null}, solange unbekannt. */
        @Nullable String location(@NotNull DepNode node);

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
    private String query = "";
    private @Nullable DepNode selected;

    DependencyViews(@NotNull Project project, @NotNull Page page) {
        this.project = project;
        this.page = page;
        views.put(Kind.CONFLICTS, new ConflictsView(this::selected));
        views.put(Kind.LIST, new DependencyListView(this::selected));
        views.put(Kind.TREE, new DependencyTreeView(this::selected));
        tabs.setTabComponentInsets(JBUI.emptyInsets());
        for (Kind kind : Kind.values()) {
            DependencyView view = views.get(kind);
            JComponent rows = page.rows(view.view(), () -> actions(kind), () -> location(view), view::text);
            tabs.addTab(title(kind), null, rows, tooltip(kind));
            if (kind != Kind.TREE) {
                installShowInTree(view.view());
            }
        }
        tabs.getAccessibleContext().setAccessibleName(MavenDetectiveBundle.message("views.switch"));
        tabs.setSelectedIndex(remembered().ordinal());
        tabs.addChangeListener(e -> {
            PropertiesComponent.getInstance(project).setValue(VIEW_KEY, current().name(), Kind.CONFLICTS.name());
            update();
        });
        update();
    }

    private Kind remembered() {
        String name = PropertiesComponent.getInstance(project).getValue(VIEW_KEY, Kind.CONFLICTS.name());
        for (Kind kind : Kind.values()) {
            if (kind.name().equals(name)) {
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
            case TREE -> MavenDetectiveBundle.message("views.tree");
        };
    }

    private static @Nls String tooltip(Kind kind) {
        return switch (kind) {
            case CONFLICTS -> MavenDetectiveBundle.message("views.conflicts.tooltip");
            case LIST -> MavenDetectiveBundle.message("views.list.tooltip");
            case TREE -> MavenDetectiveBundle.message("views.tree.tooltip");
        };
    }

    /** Enter und, wo er nichts auf- oder zuklappt, der Doppelklick springen zur Stelle im Baum. */
    private void installShowInTree(JComponent view) {
        view.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "md.tree");
        view.getActionMap().put("md.tree", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (selected != null) {
                    showInTree(selected);
                }
            }
        });
        new DoubleClickListener() {
            @Override
            protected boolean onDoubleClick(@NotNull MouseEvent e) {
                boolean head = view instanceof Tree t && (t.getPathForLocation(e.getX(), e.getY()) == null
                        || t.getPathForLocation(e.getX(), e.getY()).getLastPathComponent() instanceof ConflictsView.Head);
                if (head || selected == null) {
                    return false;
                }
                showInTree(selected);
                return true;
            }
        }.installOn(view);
    }

    private List<AnAction> actions(Kind kind) {
        DepNode node = selected;
        if (kind == Kind.TREE || node == null || views.get(kind).text() == null) {
            return List.of();
        }
        return List.of(new DumbAwareAction(MavenDetectiveBundle.message("views.show.in.tree")) {
            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                showInTree(node);
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }
        });
    }

    private @Nullable String location(DependencyView view) {
        // Ohne Text hat die Ansicht keine Auswahl: Das gemerkte Artefakt kommt in ihr nicht vor
        return selected == null || view.text() == null ? null : page.location(selected);
    }

    @NotNull JComponent component() {
        return tabs;
    }

    @NotNull Kind current() {
        return Kind.values()[tabs.getSelectedIndex()];
    }

    void switchTo(@NotNull Kind kind) {
        tabs.setSelectedIndex(kind.ordinal());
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
    }

    private void selected(@NotNull DepNode node) {
        selected = node;
        page.selected(node);
    }

    void showInTree(@NotNull DepNode node) {
        selected = node;
        switchTo(Kind.TREE);
        focus();
    }

    private void update() {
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
