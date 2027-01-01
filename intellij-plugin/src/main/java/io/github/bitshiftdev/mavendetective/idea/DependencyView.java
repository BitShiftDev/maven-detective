package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JTree;
import javax.swing.tree.TreeCellRenderer;

/**
 * Eine der Ansichten in {@link DependencyViews}; meldet, was der Nutzer wählt, an den Empfänger aus ihrem Konstruktor.
 * Nur EDT.
 */
interface DependencyView {

    /** Liste oder Baum, die den Fokus bekommt. */
    @NotNull JComponent view();

    /** Neuer Stand oder andere Suche ({@code query} klein geschrieben, leer = alles); meldet keine Auswahl. */
    void show(@NotNull VisibleDependencies data, @NotNull String query);

    /** Wählt {@code node} oder hebt die Auswahl auf, wenn er hier nicht vorkommt; meldet das nicht. */
    void select(@Nullable DepNode node);

    /** Gewählter Eintrag; {@code null} ohne Auswahl. */
    @Nullable DepNode selection();

    /**
     * Die Stelle im Baum, für die die gewählte Zeile steht; {@code null}, wenn sie das Artefakt als Ganzes meint oder
     * nichts gewählt ist.
     */
    default @Nullable DepNode place() {
        return null;
    }

    /** Sagt der Seite, wohin F4 aus der Auswahl führt. */
    default void locate(@NotNull DependencyViews.Page page) {
        page.locate(selection());
    }

    /** Die Zeilen sind länger oder kürzer geworden, sonst hat sich nichts geändert. */
    default void repaintRows() {
        if (view() instanceof JTree tree) {
            // Swing verwirft die gemerkten Breiten nur, wenn sich eine dieser Eigenschaften ändert
            TreeCellRenderer renderer = tree.getCellRenderer();
            tree.setCellRenderer(null);
            tree.setCellRenderer(renderer);
        } else if (view() instanceof JList<?> list) {
            list.setFixedCellWidth(1);
            list.setFixedCellWidth(-1);
        }
    }

    /** Text für Strg+C; {@code null} ohne Auswahl. */
    @Nullable String text();

    /** Satz zum gezeigten Stand für die Statuszeile. */
    default @Nls @Nullable String status() {
        return null;
    }
}
