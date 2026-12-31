package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;

/**
 * Eine der Ansichten in {@link DependencyViews}; meldet, was der Nutzer wählt, an den Empfänger aus ihrem Konstruktor.
 * Nur EDT.
 */
interface DependencyView {

    /** Liste oder Baum, die den Fokus bekommt. */
    @NotNull JComponent view();

    /** Neuer Stand oder andere Suche ({@code query} klein geschrieben, leer = alles); meldet keine Auswahl. */
    void show(@NotNull ModuleDependencies data, @NotNull String query);

    /** Wählt {@code node} oder hebt die Auswahl auf, wenn er hier nicht vorkommt; meldet das nicht. */
    void select(@Nullable DepNode node);

    /** Gewählter Eintrag; {@code null} ohne Auswahl. */
    @Nullable DepNode selection();

    /** Sagt der Seite, wohin F4 aus der Auswahl führt. */
    default void locate(@NotNull DependencyViews.Page page) {
        page.locate(selection());
    }

    /** Text für Strg+C; {@code null} ohne Auswahl. */
    @Nullable String text();

    /** Satz zum gezeigten Stand für die Statuszeile. */
    default @Nls @Nullable String status() {
        return null;
    }
}
