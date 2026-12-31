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

/**
 * Ansicht „Baum“: der ganze Dependency-Baum des Moduls. Verdrängte, doppelte und festgelegte Einträge sagen es in
 * Worten, verdrängte Versionen sind außerdem durchgestrichen. Kinder entstehen erst beim Aufklappen.
 */
final class DependencyTreeView implements DependencyView {

    private static final SimpleTextAttributes SECONDARY =
            new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, DetectiveColors.SECONDARY);
    private static final SimpleTextAttributes SECONDARY_ITALIC =
            new SimpleTextAttributes(SimpleTextAttributes.STYLE_ITALIC, DetectiveColors.SECONDARY);
    private static final SimpleTextAttributes STRIKEOUT =
            new SimpleTextAttributes(SimpleTextAttributes.STYLE_STRIKEOUT, DetectiveColors.SECONDARY);

    private final Tree tree = new Tree(new LazyTreeModel(new Object(), n -> List.of(), n -> true));
    /** Vom Nutzer aufgeklappte Knoten ({@link #pathKey}); überdauert Suche und Neuladen desselben Moduls. */
    private final Set<String> expanded = new HashSet<>();
    private @Nullable DepNode root;
    private @Nullable DependencyTreeSearch search;
    /** Auf- und Zuklappen und Auswahl kommen aus dem Code. */
    private boolean filling;

    DependencyTreeView(@NotNull Consumer<DepNode> onSelect) {
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setCellRenderer(new Renderer());
        tree.getAccessibleContext().setAccessibleName(MavenDetectiveBundle.message("views.tree"));
        tree.addTreeSelectionListener(e -> {
            DepNode n = selected();
            if (!filling && n != null) {
                onSelect.accept(n);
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
        // Was eine Suche aufklappt, soll danach nicht offen bleiben
        if (filling || search == null || search.isActive()
                || !(path.getLastPathComponent() instanceof DepNode n) || n == root) {
            return;
        }
        if (open) {
            expanded.add(pathKey(n));
        } else {
            expanded.remove(pathKey(n));
        }
    }

    @Override
    public @NotNull Tree view() {
        return tree;
    }

    @Override
    public void show(@NotNull ModuleDependencies data, @NotNull String query) {
        DepNode before = root;
        root = data.tree();
        if (root != null && before != null && !root.ga().equals(before.ga())) {
            expanded.clear();
        }
        filling = true;
        try {
            if (root == null) {
                search = null;
                root = before;   // beim Neuladen bleibt bekannt, wozu die aufgeklappten Knoten gehören
                tree.setModel(new LazyTreeModel(new Object(), n -> List.of(), n -> true));
                return;
            }
            DependencyTreeSearch s = new DependencyTreeSearch(root, query);
            search = s;
            tree.setModel(new LazyTreeModel(root, n -> s.children((DepNode) n), n -> s.isLeaf((DepNode) n)));
            if (s.isActive()) {
                for (DepNode hit : s.opened()) {
                    tree.expandPath(treePath(hit).getParentPath());
                }
            } else {
                restore(new TreePath(root), root, "");
            }
        } finally {
            filling = false;
        }
    }

    /** Klappt die gemerkten Knoten wieder auf; berührt nur offene Zweige. */
    private void restore(TreePath path, DepNode node, String key) {
        if (expanded.isEmpty()) {
            return;
        }
        for (DepNode c : node.getChildren()) {
            String k = key + "/" + ModuleConflicts.key(c);
            if (expanded.contains(k)) {
                TreePath p = path.pathByAddingChild(c);
                tree.expandPath(p);
                restore(p, c, k);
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
            TreeUtil.scrollToVisible(tree, path, false);
        } finally {
            filling = false;
        }
    }

    private @Nullable DepNode selected() {
        TreePath path = tree.getSelectionPath();
        return path != null && path.getLastPathComponent() instanceof DepNode n ? n : null;
    }

    @Override
    public @Nullable String text() {
        DepNode n = selected();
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
            append(ModuleConflicts.label(n), search != null && search.isHit(n) ? SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES
                    : applies ? SimpleTextAttributes.REGULAR_ATTRIBUTES : SECONDARY);
            if (n.getVersion() != null) {
                append("  ");
                append(n.getVersion(), n.getState() == DepNode.State.CONFLICT ? STRIKEOUT : SECONDARY);
            }
            if (n.getScope() != null && !"compile".equals(n.getScope())) {
                append("  " + n.getScope(), SECONDARY_ITALIC);
            }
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
