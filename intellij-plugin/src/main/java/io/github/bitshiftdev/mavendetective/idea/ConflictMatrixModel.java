package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.base.MavenVersion;
import io.github.bitshiftdev.mavendetective.core.deps.ConflictMatrix;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Rechenlogik der Seite „Konflikt-Matrix“ (A2) ohne Swing: Filter, Sortierung, Spalten, Auswahl über Neuberechnungen,
 * Versionen zum Festlegen.
 */
final class ConflictMatrixModel {

    /** Trennzeichen, an denen ein gemeinsamer Präfix der Modulnamen abgeschnitten werden darf. */
    private static final String NAME_SEPARATORS = "-._";

    private ConflictMatrixModel() {
    }

    /** Version, auf die die Zeile hinausläuft: der Vorschlag zum Festlegen, sonst die höchste. */
    static @NotNull String suggested(@NotNull ConflictMatrix.Row row) {
        return row.getPin() != null ? row.getPin().getVersion() : MavenVersion.max(row.versions());
    }

    /** Zelle weicht vom {@link #suggested Vorschlag} ab – nur in Zeilen mit mehreren Versionen. */
    static boolean deviates(@NotNull ConflictMatrix.Row row, @Nullable ConflictMatrix.Cell cell) {
        return cell != null && row.isDivergent() && !cell.getVersion().equals(suggested(row));
    }

    /**
     * Spalten für den Filter „nur abweichende Module“: Module, die in mindestens einer der {@code rows} vom
     * Vorschlag abweichen, in der Reihenfolge der Matrix. Module, die überall die Zielversion haben, tragen
     * zur Entscheidung nichts bei und kosten bei großen Reactors nur Breite.
     */
    static @NotNull List<ConflictMatrix.Module> deviatingModules(@NotNull List<ConflictMatrix.Module> modules,
                                                                 @NotNull List<ConflictMatrix.Row> rows) {
        List<ConflictMatrix.Module> out = new ArrayList<>();
        for (ConflictMatrix.Module m : modules) {
            for (ConflictMatrix.Row r : rows) {
                if (deviates(r, r.cell(m))) {
                    out.add(m);
                    break;
                }
            }
        }
        return out;
    }

    /** Zeilen mit den meisten Versionen zuerst; bei gleicher Zahl bleibt die Reihenfolge der Matrix. */
    static @NotNull List<ConflictMatrix.Row> mostVersionsFirst(@NotNull List<ConflictMatrix.Row> rows) {
        List<ConflictMatrix.Row> out = new ArrayList<>(rows);
        // List.sort ist stabil
        out.sort(Comparator.comparingInt((ConflictMatrix.Row r) -> r.versions().size()).reversed());
        return out;
    }

    /**
     * Spaltenköpfe ohne den Präfix, den alle Modulnamen teilen ({@code shop-order}, {@code shop-billing} →
     * {@code order}, {@code billing}). Abgeschnitten wird nur bis zu einem Trennzeichen und nur, wenn jeder
     * Name danach noch Text hat; bei weniger als zwei Namen bleiben sie, wie sie sind.
     */
    static @NotNull List<String> shortNames(@NotNull List<String> names) {
        if (names.size() < 2) {
            return names;
        }
        int cut = commonPrefixAtSeparator(names);
        if (cut == 0) {
            return names;
        }
        List<String> out = new ArrayList<>(names.size());
        for (String n : names) {
            out.add(n.substring(cut));
        }
        return out;
    }

    /** Länge des gemeinsamen Präfixes bis einschließlich des letzten Trennzeichens darin; 0, wenn keiner passt. */
    private static int commonPrefixAtSeparator(List<String> names) {
        String first = names.get(0);
        int common = first.length();
        for (String n : names) {
            int i = 0;
            while (i < common && i < n.length() && n.charAt(i) == first.charAt(i)) {
                i++;
            }
            common = i;
        }
        int cut = 0;
        for (int i = 0; i < common; i++) {
            if (NAME_SEPARATORS.indexOf(first.charAt(i)) >= 0) {
                cut = i + 1;
            }
        }
        for (String n : names) {
            if (n.length() <= cut) {
                return 0;
            }
        }
        return cut;
    }

    /** Sichtbare Zeilen: mit {@code onlyDivergent} nur abweichende, dazu der Suchtext in {@code g:a}. */
    static @NotNull PanelFilter.Filtered<ConflictMatrix.Row> visible(@NotNull ConflictMatrix matrix, boolean onlyDivergent,
                                                                  @Nullable String search) {
        return PanelFilter.apply(matrix.getRows(), r -> !onlyDivergent || r.isDivergent(), search,
                (r, q) -> PanelFilter.contains(r.ga(), q));
    }

    /**
     * Sprung auf {@code ga} (aus Übersicht, Editor, „Warum diese Version?“): die Zeile und ob der Filter „nur
     * abweichende“ danach noch gilt – eine gleichförmige Zeile wäre sonst unsichtbar.
     */
    record Preselect(@Nullable ConflictMatrix.Row row, boolean onlyDivergent) {
    }

    static @NotNull Preselect preselect(@NotNull ConflictMatrix matrix, @NotNull String ga, boolean onlyDivergent) {
        for (ConflictMatrix.Row r : matrix.getRows()) {
            if (r.ga().equals(ga)) {
                return new Preselect(r, onlyDivergent && r.isDivergent());
            }
        }
        return new Preselect(null, onlyDivergent);
    }

    /**
     * Wo die zuvor gewählte Zeile jetzt steht: dieselbe Zeile, sonst (nach Neuberechnung) die mit demselben
     * {@code g:a}; -1, wenn sie ausgeblendet ist.
     */
    static int indexOf(@NotNull List<ConflictMatrix.Row> rows, @Nullable ConflictMatrix.Row before) {
        if (before == null) {
            return -1;
        }
        int same = rows.indexOf(before);
        if (same >= 0) {
            return same;
        }
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).ga().equals(before.ga())) {
                return i;
            }
        }
        return -1;
    }

    /** Versionen zur Auswahl beim Festlegen, die höchste zuerst. */
    static @NotNull List<String> pinChoices(@NotNull ConflictMatrix.Row row) {
        List<String> out = new ArrayList<>(row.versions());
        java.util.Collections.reverse(out);
        return out;
    }

    /**
     * Versionen, die das Kontextmenü einer Zelle zum Festlegen anbietet: die der Zelle, dazu der Vorschlag, wenn er
     * abweicht. Leer, wenn es keinen gemeinsamen Parent zum Festlegen gibt.
     *
     * @param cellVersion Version der Zelle unter der Maus ({@code null}: Zeilenkopf)
     */
    static @NotNull List<String> pinOffers(@NotNull ConflictMatrix.Row row, @Nullable String cellVersion) {
        ConflictMatrix.Pin p = row.getPin();
        List<String> out = new ArrayList<>();
        if (p == null) {
            return out;
        }
        if (cellVersion != null) {
            out.add(cellVersion);
        }
        if (!p.getVersion().equals(cellVersion)) {
            out.add(p.getVersion());
        }
        return out;
    }
}
