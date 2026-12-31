package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/**
 * Welche Zweige eines Baums offen sind, je Pfad als Text; überdauert ein neues Modell desselben Moduls. Eine Suche führt
 * eigene offene Zweige: Was sie aufklappt, soll danach nicht offen bleiben.
 */
final class OpenBranches {

    private String module = "";
    private String query = "";
    private final Set<String> open = new HashSet<>();
    private final Set<String> openInSearch = new HashSet<>();
    /** Von der laufenden Suche schon einmal aufgeklappt: Was der Nutzer danach zuklappt, bleibt zu. */
    private final Set<String> offered = new HashSet<>();

    /** Neuer Stand; {@code fromSearch}: Zweige, die eine Suche aufklappt (ohne Suche leer). */
    void begin(@NotNull String nextModule, @NotNull String nextQuery, @NotNull Collection<String> fromSearch) {
        if (!nextModule.equals(module)) {
            module = nextModule;
            open.clear();
            clearSearch();
        }
        if (!nextQuery.equals(query)) {
            query = nextQuery;
            clearSearch();
        }
        for (String path : fromSearch) {
            if (offered.add(path)) {
                openInSearch.add(path);
            }
        }
    }

    private void clearSearch() {
        openInSearch.clear();
        offered.clear();
    }

    private Set<String> current() {
        return query.isEmpty() ? open : openInSearch;
    }

    boolean isOpen(@NotNull String path) {
        return current().contains(path);
    }

    void remember(@NotNull String path, boolean expanded) {
        if (expanded) {
            current().add(path);
        } else {
            current().remove(path);
        }
    }
}
