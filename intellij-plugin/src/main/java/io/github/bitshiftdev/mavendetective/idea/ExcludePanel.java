package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.project.Project;
import com.intellij.ui.components.JBCheckBox;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ExclusionPlanner;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** „Ausschließen“: die direkten Dependencies, die das Artefakt mitbringen, zum An- und Abwählen. */
final class ExcludePanel extends ChangePanel<ExclusionPlanner.Plan> {

    private static final int HEIGHT = 200;

    private final @Nullable DepNode direct;
    private final Map<ExclusionPlanner.Way, JBCheckBox> boxes = new LinkedHashMap<>();
    /** Hinweis auf die Wege, die offen bleiben. */
    private final JPanel remaining = new JPanel(new BorderLayout());

    /**
     * @param direct direkte Dependency, unter der die gewählte Zeile steht; {@code null}, wenn sie das Artefakt als
     *               Ganzes meint
     */
    ExcludePanel(@NotNull Project project, @NotNull Target target, @Nullable DepNode direct, @NotNull Host host) {
        super(project, target, host, HEIGHT, MavenDetectiveBundle.message("exclude.runtime.hint"));
        this.direct = direct;
        start(MavenDetectiveBundle.message("exclude.searching", target.ga()));
    }

    @Override
    protected @NotNull ExclusionPlanner.Plan plan(@NotNull PomSession session, @NotNull Cancellation cancellation) {
        return new ExclusionPlanner(session.locator(), session.poms(), cancellation).plan(session.module(), target.ga());
    }

    @Override
    protected void show(@NotNull ExclusionPlanner.Plan plan, @NotNull PomSession session) {
        String module = session.module().getArtifactId();
        if (plan.getWays().isEmpty()) {
            choice(text(MavenDetectiveBundle.message("exclude.no.way", plan.getArtifact(), module)));
        } else {
            choice(text(MavenDetectiveBundle.message("exclude.question", plan.getArtifact(), module)));
            List<ExclusionPlanner.Way> selected = preselected(plan);
            for (ExclusionPlanner.Way way : plan.getWays()) {
                boolean elsewhere = !way.getPom().getFile().equals(session.module().getFile());
                addWay(way, selected.contains(way), elsewhere);
            }
        }
        addNotes(plan);
        note(remaining);
        selectionChanged();
    }

    /** Der Weg der gewählten Zeile, sonst alle, an denen sich etwas ändern lässt. */
    private List<ExclusionPlanner.Way> preselected(ExclusionPlanner.Plan plan) {
        List<ExclusionPlanner.Way> all = new ArrayList<>();
        for (ExclusionPlanner.Way way : plan.getWays()) {
            if (way.getFix() == null) {
                continue;
            }
            if (direct != null && way.startsAt(direct)) {
                return List.of(way);
            }
            all.add(way);
        }
        return all;
    }

    private void addWay(ExclusionPlanner.Way way, boolean selected, boolean elsewhere) {
        JBCheckBox box = new JBCheckBox(way.getPath().get(0), selected);
        box.setEnabled(way.getFix() != null);
        box.addActionListener(e -> selectionChanged());
        boxes.put(way, box);
        choice(box);
        String path = MavenDetectiveBundle.message("exclude.way", String.join(" → ", way.getPath().subList(1, way.getPath().size())));
        box.getAccessibleContext().setAccessibleDescription(path);
        detail(secondary(elsewhere
                ? MavenDetectiveBundle.message("exclude.way.elsewhere", path, PomDiffView.label(way.getPom().getFile())) : path));
        if (way.getLatent() != null) {
            detail(secondary(way.getLatent()));
        }
        if (way.getBlocked() != null) {
            blocked(way.getBlocked(), way.getOpen());
        }
    }

    private void addNotes(ExclusionPlanner.Plan plan) {
        if (plan.getVariants().size() > 1) {
            note(text(MavenDetectiveBundle.message("exclude.variants", plan.getArtifact(), String.join(", ", plan.getVariants()))));
        }
        if (plan.isDeclared()) {
            note(text(MavenDetectiveBundle.message("exclude.declared", plan.getArtifact())));
        }
        if (!plan.getMissing().isEmpty() || plan.isTruncated()) {
            note(text(MavenDetectiveBundle.message("exclude.incomplete")));
        }
    }

    private void selectionChanged() {
        List<FixAction> fixes = new ArrayList<>();
        List<String> open = new ArrayList<>();
        for (Map.Entry<ExclusionPlanner.Way, JBCheckBox> e : boxes.entrySet()) {
            if (e.getValue().isSelected()) {
                fixes.add(e.getKey().getFix());
            } else {
                open.add(e.getKey().getLabel());
            }
        }
        remaining.removeAll();
        if (fixes.isEmpty()) {
            nothing(preferredFocus() == null ? MavenDetectiveBundle.message("exclude.nothing.possible")
                    : MavenDetectiveBundle.message("exclude.nothing.selected"));
            return;
        }
        if (!open.isEmpty()) {
            remaining.add(text(MavenDetectiveBundle.message("exclude.remaining", target.ga(), String.join(", ", open))));
        }
        simulate(simulation -> simulation.apply(fixes));
    }

    /** Die Häkchen je Weg, in der Reihenfolge der Anzeige. */
    @NotNull Map<ExclusionPlanner.Way, JBCheckBox> boxes() {
        return boxes;
    }

    @Override
    @Nullable JComponent preferredFocus() {
        for (JBCheckBox box : boxes.values()) {
            if (box.isEnabled()) {
                return box;
            }
        }
        return null;
    }
}
