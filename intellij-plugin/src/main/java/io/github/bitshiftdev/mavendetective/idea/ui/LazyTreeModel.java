package io.github.bitshiftdev.mavendetective.idea.ui;

import org.jetbrains.annotations.NotNull;

import javax.swing.event.TreeModelListener;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreePath;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Baum, der die Kinder eines Knotens erst beim Aufklappen erfragt und danach behält. Der Inhalt ändert sich nie: Für
 * einen neuen Stand bekommt der {@code JTree} ein neues Modell. Nur EDT.
 */
public final class LazyTreeModel implements TreeModel {

    private final Object root;
    private final Function<Object, List<?>> children;
    private final Predicate<Object> leaf;
    private final Map<Object, List<?>> loaded = new IdentityHashMap<>();

    /** @param leaf ob ein Knoten keine Kinder hat; muss ohne deren Aufbau auskommen */
    public LazyTreeModel(@NotNull Object root, @NotNull Function<Object, List<?>> children, @NotNull Predicate<Object> leaf) {
        this.root = root;
        this.children = children;
        this.leaf = leaf;
    }

    public @NotNull List<?> children(@NotNull Object parent) {
        List<?> known = loaded.get(parent);
        if (known == null) {
            known = children.apply(parent);
            loaded.put(parent, known);
        }
        return known;
    }

    /** Zahl der Knoten, deren Kinder schon erfragt wurden. */
    public int loadedNodes() {
        return loaded.size();
    }

    @Override
    public Object getRoot() {
        return root;
    }

    @Override
    public Object getChild(Object parent, int index) {
        return children(parent).get(index);
    }

    @Override
    public int getChildCount(Object parent) {
        return children(parent).size();
    }

    @Override
    public boolean isLeaf(Object node) {
        return leaf.test(node);
    }

    @Override
    public int getIndexOfChild(Object parent, Object child) {
        return parent == null || child == null ? -1 : children(parent).indexOf(child);
    }

    @Override
    public void valueForPathChanged(TreePath path, Object newValue) {
        // nicht bearbeitbar
    }

    @Override
    public void addTreeModelListener(TreeModelListener l) {
        // unveränderlich: es gibt nichts zu melden
    }

    @Override
    public void removeTreeModelListener(TreeModelListener l) {
        // siehe addTreeModelListener
    }
}
