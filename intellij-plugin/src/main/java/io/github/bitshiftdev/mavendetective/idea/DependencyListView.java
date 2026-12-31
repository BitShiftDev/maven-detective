package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ui.ColoredListCellRenderer;
import com.intellij.ui.ListSpeedSearch;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.components.JBList;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.DefaultListModel;
import javax.swing.JList;
import javax.swing.ListSelectionModel;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Ansicht „Liste“: jede Dependency im Classpath einmal, mit der Zahl verdrängter Stellen. */
final class DependencyListView implements DependencyView {

    private final DefaultListModel<ModuleDependencies.Entry> model = new DefaultListModel<>();
    private final JBList<ModuleDependencies.Entry> list = new JBList<>(model);
    /** Auswahl kommt aus dem Code: nicht melden. */
    private boolean selecting;

    DependencyListView(@NotNull Consumer<DepNode> onSelect) {
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new Renderer());
        list.getAccessibleContext().setAccessibleName(MavenDetectiveBundle.message("views.list"));
        list.addListSelectionListener(e -> {
            ModuleDependencies.Entry entry = list.getSelectedValue();
            if (!e.getValueIsAdjusting() && !selecting && entry != null) {
                onSelect.accept(entry.node());
            }
        });
        ListSpeedSearch.installOn(list, e -> e.node().ga());
    }

    @Override
    public @NotNull JBList<ModuleDependencies.Entry> view() {
        return list;
    }

    @Override
    public void show(@NotNull ModuleDependencies data, @NotNull String query) {
        List<ModuleDependencies.Entry> visible = new ArrayList<>();
        for (ModuleDependencies.Entry e : data.entries()) {
            if (ModuleDependencies.matches(e.node(), query)) {
                visible.add(e);
            }
        }
        selecting = true;
        try {
            model.clear();
            model.addAll(visible);
        } finally {
            selecting = false;
        }
    }

    /** Die Liste kennt je {@code groupId:artifactId} nur einen Eintrag, auch für andere Typen und Classifier. */
    @Override
    public void select(@Nullable DepNode node) {
        selecting = true;
        try {
            for (int i = 0; node != null && i < model.size(); i++) {
                if (model.get(i).node().ga().equals(node.ga())) {
                    list.setSelectedIndex(i);
                    list.ensureIndexIsVisible(i);
                    return;
                }
            }
            list.clearSelection();
        } finally {
            selecting = false;
        }
    }

    @Override
    public @Nullable DepNode selection() {
        ModuleDependencies.Entry entry = list.getSelectedValue();
        return entry == null ? null : entry.node();
    }

    @Override
    public @Nullable String text() {
        DepNode n = selection();
        return n == null ? null : n.gav();
    }

    private static final class Renderer extends ColoredListCellRenderer<ModuleDependencies.Entry> {
        @Override
        protected void customizeCellRenderer(@NotNull JList<? extends ModuleDependencies.Entry> l, ModuleDependencies.Entry value,
                                             int index, boolean selected, boolean focus) {
            DepNode n = value.node();
            append(n.ga());
            append("  " + n.getVersion(), SimpleTextAttributes.GRAYED_ATTRIBUTES);
            if (n.getScope() != null && !"compile".equals(n.getScope())) {
                append("  " + n.getScope(), SimpleTextAttributes.GRAYED_ITALIC_ATTRIBUTES);
            }
            if (n.depth() > 1) {
                append("  " + MavenDetectiveBundle.message("matrix.source.transitive"), SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES);
            }
            if (value.displaced() > 0) {
                append("  " + MavenDetectiveBundle.message("dependencies.displaced", value.displaced()), SimpleTextAttributes.ERROR_ATTRIBUTES);
            }
        }
    }
}
