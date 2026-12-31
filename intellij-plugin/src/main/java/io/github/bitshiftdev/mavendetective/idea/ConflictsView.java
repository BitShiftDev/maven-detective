package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.icons.AllIcons;
import com.intellij.ui.ColoredTreeCellRenderer;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.TreeSpeedSearch;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.util.ui.tree.TreeUtil;
import io.github.bitshiftdev.mavendetective.core.deps.ConflictReport;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Conflict;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Kind;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Occurrence;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectiveColors;
import io.github.bitshiftdev.mavendetective.idea.ui.LazyTreeModel;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import javax.swing.JTree;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeExpansionListener;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Ansicht „Konflikte“: die {@link ModuleConflicts} des Moduls in deren Reihenfolge, darunter je Konflikt der Hinweis
 * auf eine zu niedrig festgelegte Version und die Stellen, die eine Version verlangen. Einteilung und Texte wie im
 * CLI-Befehl {@code conflicts}.
 */
final class ConflictsView implements DependencyView {

    /** So viele dringende Konflikte sind anfangs aufgeklappt. */
    private static final int OPEN_AT_START = 20;
    private static final SimpleTextAttributes SECONDARY =
            new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, DetectiveColors.SECONDARY);

    /** Eine Zeile im Baum. */
    sealed interface Row {
        @NotNull Conflict conflict();
    }

    record Head(@NotNull Conflict conflict) implements Row {
    }

    record Hint(@NotNull Conflict conflict, @Nls @NotNull String text) implements Row {
    }

    record Place(@NotNull Conflict conflict, @NotNull Occurrence occurrence) implements Row {
    }

    private final Tree tree = new Tree();
    /** Was der Nutzer auf- oder zugeklappt hat, je Artefakt; sonst gilt {@link #openAtStart}. */
    private final Map<String, Boolean> open = new HashMap<>();
    private final Object root = new Object();
    private List<Head> heads = List.of();
    private @Nullable ModuleDependencies data;
    private @Nullable String moduleGa;
    /** Auf- und Zuklappen und Auswahl kommen aus dem Code. */
    private boolean filling;

    ConflictsView(@NotNull Consumer<DepNode> onSelect) {
        tree.setModel(model());
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setCellRenderer(new Renderer());
        tree.getAccessibleContext().setAccessibleName(MavenDetectiveBundle.message("views.conflicts"));
        tree.addTreeSelectionListener(e -> {
            Row row = selected();
            if (!filling && row != null) {
                onSelect.accept(node(row));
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
                path.getLastPathComponent() instanceof Head h ? h.conflict().getLabel() : null);
    }

    private void remember(TreePath path, boolean expanded) {
        if (!filling && path.getLastPathComponent() instanceof Head h) {
            open.put(h.conflict().getKey(), expanded);
        }
    }

    private LazyTreeModel model() {
        return new LazyTreeModel(root, n -> n == root ? heads : n instanceof Head h ? places(h.conflict()) : List.of(),
                n -> n == root ? heads.isEmpty() : !(n instanceof Head));
    }

    private static List<Row> places(Conflict c) {
        List<Row> out = new ArrayList<>();
        String hint = ConflictReport.hint(c);
        if (hint != null) {
            out.add(new Hint(c, hint));
        }
        for (List<Occurrence> same : c.byRequestedVersion().values()) {
            for (Occurrence o : same) {
                out.add(new Place(c, o));
            }
        }
        return out;
    }

    @Override
    public @NotNull Tree view() {
        return tree;
    }

    @Override
    public void show(@NotNull ModuleDependencies data, @NotNull String query) {
        this.data = data;
        if (data.tree() != null && !data.tree().ga().equals(moduleGa)) {
            open.clear();
            moduleGa = data.tree().ga();
        }
        List<Head> visible = new ArrayList<>();
        if (data.conflicts() != null) {
            for (Conflict c : data.conflicts().getConflicts()) {
                if (ModuleDependencies.matches(c.getOccurrences().get(0).getNode(), query)) {
                    visible.add(new Head(c));
                }
            }
        }
        heads = visible;
        filling = true;
        try {
            tree.setModel(model());
            for (int i = 0; i < heads.size(); i++) {
                Head h = heads.get(i);
                if (open.getOrDefault(h.conflict().getKey(), i < OPEN_AT_START && openAtStart(h.conflict()))) {
                    tree.expandPath(new TreePath(new Object[] {root, h}));
                }
            }
        } finally {
            filling = false;
        }
    }

    private static boolean openAtStart(Conflict c) {
        return c.getKind() == Kind.RISKY || ConflictReport.hint(c) != null;
    }

    @Override
    public void select(@Nullable DepNode node) {
        filling = true;
        try {
            TreePath path = node == null ? null : path(node);
            if (path == null) {
                tree.clearSelection();
                return;
            }
            tree.setSelectionPath(path);
            TreeUtil.scrollToVisible(tree, path, false);
        } finally {
            filling = false;
        }
    }

    /** Für die geltende Dependency die Zeile des Konflikts, für eine andere Stelle deren Zeile. */
    private @Nullable TreePath path(DepNode node) {
        String key = ModuleConflicts.key(node);
        for (Head h : heads) {
            if (!h.conflict().getKey().equals(key)) {
                continue;
            }
            TreePath path = new TreePath(new Object[] {root, h});
            if (node != node(h)) {
                for (Object row : ((LazyTreeModel) tree.getModel()).children(h)) {
                    if (row instanceof Place p && p.occurrence().getNode() == node) {
                        return path.pathByAddingChild(row);
                    }
                }
            }
            return path;
        }
        return null;
    }

    private @NotNull DepNode node(@NotNull Row row) {
        if (row instanceof Place p) {
            return p.occurrence().getNode();
        }
        DepNode applies = data == null ? null : data.byKey(row.conflict().getKey());
        return applies != null ? applies : row.conflict().getOccurrences().get(0).getNode();
    }

    @Nullable Row selected() {
        TreePath path = tree.getSelectionPath();
        return path != null && path.getLastPathComponent() instanceof Row r ? r : null;
    }

    @Override
    public @Nullable DepNode selection() {
        Row row = selected();
        return row == null ? null : node(row);
    }

    @Override
    public @Nullable String text() {
        Row row = selected();
        if (row == null) {
            return null;
        }
        if (row instanceof Hint h) {
            return h.text();
        }
        if (row instanceof Place p) {
            return p.conflict().getLabel() + ":" + ConflictReport.version(p.conflict(), p.occurrence())
                    + " – " + ConflictReport.place(p.occurrence());
        }
        return row.conflict().getLabel() + ":" + row.conflict().getVersion();
    }

    @Override
    public @Nls @Nullable String status() {
        return data == null || data.conflicts() == null || data.conflicts().getConflicts().isEmpty() ? null
                : ConflictReport.counts(data.conflicts());
    }

    private static final class Renderer extends ColoredTreeCellRenderer {
        @Override
        public void customizeCellRenderer(@NotNull JTree t, Object value, boolean selected, boolean expanded,
                                          boolean leaf, int row, boolean focus) {
            if (value instanceof Head h) {
                Conflict c = h.conflict();
                setIcon(icon(c.getKind()));
                append(ConflictReport.kind(c.getKind()), c.getKind() == Kind.RISKY ? SimpleTextAttributes.ERROR_ATTRIBUTES
                        : SECONDARY);
                append("  " + c.getLabel());
                append("  " + c.getVersion(), SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES);
                if (ConflictReport.hint(c) != null) {
                    append("  " + MavenDetectiveBundle.message("views.conflicts.below"), SimpleTextAttributes.ERROR_ATTRIBUTES);
                }
            } else if (value instanceof Hint h) {
                setIcon(AllIcons.General.Warning);
                append(h.text());
            } else if (value instanceof Place p) {
                setIcon(AllIcons.Nodes.PpLib);
                append(ConflictReport.version(p.conflict(), p.occurrence()), p.conflict().isHigher(p.occurrence())
                        ? SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES : SimpleTextAttributes.REGULAR_ATTRIBUTES);
                append("  " + MavenDetectiveBundle.message("views.conflicts.requested.by", ConflictReport.place(p.occurrence())),
                        SECONDARY);
            }
        }
    }

    private static Icon icon(Kind kind) {
        return switch (kind) {
            case RISKY -> AllIcons.General.Error;
            case MANAGED -> AllIcons.General.Pin_tab;
            case HARMLESS -> AllIcons.General.Information;
        };
    }
}
