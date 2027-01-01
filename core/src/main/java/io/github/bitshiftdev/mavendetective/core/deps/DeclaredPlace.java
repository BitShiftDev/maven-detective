package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.Texts;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.io.TextFile;
import io.github.bitshiftdev.mavendetective.core.pom.EffectiveModel;
import io.github.bitshiftdev.mavendetective.core.pom.EffectiveModel.Declared;
import io.github.bitshiftdev.mavendetective.core.pom.EffectiveModel.Managed;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Die Stelle, an der eine direkte Dependency eines Moduls steht, und was sich dort ändern lässt: nichts, wenn sie in
 * einem Profil oder außerhalb des Projekts liegt. Schreibt nichts.
 */
public final class DeclaredPlace {

    private final Declared declared;
    private final String label;
    private final FixAction open;
    private final List<FixAction> fixes = new ArrayList<FixAction>();
    private String blocked;
    private boolean managed;

    /** @param projectFiles POMs des Projekts; nur sie werden geändert */
    DeclaredPlace(Declared declared, Set<Path> projectFiles) {
        this.declared = declared;
        PomFile.Dep dep = declared.dep;
        String classifier = dep.getClassifier();
        label = dep.ga() + (classifier == null || classifier.isEmpty() ? "" : ":" + classifier)
                + ("jar".equals(dep.getType()) ? "" : " (" + dep.getType() + ")");
        PomFile pom = declared.declaredIn;
        open = !Files.isRegularFile(pom.getFile()) ? null : FixAction.of(FixAction.OPEN_FILE, Texts.t("exclude.open", label),
                "file", pom.getFile().toString(), "line", String.valueOf(dep.getLine()));
        if (!projectFiles.contains(pom.getFile())) {
            blocked = Texts.t("exclude.blocked.outside", pom.gav());
        } else if (dep.getProfile() != null) {
            blocked = Texts.t("exclude.blocked.profile", dep.getProfile(), pom.getArtifactId());
        }
    }

    /**
     * Die Stelle, an der das Modul {@code dependency} deklariert, mit der Änderung, die sie entfernt.
     *
     * @param dependency   direkte Dependency aus dem Baum; Typ und Classifier müssen passen
     * @param projectFiles POMs des Projekts
     * @return {@code null}, wenn in den POMs keine solche Deklaration steht
     */
    public static DeclaredPlace removal(EffectiveModel model, DepNode dependency, Set<Path> projectFiles) {
        for (Declared d : model.getDependencies().values()) {
            if (!matches(d.dep, dependency)) {
                continue;
            }
            DeclaredPlace place = new DeclaredPlace(d, projectFiles);
            // Steht dieselbe Dependency doppelt in der POM, bliebe sonst die andere zurück
            List<FixAction> all = new ArrayList<FixAction>();
            for (PomFile.Dep same : d.declaredIn.getDependencies()) {
                if (same.getProfile() == null && matches(same, dependency)) {
                    all.add(place.removal());
                }
            }
            place.allow(all.isEmpty() ? Collections.singletonList(place.removal()) : all);
            Managed entry = model.managed(d.dep);
            place.managed = entry != null && projectFiles.contains(entry.declaredIn.getFile());
            return place;
        }
        return null;
    }

    private FixAction removal() {
        return fix(FixAction.REMOVE_DEPENDENCY, Texts.t("remove.fix", label), null);
    }

    private static boolean matches(PomFile.Dep dep, DepNode node) {
        String a = dep.getClassifier() == null ? "" : dep.getClassifier();
        String b = node.getClassifier() == null ? "" : node.getClassifier();
        return dep.ga().equals(node.ga()) && dep.getType().equals(node.getType() == null ? "jar" : node.getType()) && a.equals(b);
    }

    /** Eine Änderung an genau diesem Eintrag. */
    FixAction fix(String type, String text, String exclusion) {
        PomFile.Dep dep = declared.dep;
        String classifier = dep.getClassifier();
        return FixAction.of(type, text, "file", declared.declaredIn.getFile().toString(), "artifact", dep.ga(), "exclusion", exclusion,
                "type", dep.getType(), "classifier", classifier == null || classifier.isEmpty() ? null : classifier);
    }

    /** Übernimmt {@code wanted}, wenn die Stelle änderbar ist und sich alles der Reihe nach anwenden lässt. */
    void allow(List<FixAction> wanted) {
        if (blocked != null) {
            return;
        }
        Path file = declared.declaredIn.getFile();
        try {
            String xml = TextFile.read(file).getText();
            for (FixAction fix : wanted) {
                xml = PomEditor.forFix(xml, fix).apply(xml);
            }
            fixes.addAll(wanted);
        } catch (IOException e) {
            blocked = Texts.t("upgrade.unreadable", file, e.getMessage());
        } catch (IllegalArgumentException e) {
            blocked = e.getMessage();
        }
    }

    /** Die Dependency als {@code groupId:artifactId}, bei Bedarf mit Classifier und Typ. */
    public String getLabel() { return label; }
    /** POM, in der sie steht: das Modul oder einer seiner Parents. */
    public PomFile getPom() { return declared.declaredIn; }
    /** Zeile von {@code <dependency>}. */
    public int getLine() { return declared.dep.getLine(); }
    /** Die Änderungen, in dieser Reihenfolge; leer, wenn hier nichts geändert werden kann. */
    public List<FixAction> getFixes() { return Collections.unmodifiableList(fixes); }
    /** Warum hier nichts geändert werden kann, sonst {@code null}. */
    public String getBlocked() { return blocked; }
    /** Öffnet die Stelle; {@code null}, wenn es die Datei nicht gibt. */
    public FixAction getOpen() { return open; }
    /** Das Projekt hat für sie auch einen Eintrag im {@code dependencyManagement}; Entfernen lässt ihn stehen. */
    public boolean isManaged() { return managed; }
}
