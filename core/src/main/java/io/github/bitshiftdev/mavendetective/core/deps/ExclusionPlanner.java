package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.Texts;
import io.github.bitshiftdev.mavendetective.core.deps.DependencyResolver.N;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.io.TextFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Plant, wie sich ein transitives Artifact aus einem Modul ausschließen lässt: je direkter Dependency, die es
 * mitbringt, eine {@code <exclusion>} an genau der Stelle, an der diese Dependency steht, auch in einem Parent des
 * Projekts. Liegt die Stelle in einem Profil oder außerhalb des Projekts, gibt es keine Änderung, sondern den Grund.
 * Schreibt nichts und geht nie ins Netz.
 */
public final class ExclusionPlanner {

    /** Ein Weg, auf dem das Artifact hereinkommt, und was sich dort tun lässt. */
    public static final class Way {
        private final DependencyWays.Way way;
        private final List<String> path = new ArrayList<String>();
        private FixAction fix;
        private FixAction open;
        private String blocked;

        private Way(DependencyWays.Way way) {
            this.way = way;
            for (N n : way.path) {
                path.add(n.groupId + ":" + n.artifactId + ":" + (n.version == null ? "?" : n.version));
            }
        }

        /** Die direkte Dependency als {@code groupId:artifactId}, bei Bedarf mit Classifier und Typ. */
        public String getLabel() {
            N d = way.direct;
            return d.groupId + ":" + d.artifactId + (d.classifier == null ? "" : ":" + d.classifier)
                    + ("jar".equals(d.type) ? "" : " (" + d.type + ")");
        }

        /** Weg von der direkten Dependency bis zum Artifact, beide eingeschlossen, als {@code g:a:v}. */
        public List<String> getPath() { return Collections.unmodifiableList(path); }

        /** POM, in der die direkte Dependency steht: das Modul oder einer seiner Parents. */
        public PomFile getPom() { return way.direct.declared.declaredIn; }

        /** Die Änderung; {@code null}, wenn hier nichts geändert werden kann. */
        public FixAction getFix() { return fix; }

        /** Warum hier nichts geändert werden kann; {@code null}, wenn es {@link #getFix()} gibt. */
        public String getBlocked() { return blocked; }

        /** Öffnet die Stelle; {@code null}, wenn es die Datei nicht gibt. */
        public FixAction getOpen() { return open; }

        /** Hinweis, warum der Weg heute nicht zählt, aber zurückkommen kann; {@code null}, wenn er heute gilt. */
        public String getLatent() {
            N o = way.overruled;
            return o == null ? null : Texts.t("exclude.latent", o.groupId + ":" + o.artifactId, o.version == null ? "?" : o.version);
        }

        /** Gehört {@code direct}, ein Kind des Moduls im Baum, zu diesem Weg? */
        public boolean startsAt(DepNode direct) {
            N d = way.direct;
            return d.groupId.equals(direct.getGroupId()) && d.artifactId.equals(direct.getArtifactId()) && d.type.equals(direct.getType())
                    && (d.classifier == null ? direct.getClassifier() == null || direct.getClassifier().isEmpty()
                    : d.classifier.equals(direct.getClassifier()));
        }
    }

    /** Alle Wege zu einem Artifact. */
    public static final class Plan {
        private final String ga;
        private final DependencyWays.Found found;
        private final List<Way> ways = new ArrayList<Way>();

        private Plan(String ga, DependencyWays.Found found) {
            this.ga = ga;
            this.found = found;
        }

        /** Das auszuschließende Artifact als {@code groupId:artifactId}. */
        public String getArtifact() { return ga; }
        /** In der Reihenfolge der Deklaration; leer, wenn das Artifact nicht transitiv hereinkommt. */
        public List<Way> getWays() { return Collections.unmodifiableList(ways); }
        /** Typ bzw. {@code typ:classifier} aller Varianten; eine Exclusion trifft sie alle. */
        public List<String> getVariants() { return new ArrayList<String>(found.variants); }
        /** Das Modul oder einer seiner Parents deklariert das Artifact auch selbst; daran ändert eine Exclusion nichts. */
        public boolean isDeclared() { return !found.declared.isEmpty(); }
        /** Was lokal fehlte; darunter kann es weitere Wege geben. */
        public List<String> getMissing() { return Collections.unmodifiableList(found.missing); }
        /** Die Suche wurde wegen ihrer Größe abgebrochen. */
        public boolean isTruncated() { return found.truncated; }
    }

    private final PomLocator locator;
    private final Set<Path> projectFiles = new HashSet<Path>();
    private final Cancellation cancel;

    /** @param poms POMs des Projekts; nur sie werden geändert */
    public ExclusionPlanner(PomLocator locator, Collection<PomFile> poms, Cancellation cancellation) {
        this.locator = locator;
        this.cancel = cancellation == null ? Cancellation.NONE : cancellation;
        for (PomFile p : poms) {
            projectFiles.add(p.getFile());
        }
    }

    /**
     * Alle Wege, auf denen {@code ga} in das Modul kommt.
     *
     * @param ga {@code groupId:artifactId}
     */
    public Plan plan(PomFile module, String ga) {
        if (ga.indexOf(':') <= 0) {
            throw new IllegalArgumentException(Texts.t("edit.exclusion.format", ga));
        }
        Plan plan = new Plan(ga, DependencyWays.find(locator, module, ga, cancel));
        for (DependencyWays.Way w : plan.found.ways) {
            Way way = new Way(w);
            decide(way, ga);
            plan.ways.add(way);
        }
        return plan;
    }

    private void decide(Way way, String ga) {
        PomFile pom = way.getPom();
        PomFile.Dep dep = way.way.direct.declared.dep;
        if (Files.isRegularFile(pom.getFile())) {
            way.open = FixAction.of(FixAction.OPEN_FILE, Texts.t("exclude.open", way.getLabel()),
                    "file", pom.getFile().toString(), "line", String.valueOf(dep.getLine()));
        }
        if (!projectFiles.contains(pom.getFile())) {
            way.blocked = Texts.t("exclude.blocked.outside", pom.gav());
            return;
        }
        if (dep.getProfile() != null) {
            way.blocked = Texts.t("exclude.blocked.profile", dep.getProfile(), pom.getArtifactId());
            return;
        }
        N d = way.way.direct;
        FixAction fix = FixAction.of(FixAction.ADD_EXCLUSION, Texts.t("dup.fix.exclusion", ga, way.getLabel()),
                "file", pom.getFile().toString(), "artifact", d.groupId + ":" + d.artifactId, "exclusion", ga,
                "type", d.type, "classifier", d.classifier);
        try {
            PomEditor.forFix(TextFile.read(pom.getFile()).getText(), fix);
            way.fix = fix;
        } catch (IOException e) {
            way.blocked = Texts.t("upgrade.unreadable", pom.getFile(), e.getMessage());
        } catch (IllegalArgumentException e) {
            way.blocked = e.getMessage();
        }
    }
}
