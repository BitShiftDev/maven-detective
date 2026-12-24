package io.github.bitshiftdev.mavendetective.core.pom;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Was {@code <project>} und {@code <profile>} gemeinsam haben (Mavens {@code ModelBase}): Properties, Dependencies,
 * {@code dependencyManagement} und Module, wie sie in der Datei stehen. Nach dem Lesen unveränderlich.
 */
public abstract class PomSection {

    final Map<String, PomFile.Property> properties = new LinkedHashMap<String, PomFile.Property>();
    final List<PomFile.Dep> dependencies = new ArrayList<PomFile.Dep>();
    final List<PomFile.Dep> managed = new ArrayList<PomFile.Dep>();
    final List<PomFile.ModuleEntry> modules = new ArrayList<PomFile.ModuleEntry>();
    /** {@code <subprojects>} aus Modell 4.1.0; sind welche da, übergeht Maven 4 {@code <modules>}. */
    final List<PomFile.ModuleEntry> subprojects = new ArrayList<PomFile.ModuleEntry>();

    PomSection() {
    }

    public Map<String, PomFile.Property> getProperties() { return Collections.unmodifiableMap(properties); }

    /** Dependencies ohne {@code dependencyManagement}. */
    public List<PomFile.Dep> getDependencies() { return Collections.unmodifiableList(dependencies); }

    public List<PomFile.Dep> getManagedDependencies() { return Collections.unmodifiableList(managed); }

    /** {@code <subprojects>}, sonst {@code <modules>}, in Dokumentreihenfolge. */
    public List<PomFile.ModuleEntry> getModules() {
        return Collections.unmodifiableList(subprojects.isEmpty() ? modules : subprojects);
    }

    void copyFrom(PomSection other) {
        properties.putAll(other.properties);
        dependencies.addAll(other.dependencies);
        managed.addAll(other.managed);
        modules.addAll(other.modules);
        subprojects.addAll(other.subprojects);
    }

    /**
     * Mischt ein aktives Profil ein wie Mavens {@code ProfileInjector}: Das Profil gewinnt; ersetzte Dependencies behalten
     * ihren Platz, neue kommen ans Ende.
     */
    void inject(PomSection profile) {
        properties.putAll(profile.properties);
        merge(dependencies, profile.dependencies);
        merge(managed, profile.managed);
        modules.addAll(profile.modules);
        subprojects.addAll(profile.subprojects);
    }

    private static void merge(List<PomFile.Dep> target, List<PomFile.Dep> source) {
        if (source.isEmpty()) {
            return; // Maven lässt die Liste dann unverändert, auch mit doppelten Einträgen
        }
        Map<String, PomFile.Dep> merged = new LinkedHashMap<String, PomFile.Dep>();
        for (PomFile.Dep d : target) {
            merged.put(d.managementKey(), d);
        }
        for (PomFile.Dep d : source) {
            merged.put(d.managementKey(), d);
        }
        target.clear();
        target.addAll(merged.values());
    }
}
