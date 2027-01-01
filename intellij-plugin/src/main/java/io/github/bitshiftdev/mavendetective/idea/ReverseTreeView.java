package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.util.IconLoader;
import com.intellij.ui.ColoredTreeCellRenderer;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.TreeSpeedSearch;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.util.ui.tree.TreeUtil;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts;
import io.github.bitshiftdev.mavendetective.idea.ReverseDependencies.Item;
import io.github.bitshiftdev.mavendetective.idea.ui.LazyTreeModel;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JTree;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeExpansionListener;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Ansicht „Baum“ in umgekehrter Richtung ({@link ReverseDependencies}): zu jedem Artefakt, wer es mitbringt. Zeilen
 * entstehen erst beim Aufklappen.
 */
final class ReverseTreeView implements DependencyView {

    /** So viele Treffer klappt eine Suche höchstens auf. */
    static final int MAX_OPENED = DependencyTreeSearch.MAX_OPENED;

    private static final int NO_TOGGLE = 0;

    private final Object root = new Object();
    private final Tree tree = new Tree(new LazyTreeModel(root, n -> List.of(), n -> true)) {
        /** Der Doppelklick springt zur Stelle im Baum; klappte er auch, änderte er zugleich diese Ansicht. */
        @Override
        public int getToggleClickCount() {
            int clicks = super.getToggleClickCount();
            return clicks == 2 ? NO_TOGGLE : clicks;
        }
    };
    private final OpenBranches branches = new OpenBranches();
    private final Function<DepNode, @Nls String> size;
    private @Nullable VisibleDependencies shown;
    private @Nullable ReverseDependencies items;
    private String query = "";
    /** Schlüssel der Zeilen bis zur gewählten; so bleibt eine Zeile tief im Zweig über ein neues Modell gewählt. */
    private List<String> selectedPath = List.of();
    /** Artefakt, zu dem {@link #selectedPath} gehört. */
    private @Nullable String selectedFor;
    /** Auf- und Zuklappen und Auswahl kommen aus dem Code. */
    private boolean filling;

    ReverseTreeView(@NotNull Consumer<@Nullable DepNode> onSelect, @NotNull Function<DepNode, @Nls String> size) {
        this.size = size;
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setCellRenderer(new Renderer());
        tree.getAccessibleContext().setAccessibleName(MavenDetectiveBundle.message("views.reverse"));
        tree.addTreeSelectionListener(e -> {
            Item item = selected();
            if (filling) {
                return;
            }
            if (item == null) {
                onSelect.accept(null);
                return;
            }
            selectedPath = keys(tree.getSelectionPath());
            // Das Modul selbst ist keine Dependency: Die Erklärung bleibt bei dem, was es mitbringt
            DepNode node = item.isModule() ? null : item.node();
            if (node != null) {
                selectedFor = item.key();
            }
            onSelect.accept(node);
        });
        tree.addTreeExpansionListener(new TreeExpansionListener() {
            @Override
            public void treeExpanded(TreeExpansionEvent e) {
                remember(e.getPath(), true);
            }

            @Override
            public void treeCollapsed(TreeExpansionEvent e) {
                remember(e.getPath(), false);
            }
        });
        TreeSpeedSearch.installOn(tree, false, path ->
                path.getLastPathComponent() instanceof Item i ? ModuleConflicts.label(i.node()) : null);
    }

    private void remember(TreePath path, boolean open) {
        if (!filling && path.getLastPathComponent() instanceof Item) {
            branches.remember(text(keys(path)), open);
        }
    }

    private static List<String> keys(TreePath path) {
        List<String> out = new ArrayList<>();
        for (Object step : path.getPath()) {
            if (step instanceof Item i) {
                out.add(i.key());
            }
        }
        return out;
    }

    private static String text(List<String> keys) {
        return String.join("/", keys);
    }

    @Override
    public @NotNull Tree view() {
        return tree;
    }

    @Override
    public void show(@NotNull VisibleDependencies data, @NotNull String query) {
        this.query = query;
        shown = data;
        DepNode module = data.data().tree();
        filling = true;
        try {
            if (module == null) {
                items = null;
                tree.setModel(new LazyTreeModel(root, n -> List.of(), n -> true));
                return;
            }
            ReverseDependencies r = new ReverseDependencies(data, query);
            items = r;
            List<String> opened = new ArrayList<>();
            if (!query.isEmpty()) {
                for (Item hit : r.top().subList(0, Math.min(MAX_OPENED, r.top().size()))) {
                    opened.add(hit.key());
                }
            }
            branches.begin(module.ga(), query, opened);
            tree.setModel(new LazyTreeModel(root, n -> n == root ? r.top() : r.children((Item) n),
                    n -> n == root ? r.top().isEmpty() : r.isLeaf((Item) n)));
            restore(new TreePath(root), "");
        } finally {
            filling = false;
        }
    }

    /** Klappt die gemerkten Zweige wieder auf; berührt nur offene. */
    private void restore(TreePath path, String prefix) {
        for (Object child : model().children(path.getLastPathComponent())) {
            String key = prefix + ((Item) child).key();
            if (branches.isOpen(key)) {
                TreePath p = path.pathByAddingChild(child);
                tree.expandPath(p);
                restore(p, key + "/");
            }
        }
    }

    private LazyTreeModel model() {
        return (LazyTreeModel) tree.getModel();
    }

    /** Dieselbe Zeile wie zuletzt, wenn sie zu {@code node} gehört, sonst das Artefakt ganz oben. */
    @Override
    public void select(@Nullable DepNode node) {
        filling = true;
        try {
            String key = node == null ? null : ModuleConflicts.key(node);
            TreePath path = null;
            if (key != null && items != null) {
                path = key.equals(selectedFor) ? find(selectedPath) : null;
                if (path == null) {
                    path = find(List.of(key));
                }
            }
            if (path == null) {
                tree.clearSelection();
                return;
            }
            selectedFor = key;
            selectedPath = keys(path);
            tree.setSelectionPath(path);
            TreeUtil.scrollToVisible(tree, path, false);
        } finally {
            filling = false;
        }
    }

    private @Nullable TreePath find(List<String> keys) {
        TreePath path = new TreePath(root);
        for (String key : keys) {
            TreePath next = null;
            for (Object child : model().children(path.getLastPathComponent())) {
                if (((Item) child).key().equals(key)) {
                    next = path.pathByAddingChild(child);
                    break;
                }
            }
            if (next == null) {
                return null;
            }
            path = next;
        }
        return keys.isEmpty() ? null : path;
    }

    /** Zeigt {@code node} ganz oben und klappt auf, wer es mitbringt; {@code false}, wenn es hier nicht steht. */
    boolean open(@NotNull DepNode node) {
        TreePath path = items == null ? null : find(List.of(ModuleConflicts.key(node)));
        if (path == null) {
            return false;
        }
        selectedFor = null;   // nicht zu einer früher gewählten Zeile tief in einem anderen Zweig
        select(node);
        tree.expandPath(path);
        return true;
    }

    private @Nullable Item selected() {
        TreePath path = tree.getSelectionPath();
        return path != null && path.getLastPathComponent() instanceof Item i ? i : null;
    }

    @Override
    public @Nullable DepNode selection() {
        Item item = selected();
        return item == null ? null : item.node();
    }

    /** Nur wenn das Artefakt der Zeile über eine einzige direkte Dependency kommt; sonst steht sie für alle Wege. */
    @Override
    public @Nullable DepNode place() {
        Item item = selected();
        return item == null || items == null || item.isModule() || items.directs(item).size() != 1 ? null : item.node();
    }

    /** In einer Zeile, die etwas mitbringt, dorthin, wo sie es verlangt. */
    @Override
    public void locate(@NotNull DependencyViews.Page page) {
        Item item = selected();
        if (item == null || item.brought() == null) {
            page.locate(selection());
        } else {
            page.locateRequest(item.brought());
        }
    }

    @Override
    public @Nullable String text() {
        DepNode n = selection();
        return n == null ? null : n.gav();
    }

    @Override
    public @Nls @Nullable String status() {
        return items == null || query.isEmpty() || items.top().size() <= MAX_OPENED ? null
                : MavenDetectiveBundle.message("views.tree.search.limited", MAX_OPENED, items.top().size());
    }

    /** Womit {@code brought} verlangt wird, wenn es nicht die geltende Version ist; sonst {@code null}. */
    static @Nls @Nullable String requestText(@NotNull DepNode brought) {
        String requested = ReverseDependencies.requested(brought);
        if (brought.getState() == DepNode.State.CONFLICT) {
            return MavenDetectiveBundle.message("views.reverse.displaced", requested);   // die geltende steht darüber
        }
        return requested.equals(String.valueOf(brought.getVersion())) ? null
                : MavenDetectiveBundle.message("views.reverse.managed", requested, brought.getVersion());
    }

    private final class Renderer extends ColoredTreeCellRenderer {
        @Override
        public void customizeCellRenderer(@NotNull JTree t, Object value, boolean selected, boolean open,
                                          boolean leaf, int row, boolean focus) {
            if (!(value instanceof Item item) || shown == null) {
                return;
            }
            DepNode n = item.node();
            if (item.isModule()) {
                setIcon(AllIcons.Nodes.Module);
                append(shown.gaName(n));
                append("  " + MavenDetectiveBundle.message("views.reverse.module"), DependencyTreeView.SECONDARY);
            } else {
                boolean applies = n.getState() == DepNode.State.INCLUDED;
                boolean hit = item.brought() == null && !query.isEmpty();
                setIcon(applies ? AllIcons.Nodes.PpLib : IconLoader.getDisabledIcon(AllIcons.Nodes.PpLib));
                append(shown.name(n), hit ? SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES
                        : applies ? SimpleTextAttributes.REGULAR_ATTRIBUTES : DependencyTreeView.SECONDARY);
                DependencyTreeView.appendVersion(this, n);
            }
            appendRequest(item);
        }

        private void appendRequest(Item item) {
            DepNode brought = item.brought();
            DepNode scoped = brought == null ? item.node() : brought;
            DependencyScope scope = DependencyScope.of(scoped);
            if (scope != DependencyScope.COMPILE) {
                append("  " + (brought == null ? scope.mavenName() : MavenDetectiveBundle.message("views.reverse.scope", scope.mavenName())),
                        DependencyTreeView.SECONDARY_ITALIC);
            }
            if (brought == null) {
                DependencyTreeView.appendSize(this, size.apply(item.node()));
            }
            String state = item.isModule() ? null : DependencyTreeView.stateText(item.node());
            if (state != null && item.node().getState() != DepNode.State.DUPLICATE) {
                append("  " + state, DependencyTreeView.SECONDARY);
            }
            String request = brought == null ? null : requestText(brought);
            if (request != null) {
                append("  " + request, brought.getState() == DepNode.State.CONFLICT ? SimpleTextAttributes.ERROR_ATTRIBUTES
                        : DependencyTreeView.SECONDARY);
            }
            if (item.isRepeated()) {
                append("  " + MavenDetectiveBundle.message("views.tree.cycle"), DependencyTreeView.SECONDARY);
            }
        }
    }
}
