package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Was die Ansichten eines Moduls zeigen; unveränderlich, je Projekt gemerkt.
 *
 * @param scopes   Scopes, die der Filter durchlässt
 * @param groupIds mit {@code groupId}
 * @param sizes    mit der Größe der JARs
 */
record DependencyViewOptions(@NotNull Set<DependencyScope> scopes, boolean groupIds, boolean sizes) {

    /** Gemerkt werden die ausgeblendeten Scopes: So gilt ohne Eintrag „alle an“. */
    private static final String HIDDEN_KEY = "MavenDetective.Dependencies.hiddenScopes";
    private static final String GROUP_KEY = "MavenDetective.Dependencies.groupId";
    private static final String SIZE_KEY = "MavenDetective.Dependencies.jarSize";

    static final DependencyViewOptions DEFAULT = new DependencyViewOptions(EnumSet.allOf(DependencyScope.class), true, false);

    DependencyViewOptions {
        Set<DependencyScope> copy = EnumSet.noneOf(DependencyScope.class);
        copy.addAll(scopes);
        scopes = Collections.unmodifiableSet(copy);
    }

    static @NotNull DependencyViewOptions load(@NotNull Project project) {
        PropertiesComponent properties = PropertiesComponent.getInstance(project);
        List<String> hidden = List.of(properties.getValue(HIDDEN_KEY, "").split(","));
        Set<DependencyScope> scopes = EnumSet.noneOf(DependencyScope.class);
        for (DependencyScope s : DependencyScope.values()) {
            if (!hidden.contains(s.mavenName())) {
                scopes.add(s);
            }
        }
        return new DependencyViewOptions(scopes, properties.getBoolean(GROUP_KEY, DEFAULT.groupIds),
                properties.getBoolean(SIZE_KEY, DEFAULT.sizes));
    }

    void save(@NotNull Project project) {
        List<String> hidden = new ArrayList<>();
        for (DependencyScope s : DependencyScope.values()) {
            if (!scopes.contains(s)) {
                hidden.add(s.mavenName());
            }
        }
        PropertiesComponent properties = PropertiesComponent.getInstance(project);
        properties.setValue(HIDDEN_KEY, String.join(",", hidden), "");
        properties.setValue(GROUP_KEY, groupIds, DEFAULT.groupIds);
        properties.setValue(SIZE_KEY, sizes, DEFAULT.sizes);
    }

    /** Mindestens ein Scope ist ausgeblendet. */
    boolean isFiltered() {
        return scopes.size() < DependencyScope.values().length;
    }

    @NotNull DependencyViewOptions withScope(@NotNull DependencyScope scope, boolean shown) {
        Set<DependencyScope> next = EnumSet.noneOf(DependencyScope.class);
        next.addAll(scopes);
        if (shown) {
            next.add(scope);
        } else {
            next.remove(scope);
        }
        return new DependencyViewOptions(next, groupIds, sizes);
    }

    @NotNull DependencyViewOptions withAllScopes() {
        return new DependencyViewOptions(DEFAULT.scopes, groupIds, sizes);
    }

    @NotNull DependencyViewOptions withGroupIds(boolean shown) {
        return new DependencyViewOptions(scopes, shown, sizes);
    }

    @NotNull DependencyViewOptions withSizes(boolean shown) {
        return new DependencyViewOptions(scopes, groupIds, shown);
    }
}
