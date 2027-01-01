package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.icons.AllIcons;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.KeepPopupOnPerform;
import com.intellij.openapi.actionSystem.Separator;
import com.intellij.openapi.actionSystem.ToggleAction;
import com.intellij.openapi.actionSystem.ex.ActionUtil;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.DumbAwareToggleAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.VerticalFlowLayout;
import com.intellij.ui.DoubleClickListener;
import com.intellij.ui.components.JBList;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.util.ui.ComponentWithEmptyText;
import com.intellij.util.ui.JBUI;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectivePanel;
import io.github.bitshiftdev.mavendetective.idea.ui.FocusTabbedPane;
import io.github.bitshiftdev.mavendetective.idea.ui.Mascot;
import io.github.bitshiftdev.mavendetective.idea.ui.RowUnderMouse;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JTree;
import javax.swing.KeyStroke;
import javax.swing.tree.TreePath;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Rectangle;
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
import java.util.function.Consumer;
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

    /** Link in einem leeren Zustand. */
    record Link(@Nls @NotNull String text, @NotNull Runnable action) {
    }

    /** Die Seite um die Ansichten herum. */
    interface Page {

        /** Der Nutzer hat eine Dependency gewählt: ihre Version erklären. */
        void selected(@NotNull DepNode node);

        /** Nichts ist mehr gewählt: Die Erklärung endet. */
        void deselected();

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

        <C extends JComponent & ComponentWithEmptyText> void empty(@NotNull C owner, @NotNull Mascot pose,
                                                                    @Nls @NotNull String text, @Nullable Link link);

        /**
         * Öffnet den Dialog, der {@code node} aus dem Modul ausschließt.
         *
         * @param place Stelle im Baum, um die es geht; {@code null}: das Artefakt als Ganzes
         */
        void exclude(@NotNull DepNode node, @Nullable DepNode place);

        /** Öffnet den Dialog, der die direkte {@code dependency} aus der POM entfernt. */
        void remove(@NotNull DepNode dependency);

        /** Öffnet den Dialog, der die Version von {@code node} im Modul festlegt. */
        void setVersion(@NotNull DepNode node);

        /** Lädt das Maven-Projekt neu. */
        void reload();

        /** Lädt nur diese Seite neu, nicht das Maven-Projekt. */
        void refresh();

        /**
         * Liest die Größe der JARs im Hintergrund; ein neuer Aufruf verwirft den vorigen. {@code done} bekommt
         * {@code null}, wenn die POM des Moduls nicht lesbar ist.
         */
        void measure(@NotNull ModuleDependencies data, @NotNull Consumer<@Nullable JarSizes> done);

        void stopMeasuring();

        boolean isMeasuring();

        void status(@Nls @Nullable String text);
    }

    private final Project project;
    private final Page page;
    private final FocusTabbedPane tabs = new FocusTabbedPane();
    private final Map<Kind, DependencyView> views = new EnumMap<>(Kind.class);
    /** Ansichten, die den aktuellen Stand noch nicht zeigen; sie holen ihn beim Umschalten nach. */
    private final Set<Kind> outdated = EnumSet.allOf(Kind.class);
    private ModuleDependencies data = ModuleDependencies.without(ModuleDependencies.State.LOADING);
    private DependencyViewOptions options;
    private VisibleDependencies visible;
    /** {@code null}, solange die Größen ausgeblendet oder noch nicht gelesen sind. */
    private @Nullable JarSizes sizes;
    private final JPanel treeCards = new JPanel(new CardLayout());
    private final NoticeBar filterBar = new NoticeBar(JBUI.CurrentTheme.Banner.INFO_BACKGROUND,
            MavenDetectiveBundle.message("views.filter.reset"), this::resetFilter);
    private final NoticeBar staleBar;
    private final NoticeBar cancelledBar;
    private final JPanel component = new JPanel(new BorderLayout());
    private String query = "";
    /** Der Baum steht auf dem Kopf; gilt auch, solange ein anderer Reiter offen ist. */
    private boolean reversed;
    private @Nullable DepNode selected;
    /** „Wer bringt das mit?“ zu einem Artefakt, das der Filter verbirgt: nach dem Zurücksetzen aufklappen. */
    private @Nullable DepNode unfolding;

    DependencyViews(@NotNull Project project, @NotNull Page page) {
        this.project = project;
        this.page = page;
        options = DependencyViewOptions.load(project);
        visible = new VisibleDependencies(data, options);
        views.put(Kind.CONFLICTS, new ConflictsView(this::selected));
        views.put(Kind.LIST, new DependencyListView(this::selected, this::size));
        views.put(Kind.TREE, new DependencyTreeView(this::selected, this::size));
        views.put(Kind.REVERSE, new ReverseTreeView(this::selected, this::size));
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
                installShowInTree(view.view(), kind);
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
        staleBar = new NoticeBar(JBUI.CurrentTheme.Banner.WARNING_BACKGROUND,
                MavenDetectiveBundle.message("empty.reload.maven"), page::reload);
        JPanel bars = new JPanel(new VerticalFlowLayout(VerticalFlowLayout.TOP, 0, 0, true, false));
        cancelledBar = new NoticeBar(JBUI.CurrentTheme.Banner.WARNING_BACKGROUND,
                MavenDetectiveBundle.message("empty.cancelled.reload"), page::refresh);
        bars.add(staleBar);
        bars.add(cancelledBar);
        bars.add(filterBar);
        component.add(bars, BorderLayout.NORTH);
        component.add(tabs, BorderLayout.CENTER);
        update();
    }

    private @Nls @Nullable String size(DepNode node) {
        return sizes == null ? null : sizes.text(node);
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
            case CONFLICTS -> {
                if (data.conflicts() == null) {
                    yield MavenDetectiveBundle.message("views.conflicts");
                }
                int all = data.conflicts().getConflicts().size();
                yield visible.isFiltered() ? MavenDetectiveBundle.message("views.conflicts.count.filtered", visible.conflicts().size(), all)
                        : MavenDetectiveBundle.message("views.conflicts.count", all);
            }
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

    /**
     * Enter und der Doppelklick springen zur Stelle im Baum. In „Konflikte“ klappt der Doppelklick Zeilen mit Kindern auf
     * und zu; im umgekehrten Baum springt er überall wie Enter.
     */
    private void installShowInTree(JComponent view, Kind kind) {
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
                if (node == null || !RowUnderMouse.isSelected(view, e.getPoint()) || view instanceof Tree t && isToggle(t, kind, e)) {
                    return false;
                }
                showInTree(node);
                return true;
            }
        }.installOn(view);
    }

    private static boolean isToggle(Tree tree, Kind kind, MouseEvent e) {
        return kind == Kind.REVERSE ? isBeforeRow(tree, e) : !isLeafAt(tree, e);
    }

    /** Links vom Inhalt der gewählten Zeile steht der Pfeil zum Aufklappen. */
    private static boolean isBeforeRow(Tree tree, MouseEvent e) {
        Rectangle row = tree.getPathBounds(tree.getSelectionPath());
        return row != null && e.getX() < row.x;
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
    @NotNull List<AnAction> actions(@NotNull Kind kind) {
        List<AnAction> out = new ArrayList<>();
        DepNode node = dependency();
        if (node != null) {
            if (kind != Kind.TREE) {
                out.add(action(MavenDetectiveBundle.message("views.show.in.tree"), () -> showInTree(node)));
            }
            out.add(action(MavenDetectiveBundle.message("views.who.brings"), () -> showWhoBrings(node)));
            out.add(Separator.getInstance());
            addChanges(out, node, views.get(kind).place());
            out.add(Separator.getInstance());
        }
        out.addAll(settings());
        return out;
    }

    /** Was zur Zeile nicht passt, bleibt ausgegraut stehen und nennt den Grund. */
    private void addChanges(List<AnAction> out, DepNode node, @Nullable DepNode place) {
        DepNode meant = place == null ? node : place;
        boolean direct = meant.depth() <= 1;
        out.add(direct ? disabled(MavenDetectiveBundle.message("exclude.action.direct"))
                : action(MavenDetectiveBundle.message("exclude.action"), () -> page.exclude(node, place)));
        out.add(direct ? action(MavenDetectiveBundle.message("remove.action"), () -> page.remove(meant))
                : disabled(MavenDetectiveBundle.message("remove.action.transitive")));
        // dependencyManagement gilt je Typ und Classifier; die Wahl der Stelle kennt nur das gewöhnliche JAR
        boolean plain = "jar".equals(node.getType()) && (node.getClassifier() == null || node.getClassifier().isEmpty());
        out.add(plain ? action(MavenDetectiveBundle.message("version.action"), () -> page.setVersion(node))
                : disabled(MavenDetectiveBundle.message("version.action.variant")));
    }

    private static AnAction disabled(@Nls String text) {
        return new DumbAwareAction(text) {
            @Override
            public void update(@NotNull AnActionEvent e) {
                e.getPresentation().setEnabled(false);
            }

            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }
        };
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
        DefaultActionGroup filter = DetectivePanel.filterGroup();
        for (DependencyScope scope : DependencyScope.values()) {
            ToggleAction toggle = DetectivePanel.toggle(scope.mavenName(), null, () -> options.scopes().contains(scope),
                    on -> apply(options.withScope(scope, on)));
            // Oft sind mehrere Scopes umzuschalten: Das Menü bleibt offen, bis man daneben klickt
            toggle.getTemplatePresentation().setKeepPopupOnPerform(KeepPopupOnPerform.Always);
            filter.add(toggle);
        }
        filter.addSeparator();
        filter.add(action(MavenDetectiveBundle.message("views.filter.reset"), this::resetFilter));
        DefaultActionGroup columns = DefaultActionGroup.createPopupGroup(() -> MavenDetectiveBundle.message("views.display"));
        columns.getTemplatePresentation().setIcon(AllIcons.Actions.Show);
        columns.add(DetectivePanel.toggle(MavenDetectiveBundle.message("views.display.group"),
                MavenDetectiveBundle.message("views.display.group.description"), () -> options.groupIds(),
                on -> apply(options.withGroupIds(on))));
        columns.add(DetectivePanel.toggle(MavenDetectiveBundle.message("views.display.size"),
                MavenDetectiveBundle.message("views.display.size.description"), () -> options.sizes(),
                on -> apply(options.withSizes(on))));
        return List.of(filter, columns, new ReverseToggle());
    }

    @NotNull DependencyViewOptions options() {
        return options;
    }

    /** Neue Einstellungen; Auswahl und offene Zweige bleiben, soweit noch sichtbar. */
    void apply(@NotNull DependencyViewOptions next) {
        if (next.equals(options)) {
            return;
        }
        boolean measure = next.sizes() != options.sizes();
        options = next;
        options.save(project);
        if (measure) {
            measure();
        }
        refill();
    }

    /** Zeigt wieder alles; ein bis dahin verborgenes Artefakt ist danach zu sehen, notfalls ohne die Suche. */
    void resetFilter() {
        DepNode unfold = unfolding;
        boolean hidden = selected != null && visible.hides(current(), selected);
        apply(options.withAllScopes());
        if (hidden && views.get(current()).selection() == null) {
            page.clearSearch();
        }
        if (unfold != null && unfold == selected && current() == Kind.REVERSE) {
            showWhoBrings(unfold);
        }
    }

    /** Alle Ansichten aus {@link #data} und {@link #options} neu füllen. */
    private void refill() {
        visible = new VisibleDependencies(data, options);
        outdated.addAll(EnumSet.allOf(Kind.class));
        tabs.setTitleAt(Kind.CONFLICTS.ordinal(), title(Kind.CONFLICTS));
        update();
    }

    /** Größen passend zu {@link #data} lesen oder verwerfen. */
    private void measure() {
        sizes = null;
        cancelledBar.setVisible(false);
        page.stopMeasuring();
        if (options.sizes() && data.tree() != null) {
            page.measure(data, read -> {
                sizes = read;
                for (DependencyView view : views.values()) {
                    view.repaintRows();
                }
                updateStatus();
            });
        }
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
        return component;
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

    /** Neuer Stand; die Auswahl geht auf dasselbe Artefakt über, beim Laden und nach dessen Abbruch bleibt sie gemerkt. */
    void show(@NotNull ModuleDependencies next) {
        boolean reloaded = data.state() == ModuleDependencies.State.LOADED;   // ein anderes Modul zeigt dazwischen „lädt“
        data = next;
        boolean waiting = next.state() == ModuleDependencies.State.LOADING
                || next.state() == ModuleDependencies.State.CANCELLED;
        if (selected != null && !waiting) {
            selected = reloaded ? nearest(next, selected) : next.counterpart(selected);
        }
        measure();
        refill();
    }

    /** {@code node} im neuen Stand; gibt es das Artefakt nicht mehr, der nächste Eintrag darüber, den es noch gibt. */
    private static @Nullable DepNode nearest(ModuleDependencies next, DepNode node) {
        for (DepNode n = node; n != null && n.getParent() != null; n = n.getParent()) {
            DepNode found = next.counterpart(n);
            if (found != null) {
                return found;
            }
        }
        return null;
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
        updateFilterBar();
    }

    /**
     * @param node {@code null}: eine Zeile ohne Dependency, dann gilt die bisherige Auswahl weiter; oder gar keine Zeile,
     *             etwa nach einem Rechtsklick unter die letzte
     */
    private void selected(@Nullable DepNode node) {
        if (node != null) {
            selected = node;
            page.selected(node);
        } else if (isSelectionEmpty(views.get(current()).view())) {
            selected = null;
            page.deselected();
        }
        views.get(current()).locate(page);
        updateFilterBar();
    }

    private static boolean isSelectionEmpty(JComponent view) {
        return view instanceof JTree tree ? tree.isSelectionEmpty() : ((JList<?>) view).isSelectionEmpty();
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
            unfolding = view.open(node) ? null : node;
        }
        view.locate(page);
        focus();
    }

    private void update() {
        ((CardLayout) treeCards.getLayout()).show(treeCards, (reversed ? Kind.REVERSE : Kind.TREE).name());
        DependencyView view = views.get(current());
        if (outdated.remove(current())) {
            view.show(visible, query);
            if (view.view() instanceof JBList<?> list) {
                empty(list, view);
            } else {
                empty((Tree) view.view(), view);
            }
        }
        view.select(selected);
        view.locate(page);
        updateStatus();
        updateFilterBar();
        updateStaleBar();
    }

    /** Liste und Baum zeigen bei kaputter POM weiter, was die IDE zuletzt kannte; die Konflikte sagen es selbst. */
    private void updateStaleBar() {
        if (data.isPomUnreadable() && current() != Kind.CONFLICTS) {
            staleBar.show(MavenDetectiveBundle.message("views.stale"));
        } else {
            staleBar.setVisible(false);
        }
    }

    /** Hinweis, dass Liste und Baum einen alten Stand zeigen; sonst leer. */
    @Nls @NotNull String staleText() {
        return staleBar.text();
    }

    /** Der Nutzer hat abgebrochen, was das Gezeigte ergänzt oder ersetzt hätte; gilt bis zum nächsten Stand. */
    void showCancelled(@Nls @NotNull String text) {
        cancelledBar.show(text);
    }

    /** Hinweis auf einen Abbruch über den Ansichten; sonst leer. */
    @Nls @NotNull String cancelledText() {
        return cancelledBar.text();
    }

    void updateStatus() {
        String text = views.get(current()).status();
        page.status(text == null && page.isMeasuring() ? MavenDetectiveBundle.message("views.size.loading") : text);
    }

    private void updateFilterBar() {
        if (!options.isFiltered()) {
            filterBar.setVisible(false);
        } else if (selected != null && visible.hides(current(), selected)) {
            filterBar.show(MavenDetectiveBundle.message("views.filter.hides", ModuleConflicts.label(selected)));
        } else if (options.scopes().isEmpty()) {
            filterBar.show(MavenDetectiveBundle.message("views.filter.none"));
        } else {
            List<String> names = new ArrayList<>();
            for (DependencyScope s : options.scopes()) {
                names.add(s.mavenName());
            }
            filterBar.show(MavenDetectiveBundle.message("views.filter.shows", String.join(", ", names)));
        }
    }

    /** Text der Zeile über den Ansichten; leer ohne Filter. */
    @Nls @NotNull String filterText() {
        return filterBar.text();
    }

    private <C extends JComponent & ComponentWithEmptyText> void empty(C owner, DependencyView view) {
        Link reload = new Link(MavenDetectiveBundle.message("empty.reload.maven"), page::reload);
        switch (data.state()) {
            case NO_PROJECT -> page.empty(owner, Mascot.ASLEEP, MavenDetectiveBundle.message("empty.no.maven.project"), reload);
            case NOT_IMPORTED -> page.empty(owner, Mascot.ASLEEP, MavenDetectiveBundle.message("empty.not.imported"), reload);
            case IMPORT_FAILED -> page.empty(owner, Mascot.SAD, MavenDetectiveBundle.message("empty.import.failed"), reload);
            case NO_MODULE -> page.empty(owner, Mascot.LOOKING, MavenDetectiveBundle.message("empty.no.module"), reload);
            case LOADING -> page.empty(owner, Mascot.THINKING, MavenDetectiveBundle.message("loading.tree"), null);
            case CANCELLED -> page.empty(owner, Mascot.LOOKING, MavenDetectiveBundle.message("empty.cancelled"),
                    new Link(MavenDetectiveBundle.message("empty.cancelled.reload"), page::refresh));
            case NOT_LOADED -> page.empty(owner, Mascot.LOOKING, MavenDetectiveBundle.message("empty.no.tree"), reload);
            case EMPTY -> page.empty(owner, Mascot.HAPPY, MavenDetectiveBundle.message("views.empty.no.dependencies"), null);
            case LOADED -> {
                if (view instanceof ConflictsView && data.isPomUnreadable()) {
                    page.empty(owner, Mascot.SAD, MavenDetectiveBundle.message("popup.why.unreadable"), reload);
                } else if (view instanceof ConflictsView && data.conflicts().getConflicts().isEmpty()) {
                    page.empty(owner, Mascot.HAPPY, MavenDetectiveBundle.message("views.empty.no.conflicts"), null);
                } else if (visible.isFiltered() && visible.matchesWithoutFilter(current(), query)) {
                    page.empty(owner, Mascot.LOOKING, MavenDetectiveBundle.message("views.empty.filtered"),
                            new Link(MavenDetectiveBundle.message("views.filter.reset"), this::resetFilter));
                } else {
                    page.empty(owner, Mascot.SURPRISED, MavenDetectiveBundle.message("empty.no.match"), null);
                }
            }
        }
    }
}
