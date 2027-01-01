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
import io.github.bitshiftdev.mavendetective.idea.ui.DetectiveColors;
import io.github.bitshiftdev.mavendetective.idea.ui.LazyTreeModel;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JTree;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeExpansionListener;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Ansicht „Baum“: der ganze Dependency-Baum des Moduls. Verdrängte, doppelte und festgelegte Einträge sagen es in
 * Worten, verdrängte Versionen sind außerdem durchgestrichen. Kinder entstehen erst beim Aufklappen.
 */
final class DependencyTreeView implements DependencyView {

    static final SimpleTextAttributes SECONDARY =
            new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, DetectiveColors.SECONDARY);
    static final SimpleTextAttributes SECONDARY_ITALIC =
            new SimpleTextAttributes(SimpleTextAttributes.STYLE_ITALIC, DetectiveColors.SECONDARY);
    private static final SimpleTextAttributes STRIKEOUT =
            new SimpleTextAttributes(SimpleTextAttributes.STYLE_STRIKEOUT, DetectiveColors.SECONDARY);

    private final Tree tree = new Tree(new LazyTreeModel(new Object(), n -> List.of(), n -> true));
    private final OpenBranches branches = new OpenBranches();
    private final Function<DepNode, @Nls String> size;
    private @Nullable VisibleDependencies shown;
    private @Nullable DepNode root;
    private @Nullable DependencyTreeSearch search;
    /** Auf- und Zuklappen und Auswahl kommen aus dem Code. */
    private boolean filling;

    DependencyTreeView(@NotNull Consumer<@Nullable DepNode> onSelect, @NotNull Function<DepNode, @Nls String> size) {
        this.size = size;
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setCellRenderer(new Renderer());
        tree.getAccessibleContext().setAccessibleName(MavenDetectiveBundle.message("views.tree"));
        tree.addTreeSelectionListener(e -> {
            if (!filling) {
                onSelect.accept(selection());
            }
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
                path.getLastPathComponent() instanceof DepNode n ? ModuleConflicts.label(n) : null);
    }

    private void remember(TreePath path, boolean open) {
        if (!filling && path.getLastPathComponent() instanceof DepNode n && n != root) {
            branches.remember(pathKey(n), open);
        }
    }

    @Override
    public @NotNull Tree view() {
        return tree;
    }

    @Override
    public void show(@NotNull VisibleDependencies data, @NotNull String query) {
        shown = data;
        root = data.data().tree();
        filling = true;
        try {
            if (root == null) {
                search = null;
                tree.setModel(new LazyTreeModel(new Object(), n -> List.of(), n -> true));
                return;
            }
            DependencyTreeSearch s = new DependencyTreeSearch(data, query);
            search = s;
            Set<String> opened = new HashSet<>();
            for (DepNode hit : s.opened()) {
                for (DepNode p = hit.getParent(); p != root && opened.add(pathKey(p)); p = p.getParent()) {
                    // ab dem ersten bekannten Knoten sind auch alle darüber bekannt
                }
            }
            branches.begin(root.ga(), query, opened);
            tree.setModel(new LazyTreeModel(root, n -> s.children((DepNode) n), n -> s.isLeaf((DepNode) n)));
            restore(new TreePath(root), "");
        } finally {
            filling = false;
        }
    }

    /** Klappt die gemerkten Knoten wieder auf; berührt nur offene Zweige. */
    private void restore(TreePath path, String prefix) {
        for (Object child : ((LazyTreeModel) tree.getModel()).children(path.getLastPathComponent())) {
            String key = prefix + "/" + ModuleConflicts.key((DepNode) child);
            if (branches.isOpen(key)) {
                TreePath p = path.pathByAddingChild(child);
                tree.expandPath(p);
                restore(p, key);
            }
        }
    }

    private static String pathKey(DepNode n) {
        StringBuilder sb = new StringBuilder();
        for (DepNode step : n.path()) {
            sb.append('/').append(ModuleConflicts.key(step));
        }
        return sb.toString();
    }

    private TreePath treePath(DepNode n) {
        TreePath path = new TreePath(root);
        for (DepNode step : n.path()) {
            path = path.pathByAddingChild(step);
        }
        return path;
    }

    @Override
    public void select(@Nullable DepNode node) {
        filling = true;
        try {
            if (node == null || search == null || !search.isVisible(node)) {
                tree.clearSelection();
                return;
            }
            TreePath path = treePath(node);
            tree.setSelectionPath(path);
            // Die Auswahl klappt die Zweige darüber auf: offen wie vom Nutzer aufgeklappt, auch nach dem Neuladen
            for (DepNode parent = node.getParent(); parent != null && parent != root; parent = parent.getParent()) {
                branches.remember(pathKey(parent), true);
            }
            TreeUtil.scrollToVisible(tree, path, false);
        } finally {
            filling = false;
        }
    }

    @Override
    public @Nullable DepNode selection() {
        TreePath path = tree.getSelectionPath();
        return path != null && path.getLastPathComponent() instanceof DepNode n ? n : null;
    }

    @Override
    public @Nullable DepNode place() {
        return selection();
    }

    @Override
    public @Nullable String text() {
        DepNode n = selection();
        return n == null ? null : n.gav();
    }

    @Override
    public @Nls @Nullable String status() {
        return search == null || search.hits() <= DependencyTreeSearch.MAX_OPENED ? null
                : MavenDetectiveBundle.message("views.tree.search.limited", DependencyTreeSearch.MAX_OPENED, search.hits());
    }

    private final class Renderer extends ColoredTreeCellRenderer {
        @Override
        public void customizeCellRenderer(@NotNull JTree t, Object value, boolean selected, boolean open,
                                          boolean leaf, int row, boolean focus) {
            if (!(value instanceof DepNode n)) {
                return;
            }
            boolean applies = n.getState() == DepNode.State.INCLUDED;
            setIcon(applies ? AllIcons.Nodes.PpLib : IconLoader.getDisabledIcon(AllIcons.Nodes.PpLib));
            // Nur noch da, weil darunter etwas Sichtbares hängt: Der Scope sagt, warum
            boolean parentOnly = shown != null && !shown.shows(n);
            append(shown == null ? ModuleConflicts.label(n) : shown.name(n), search != null && search.isHit(n) ? SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES
                    : applies && !parentOnly ? SimpleTextAttributes.REGULAR_ATTRIBUTES : SECONDARY);
            appendVersion(this, n);
            DependencyScope scope = DependencyScope.of(n);
            if (parentOnly || scope != DependencyScope.COMPILE) {
                append("  " + scope.mavenName(), SECONDARY_ITALIC);
            }
            appendSize(this, size.apply(n));
            String state = stateText(n);
            if (state != null) {
                append("  " + state, n.getState() == DepNode.State.CONFLICT ? SimpleTextAttributes.ERROR_ATTRIBUTES
                        : SECONDARY);
            }
            if (isReplaced(n)) {
                append("  " + MavenDetectiveBundle.message("views.tree.managed", n.getPremanagedVersion()), SECONDARY);
            }
        }
    }

    static void appendVersion(@NotNull ColoredTreeCellRenderer target, @NotNull DepNode n) {
        if (n.getVersion() != null) {
            target.append("  ");
            target.append(n.getVersion(), n.getState() == DepNode.State.CONFLICT ? STRIKEOUT : SECONDARY);
        }
    }

    static void appendSize(@NotNull ColoredTreeCellRenderer target, @Nls @Nullable String size) {
        if (size != null) {
            target.append("  " + size, SECONDARY);
        }
    }

    private static boolean isReplaced(DepNode n) {
        return n.getPremanagedVersion() != null && !n.getPremanagedVersion().equals(n.getVersion());
    }

    /** Warum der Eintrag nicht in den Classpath kommt; {@code null}, wenn er es tut. */
    static @Nls @Nullable String stateText(@NotNull DepNode n) {
        return switch (n.getState()) {
            case INCLUDED -> null;
            case CONFLICT -> n.getRelatedVersion() == null ? MavenDetectiveBundle.message("why.displaced")
                    : MavenDetectiveBundle.message("views.tree.displaced", n.getRelatedVersion());
            case DUPLICATE -> MavenDetectiveBundle.message("views.tree.duplicate");
            case CYCLE -> MavenDetectiveBundle.message("views.tree.cycle");
            case EXCLUDED -> MavenDetectiveBundle.message("views.tree.excluded");
        };
    }
}
