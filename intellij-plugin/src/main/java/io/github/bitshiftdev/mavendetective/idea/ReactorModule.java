package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Ein Maven-Modul mit seinen direkten Untermodulen ({@code <modules>}). Ein Root-Build ist der Baum unter seinem
 * obersten Aggregator.
 *
 * @param version     {@code null}: nicht bekannt
 * @param defaultGoal nennt die POM selbst ein Goal ({@code <defaultGoal>})? Dann läuft Maven auch ohne eines im Befehl
 */
record ReactorModule(@NotNull Path pom, @NotNull String groupId, @NotNull String artifactId, @Nullable String version,
                     boolean defaultGoal, @NotNull List<ReactorModule> modules) {

    private static final String DEFAULT_POM = "pom.xml";

    ReactorModule(@NotNull Path pom, @NotNull String groupId, @NotNull String artifactId, @Nullable String version,
                  @NotNull List<ReactorModule> modules) {
        this(pom, groupId, artifactId, version, false, modules);
    }

    /** Ordner der POM. */
    @NotNull Path directory() {
        Path parent = pom.getParent();
        return parent == null ? pom : parent;
    }

    /** Name der POM-Datei, wenn Maven sie nicht von selbst findet; sonst {@code null}. */
    @Nullable String otherPomName() {
        String name = String.valueOf(pom.getFileName());
        return DEFAULT_POM.equals(name) ? null : name;
    }

    /** Dieses Modul und alle Untermodule über alle Ebenen, Aggregator vor seinen Modulen. */
    @NotNull List<ReactorModule> withDescendants() {
        List<ReactorModule> out = new ArrayList<>();
        collect(this, out);
        return out;
    }

    private static void collect(ReactorModule module, List<ReactorModule> out) {
        out.add(module);
        for (ReactorModule m : module.modules) {
            collect(m, out);
        }
    }

    /** Modul mit dieser POM in diesem Baum, sonst {@code null}. */
    @Nullable ReactorModule find(@NotNull Path wanted) {
        if (pom.equals(wanted)) {
            return this;
        }
        for (ReactorModule m : modules) {
            ReactorModule found = m.find(wanted);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
