package io.github.bitshiftdev.mavendetective.idea.ui;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.tree.TreePath;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.InputEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/** Die Zeile unter dem Mauszeiger in Liste, Baum und Tabelle: Was ein Klick auslöst, soll für sie gelten. */
public final class RowUnderMouse {

    private RowUnderMouse() {
    }

    /**
     * Wählt beim Rechtsklick die Zeile unter dem Mauszeiger, bevor das Kontextmenü aufgeht; gehört sie schon zu einer
     * Mehrfachauswahl, bleibt diese. Liegt dort keine Zeile, endet die Auswahl, damit kein Eintrag des Menüs für sie
     * gilt. Das Menü per Tastatur ändert nichts. Vor dem {@code PopupHandler} installieren.
     */
    static void selectBeforePopup(@NotNull JComponent view) {
        view.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                select(view, e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                select(view, e);
            }
        });
    }

    private static void select(JComponent view, MouseEvent e) {
        if (!e.isPopupTrigger() || isFromKeyboard(e)) {
            return;
        }
        if (view instanceof JList<?> list) {
            int row = row(list, e.getPoint());
            if (row < 0) {
                list.clearSelection();
            } else if (!list.isSelectedIndex(row)) {
                list.setSelectedIndex(row);
            }
        } else if (view instanceof JTree tree) {
            TreePath path = path(tree, e.getPoint());
            if (path == null) {
                tree.clearSelection();
            } else if (!tree.isPathSelected(path)) {
                tree.setSelectionPath(path);
            }
        } else if (view instanceof JTable table) {
            int row = table.rowAtPoint(e.getPoint());
            if (row < 0) {
                table.clearSelection();
            } else if (!table.isRowSelected(row)) {
                table.setRowSelectionInterval(row, row);
            }
            if (table.getColumnSelectionAllowed() && table.columnAtPoint(e.getPoint()) < 0) {
                table.getColumnModel().getSelectionModel().clearSelection();   // neben der letzten Spalte
            }
        }
    }

    /** Die IDE öffnet das Menü per Tastatur mit einem erfundenen Mausklick; ihm fehlt die gedrückte Taste. */
    private static boolean isFromKeyboard(MouseEvent e) {
        return e.getID() == MouseEvent.MOUSE_PRESSED && (e.getButton() == MouseEvent.NOBUTTON
                || (e.getModifiersEx() & InputEvent.getMaskForButton(e.getButton())) == 0);
    }

    /** Liegt unter {@code point} eine gewählte Zeile? Neben dem Text zählt mit, unter der letzten Zeile nicht. */
    public static boolean isSelected(@NotNull JComponent view, @NotNull Point point) {
        if (view instanceof JList<?> list) {
            int row = row(list, point);
            return row >= 0 && list.isSelectedIndex(row);
        }
        if (view instanceof JTree tree) {
            TreePath path = path(tree, point);
            return path != null && tree.isPathSelected(path);
        }
        return view instanceof JTable table && table.rowAtPoint(point) >= 0 && table.isRowSelected(table.rowAtPoint(point));
    }

    private static int row(JList<?> list, Point point) {
        int row = list.locationToIndex(point);   // unter der letzten Zeile die letzte
        Rectangle bounds = row < 0 ? null : list.getCellBounds(row, row);
        return bounds != null && bounds.contains(point) ? row : -1;
    }

    private static @Nullable TreePath path(JTree tree, Point point) {
        TreePath path = tree.getClosestPathForLocation(point.x, point.y);
        Rectangle bounds = path == null ? null : tree.getPathBounds(path);
        return bounds != null && point.y >= bounds.y && point.y < bounds.y + bounds.height ? path : null;
    }
}
