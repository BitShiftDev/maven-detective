package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.VerticalFlowLayout;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ExclusionPlanner;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectiveColors;
import io.github.bitshiftdev.mavendetective.idea.ui.Html;
import io.github.bitshiftdev.mavendetective.idea.ui.HtmlView;
import io.github.bitshiftdev.mavendetective.idea.ui.Locations;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.ScrollPaneConstants;
import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.event.ActionListener;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Inhalt des Dialogs „Ausschließen“: oben die direkten Dependencies, die das Artefakt mitbringen, zum An- und Abwählen,
 * darunter die Wirkung der Auswahl. Sucht und rechnet im Hintergrund; jede Änderung der Auswahl rechnet neu. Nur EDT.
 */
final class ExcludePanel implements Disposable {

    /**
     * Was ausgeschlossen werden soll.
     *
     * @param pom    POM des Moduls
     * @param ga     Artefakt als {@code groupId:artifactId}
     * @param direct direkte Dependency, unter der die gewählte Zeile steht; {@code null}, wenn sie das Artefakt als
     *               Ganzes meint
     */
    record Request(@NotNull Path pom, @NotNull String ga, @Nullable DepNode direct) {
    }

    private static final int WAYS_HEIGHT = 200;
    private static final int EFFECT_HEIGHT = 170;
    private static final int WIDTH = 640;
    /** Einzug unter das Häkchen. */
    private static final int INDENT = 28;

    private final Project project;
    private final Request request;
    /** Öffnet eine Stelle in einer POM; der Dialog schließt sich dafür. */
    private final Consumer<String> open;
    private final Runnable changed;
    private final DialogBackground background = new DialogBackground();
    private final JPanel root = new JPanel(new BorderLayout(0, JBUI.scale(8)));
    private final JPanel ways = new JPanel(new VerticalFlowLayout(VerticalFlowLayout.TOP, 0, JBUI.scale(2), true, false));
    private final JPanel notes = new JPanel(new VerticalFlowLayout(VerticalFlowLayout.TOP, 0, JBUI.scale(4), true, false));
    private final HtmlView effect;
    private final Map<ExclusionPlanner.Way, JBCheckBox> boxes = new LinkedHashMap<>();
    private final JPanel remaining = new JPanel(new BorderLayout());
    private @Nullable ExclusionSession session;
    private @Nullable SimulatedChange change;

    /**
     * @param open    bekommt {@code pfad:zeile}
     * @param changed meldet, dass sich {@link #change()} geändert hat
     */
    ExcludePanel(@NotNull Project project, @NotNull Request request, @NotNull Consumer<String> open, @NotNull Runnable changed) {
        this.project = project;
        this.request = request;
        this.open = open;
        this.changed = changed;
        Disposer.register(this, background);
        effect = new HtmlView(project);

        JBScrollPane scroll = new JBScrollPane(ways, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(JBUI.Borders.empty());
        scroll.setPreferredSize(JBUI.size(WIDTH, WAYS_HEIGHT));
        root.add(scroll, BorderLayout.CENTER);

        JPanel below = new JPanel(new VerticalFlowLayout(VerticalFlowLayout.TOP, 0, JBUI.scale(6), true, false));
        below.add(notes);
        below.add(remaining);
        JBLabel title = new JBLabel(MavenDetectiveBundle.message("exclude.effect"));
        title.setFont(JBFont.label().asBold());
        below.add(title);
        JComponent text = effect.component();
        text.setBorder(JBUI.Borders.customLine(JBUI.CurrentTheme.CustomFrameDecorations.separatorForeground()));
        text.setPreferredSize(JBUI.size(WIDTH, EFFECT_HEIGHT));
        below.add(text);
        below.add(secondary(MavenDetectiveBundle.message("exclude.runtime.hint")));
        root.add(below, BorderLayout.SOUTH);

        message(MavenDetectiveBundle.message("exclude.searching", request.ga()));
        effect.show(Html.esc(MavenDetectiveBundle.message("exclude.calculating")));
        background.run(c -> ExclusionSession.open(project, request.pom(), request.ga(), c), this::opened, this::failed);
    }

    @NotNull JComponent component() {
        return root;
    }

    /** Die Änderung zur heutigen Auswahl; {@code null}, solange gerechnet wird oder nichts zu ändern ist. */
    @Nullable SimulatedChange change() {
        return change;
    }

    boolean isRunning() {
        return background.isRunning();
    }

    /** Die Häkchen je Weg, in der Reihenfolge der Anzeige. */
    @NotNull Map<ExclusionPlanner.Way, JBCheckBox> boxes() {
        return boxes;
    }

    @Nullable JComponent preferredFocus() {
        for (JBCheckBox box : boxes.values()) {
            if (box.isEnabled()) {
                return box;
            }
        }
        return null;
    }

    private void opened(@Nullable ExclusionSession opened) {
        session = opened;
        if (opened == null) {
            message(MavenDetectiveBundle.message("exclude.unreadable"));
            effect.show("");
            return;
        }
        ExclusionPlanner.Plan plan = opened.plan();
        ways.removeAll();
        if (plan.getWays().isEmpty()) {
            message(MavenDetectiveBundle.message("exclude.no.way", plan.getArtifact(), opened.module().getArtifactId()));
        } else {
            ways.add(text(MavenDetectiveBundle.message("exclude.question", plan.getArtifact(), opened.module().getArtifactId()),
                    JBFont.label()));
            List<ExclusionPlanner.Way> selected = opened.preselected(request.direct());
            for (ExclusionPlanner.Way way : plan.getWays()) {
                addWay(way, selected.contains(way));
            }
        }
        addNotes(plan);
        refreshed();
        simulate();
    }

    private void addWay(ExclusionPlanner.Way way, boolean selected) {
        JBCheckBox box = new JBCheckBox(way.getPath().get(0), selected);
        box.setEnabled(way.getFix() != null);
        box.addActionListener(e -> simulate());
        boxes.put(way, box);
        ways.add(box);
        List<String> rest = way.getPath().subList(1, way.getPath().size());
        String path = MavenDetectiveBundle.message("exclude.way", String.join(" → ", rest));
        boolean elsewhere = session != null && !way.getPom().getFile().equals(session.module().getFile());
        indented(secondary(elsewhere
                ? MavenDetectiveBundle.message("exclude.way.elsewhere", path, PomDiffView.label(way.getPom().getFile())) : path));
        box.getAccessibleContext().setAccessibleDescription(path);
        if (way.getLatent() != null) {
            indented(secondary(way.getLatent()));
        }
        if (way.getBlocked() != null) {
            indented(secondary(way.getBlocked()));
            FixAction place = way.getOpen();
            if (place != null) {
                String location = Locations.of(place.param("file"), Integer.parseInt(place.param("line")));
                indented(new ActionLink(MavenDetectiveBundle.message("exclude.open"), (ActionListener) e -> open.accept(location)));
            }
        }
    }

    private void addNotes(ExclusionPlanner.Plan plan) {
        if (plan.getVariants().size() > 1) {
            notes.add(text(MavenDetectiveBundle.message("exclude.variants", plan.getArtifact(), String.join(", ", plan.getVariants())),
                    JBFont.label()));
        }
        if (plan.isDeclared()) {
            notes.add(text(MavenDetectiveBundle.message("exclude.declared", plan.getArtifact()), JBFont.label()));
        }
        if (!plan.getMissing().isEmpty() || plan.isTruncated()) {
            notes.add(text(MavenDetectiveBundle.message("exclude.incomplete"), JBFont.label()));
        }
    }

    /** Wirkung der heutigen Auswahl neu berechnen; eine noch laufende Rechnung verfällt. */
    private void simulate() {
        background.cancel();
        change = null;
        List<ExclusionPlanner.Way> selected = new ArrayList<>();
        List<String> open = new ArrayList<>();
        for (Map.Entry<ExclusionPlanner.Way, JBCheckBox> e : boxes.entrySet()) {
            if (e.getValue().isSelected()) {
                selected.add(e.getKey());
            } else {
                open.add(e.getKey().getLabel());
            }
        }
        remaining.removeAll();
        ExclusionSession current = session;
        if (current == null || selected.isEmpty()) {
            effect.show(Html.esc(preferredFocus() == null ? MavenDetectiveBundle.message("exclude.nothing.possible")
                    : MavenDetectiveBundle.message("exclude.nothing.selected")));
        } else {
            if (!open.isEmpty()) {
                remaining.add(text(MavenDetectiveBundle.message("exclude.remaining", current.plan().getArtifact(), String.join(", ", open)),
                        JBFont.label()));
            }
            effect.show(Html.esc(MavenDetectiveBundle.message("exclude.calculating")));
            background.run(c -> current.simulate(selected, c), this::simulated, this::failed);
        }
        refreshed();
        changed.run();
    }

    private void simulated(SimulatedChange result) {
        effect.show(EffectText.html(result.effect()));
        change = result.texts().isEmpty() ? null : result;
        changed.run();
    }

    private void failed(Throwable error) {
        String reason = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        effect.show(Html.error(Html.esc(MavenDetectiveBundle.message("exclude.failed", reason))));
        if (session == null) {
            ways.removeAll();
            refreshed();
        }
    }

    private void message(@Nls String text) {
        ways.removeAll();
        ways.add(text(text, JBFont.label()));
        refreshed();
    }

    private void refreshed() {
        root.revalidate();
        root.repaint();
    }

    private void indented(JComponent line) {
        line.setBorder(JBUI.Borders.emptyLeft(INDENT));
        ways.add(line);
    }

    private static JComponent text(@Nls String text, Font font) {
        return DiagnosisCard.text(text, font);
    }

    private static JComponent secondary(@Nls String text) {
        JComponent area = DiagnosisCard.text(text, JBFont.small());
        area.setForeground(DetectiveColors.SECONDARY);
        return area;
    }

    @Override
    public void dispose() {
    }
}
