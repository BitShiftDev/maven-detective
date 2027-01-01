package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.VerticalFlowLayout;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.SimpleListCellRenderer;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.PlanProblem;
import io.github.bitshiftdev.mavendetective.core.deps.PomSimulation;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** „Version festlegen“: die verlangten Versionen zur Auswahl, jede andere zum Eintippen. */
final class VersionPanel extends ChangePanel<VersionPanel.Versions> {

    /**
     * Was heute gilt und verlangt wird.
     *
     * @param current   {@code null}, wenn das Artefakt in den POMs nicht vorkommt
     * @param requested Version → wer sie verlangt ({@code g:a:v}; leer: das Modul selbst), die höchste zuerst
     */
    record Versions(@Nullable String current, @NotNull Map<String, List<String>> requested) {
    }

    private static final int COMBO_WIDTH = 380;
    /** So viele nennt ein Eintrag der Auswahl, danach nur noch die Zahl. */
    private static final int MAX_REQUESTERS = 2;
    /** Erst rechnen, wenn das Tippen kurz ruht. */
    private static final int DELAY_MS = 300;
    /** Eine feste Version: keine Property, kein Bereich, kein Markup. */
    private static final Pattern FIXED_VERSION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+\\-]*");

    private final ComboBox<String> versions = new VersionBox();
    /** Warum und wo die gewählte Version nicht festgelegt werden kann; meist leer. */
    private final JPanel obstacles = new JPanel(new VerticalFlowLayout(VerticalFlowLayout.TOP, 0, JBUI.scale(2), true, false));
    private final Timer delay = new Timer(DELAY_MS, e -> versionChanged());
    /** Getippt, aber noch nicht gerechnet; der Timer selbst gilt schon vor seinem Ereignis als abgelaufen. */
    private boolean typing;
    private @Nullable Versions offered;

    /**
     * Das Feld hat immer dieselbe Breite, seine Liste die des längsten Eintrags. Eine gesetzte Breite
     * ({@code setPreferredSize}) gälte auch für die Liste und schnitte die Einträge ab.
     */
    private static final class VersionBox extends ComboBox<String> {
        @Override
        public Dimension getPreferredSize() {
            return new Dimension(JBUI.scale(COMBO_WIDTH), super.getPreferredSize().height);
        }
    }

    VersionPanel(@NotNull Project project, @NotNull Target target, @NotNull Host host) {
        super(project, target, host, FIT_CONTENT, MavenDetectiveBundle.message("version.runtime.hint"));
        delay.setRepeats(false);
        start(MavenDetectiveBundle.message("version.searching", target.ga()));
    }

    @Override
    protected @NotNull Versions plan(@NotNull PomSession session, @NotNull Cancellation cancellation) {
        PomSimulation simulation = session.simulation(cancellation);
        return new Versions(simulation.currentVersion(session.module(), target.groupId(), target.artifactId()),
                simulation.requestedVersions(session.module(), target.groupId(), target.artifactId()));
    }

    @Override
    protected void show(@NotNull Versions plan, @NotNull PomSession session) {
        offered = plan;
        for (String version : plan.requested().keySet()) {
            versions.addItem(version);
        }
        versions.setEditable(true);
        versions.setRenderer(SimpleListCellRenderer.create("", this::describe));
        versions.getAccessibleContext().setAccessibleName(MavenDetectiveBundle.message("version.label"));
        JBLabel label = new JBLabel(MavenDetectiveBundle.message("version.label"));
        label.setLabelFor(versions);
        JPanel row = new JPanel(new BorderLayout(JBUI.scale(8), 0));
        row.add(label, BorderLayout.WEST);
        JPanel field = new JPanel(new BorderLayout());
        field.add(versions, BorderLayout.WEST);
        row.add(field, BorderLayout.CENTER);

        String module = session.module().getArtifactId();
        choice(text(plan.current() == null ? MavenDetectiveBundle.message("version.unknown", target.ga(), module)
                : MavenDetectiveBundle.message("version.current", target.ga(), module, plan.current())));
        choice(row);
        obstacles.setVisible(false);
        choice(obstacles);
        editor().getDocument().addDocumentListener(new DocumentAdapter() {
            @Override
            protected void textChanged(@NotNull DocumentEvent e) {
                nothing(MavenDetectiveBundle.message("change.calculating"));   // die Wirkung davor gilt nicht mehr
                showBlocked(List.of());
                typing = true;
                delay.restart();
            }
        });
        versionChanged();
    }

    private String describe(String version) {
        List<String> by = offered == null ? null : offered.requested().get(version);
        if (by == null) {
            return version;
        }
        if (by.isEmpty()) {
            return MavenDetectiveBundle.message("version.option.module", version);
        }
        String names = String.join(", ", by.subList(0, Math.min(MAX_REQUESTERS, by.size())));
        int more = by.size() - MAX_REQUESTERS;
        return more <= 0 ? MavenDetectiveBundle.message("version.option", version, names)
                : MavenDetectiveBundle.message("version.option.more", version, names, more);
    }

    private void versionChanged() {
        delay.stop();
        typing = false;
        showBlocked(List.of());
        String version = editor().getText().trim();
        if (!FIXED_VERSION.matcher(version).matches()) {
            nothing(MavenDetectiveBundle.message("version.invalid"));
        } else if (offered != null && version.equals(offered.current())) {
            nothing(MavenDetectiveBundle.message("version.already", version));
        } else {
            PomSession session = session();
            UpgradeSimulator.Request request = UpgradeSimulator.Request.artifact(target.groupId(), target.artifactId(), version);
            simulate(simulation -> simulation.setVersion(session.module(), request));
        }
    }

    @Override
    protected void showBlocked(@NotNull List<PlanProblem> blocked) {
        obstacles.removeAll();
        for (PlanProblem problem : blocked) {
            for (JComponent line : blockedLines(problem.getReason(), problem.getOpen())) {
                obstacles.add(line);
            }
        }
        obstacles.setVisible(!blocked.isEmpty());
        obstacles.revalidate();
    }

    private JTextComponent editor() {
        return (JTextComponent) versions.getEditor().getEditorComponent();
    }

    @NotNull ComboBox<String> versions() {
        return versions;
    }

    @Override
    boolean isRunning() {
        return typing || super.isRunning();
    }

    @Override
    @NotNull JComponent preferredFocus() {
        return editor();
    }

    @Override
    public void dispose() {
        delay.stop();
        super.dispose();
    }
}
