package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.VerticalFlowLayout;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.PlanProblem;
import io.github.bitshiftdev.mavendetective.core.deps.PomSimulation;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectiveColors;
import io.github.bitshiftdev.mavendetective.idea.ui.FocusHandover;
import io.github.bitshiftdev.mavendetective.idea.ui.Html;
import io.github.bitshiftdev.mavendetective.idea.ui.HtmlView;
import io.github.bitshiftdev.mavendetective.idea.ui.Locations;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.event.ActionListener;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Inhalt eines Dialogs, der eine Dependency eines Moduls ändert: oben, was sich wählen lässt, darunter die Wirkung der
 * heutigen Wahl. Plant und rechnet im Hintergrund; eine neue Wahl verwirft die laufende Rechnung. Nur EDT, außer
 * {@link #plan}.
 *
 * @param <P> was der Dialog anbietet, im Hintergrund ermittelt
 */
abstract class ChangePanel<P> implements Disposable {

    /** Der Dialog um den Inhalt herum. */
    interface Host {

        /** Öffnet {@code pfad:zeile}; der Dialog schließt sich dafür. */
        void open(@NotNull String location);

        /** {@link #change()} hat sich geändert. */
        void changed();

        /** Knopf, der den Fokus bekommt, wenn es im Inhalt nichts zu wählen gibt; {@code null}, wenn der Dialog zu ist. */
        @Nullable JComponent button();
    }

    /**
     * Worum es geht.
     *
     * @param pom POM des Moduls
     * @param ga  Artefakt als {@code groupId:artifactId}
     */
    record Target(@NotNull Path pom, @NotNull String ga) {

        @NotNull String groupId() {
            return ga.substring(0, ga.indexOf(':'));
        }

        @NotNull String artifactId() {
            return ga.substring(ga.indexOf(':') + 1);
        }
    }

    private static final int WIDTH = 640;
    private static final int EFFECT_HEIGHT = 190;
    /** Die Auswahl ist so hoch wie ihr Inhalt; mehr Platz bekommt die Wirkung. */
    protected static final int FIT_CONTENT = 0;
    /** Einzug unter ein Häkchen. */
    private static final int INDENT = 28;

    protected final Target target;
    private final Project project;
    private final Host host;
    private final DialogBackground background = new DialogBackground();
    private final JPanel root = new JPanel(new BorderLayout(0, JBUI.scale(8)));
    private final JPanel choices = new JPanel(new VerticalFlowLayout(VerticalFlowLayout.TOP, 0, JBUI.scale(2), true, false));
    private final JPanel notes = new JPanel(new VerticalFlowLayout(VerticalFlowLayout.TOP, 0, JBUI.scale(4), true, false));
    private final HtmlView effect;
    private final FocusHandover focus = new FocusHandover(root, this::focusTarget);
    private @Nullable PomSession session;
    private @Nullable SimulatedChange change;

    /**
     * @param height Höhe für die Auswahl, was nicht hineinpasst, lässt sich scrollen; oder {@link #FIT_CONTENT}
     * @param hint   was die Wirkung nicht weiß
     */
    protected ChangePanel(@NotNull Project project, @NotNull Target target, @NotNull Host host, int height, @Nls @NotNull String hint) {
        this.project = project;
        this.target = target;
        this.host = host;
        Disposer.register(this, background);
        effect = new HtmlView(project);

        JPanel heading = new JPanel(new VerticalFlowLayout(VerticalFlowLayout.TOP, 0, JBUI.scale(6), true, false));
        heading.add(notes);
        JBLabel title = new JBLabel(MavenDetectiveBundle.message("change.effect"));
        title.setFont(JBFont.label().asBold());
        heading.add(title);
        JComponent text = effect.component();
        text.setBorder(JBUI.Borders.customLine(JBUI.CurrentTheme.CustomFrameDecorations.separatorForeground()));
        text.setPreferredSize(JBUI.size(WIDTH, EFFECT_HEIGHT));

        JPanel below = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        below.add(heading, BorderLayout.NORTH);
        below.add(text, BorderLayout.CENTER);
        below.add(secondary(hint), BorderLayout.SOUTH);
        if (height == FIT_CONTENT) {
            root.add(choices, BorderLayout.NORTH);
            root.add(below, BorderLayout.CENTER);
        } else {
            JBScrollPane scroll = new JBScrollPane(choices, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                    ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            scroll.setBorder(JBUI.Borders.empty());
            scroll.setPreferredSize(JBUI.size(WIDTH, height));
            root.add(scroll, BorderLayout.CENTER);
            root.add(below, BorderLayout.SOUTH);
        }
    }

    /** Ermittelt im Hintergrund, was der Dialog anbietet. */
    protected abstract @NotNull P plan(@NotNull PomSession session, @NotNull Cancellation cancellation);

    /** Zeigt {@code plan} an und rechnet die erste Wirkung aus. */
    protected abstract void show(@NotNull P plan, @NotNull PomSession session);

    /** Womit der Nutzer wählt; {@code null}, wenn es nichts zu wählen gibt. */
    abstract @Nullable JComponent preferredFocus();

    /** Liest die POMs und zeigt danach das Angebot; einmal am Ende des Konstruktors aufrufen. */
    protected final void start(@Nls @NotNull String searching) {
        choice(text(searching));
        say(MavenDetectiveBundle.message("change.calculating"));
        record Opened<P>(PomSession session, P plan) {
        }
        background.run(c -> {
            PomSession opened = PomSession.open(project, target.pom(), c);
            return opened == null ? null : new Opened<>(opened, plan(opened, c));
        }, opened -> {
            choices.removeAll();
            if (opened == null) {
                choice(text(MavenDetectiveBundle.message("change.unreadable")));
                say("");
                focus.ready();
                return;
            }
            session = opened.session();
            show(opened.plan(), opened.session());
            if (preferredFocus() != null || !background.isRunning()) {
                focus.ready();
            }
        }, this::failed);
    }

    private @Nullable JComponent focusTarget() {
        JComponent preferred = preferredFocus();
        // Ohne lesbare POM gibt es auch das Feld nicht, mit dem sonst gewählt wird
        return preferred == null || !SwingUtilities.isDescendingFrom(preferred, root) ? host.button() : preferred;
    }

    /**
     * Wer den Fokus bekommt, wenn der Dialog sich öffnet; solange noch gelesen wird, der Inhalt als Platzhalter.
     * {@code null}, wenn der Dialog zu ist.
     */
    final @Nullable JComponent initialFocus() {
        return focus.initial();
    }

    @NotNull JComponent component() {
        return root;
    }

    /** Die Änderung zur heutigen Wahl; {@code null}, solange gerechnet wird oder nichts zu ändern ist. */
    final @Nullable SimulatedChange change() {
        return change;
    }

    boolean isRunning() {
        return background.isRunning();
    }

    /** Rechnet die Wirkung von {@code work} aus. */
    protected final void simulate(@NotNull Function<PomSimulation, PomSimulation.Result> work) {
        PomSession current = session;
        if (current == null) {
            return;
        }
        nothing(MavenDetectiveBundle.message("change.calculating"));
        background.run(c -> current.change(work.apply(current.simulation(c)), target.ga()), result -> {
            boolean impossible = result.texts().isEmpty() && !result.blocked().isEmpty();
            effect.show(impossible ? Html.esc(MavenDetectiveBundle.message("remove.impossible")) : EffectText.html(result.effect()));
            change = result.texts().isEmpty() ? null : result;
            showBlocked(result.blocked());
            host.changed();
            focus.ready();
        }, this::failed);
    }

    /** Die heutige Wahl ist ausgerechnet; {@code blocked} sind die Stellen, an denen sie scheitert, meist keine. */
    protected void showBlocked(@NotNull List<PlanProblem> blocked) {
    }

    /** Die POMs; erst vorhanden, wenn {@link #show} aufgerufen wird. */
    protected final @NotNull PomSession session() {
        return Objects.requireNonNull(session);
    }

    /** Zur heutigen Wahl gibt es keine Änderung; {@code text} sagt, warum. */
    protected final void nothing(@Nls @NotNull String text) {
        background.cancel();
        change = null;
        say(text);
        refreshed();
        host.changed();
    }

    private void say(@Nls String text) {
        effect.show(Html.esc(text));
    }

    private void failed(Throwable error) {
        String reason = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        effect.show(Html.error(Html.esc(MavenDetectiveBundle.message("change.failed", reason))));
        if (session == null) {
            choices.removeAll();
            refreshed();
        }
        focus.ready();
    }

    protected final void choice(@NotNull JComponent line) {
        choices.add(line);
        refreshed();
    }

    /** Eine Zeile, die zu der darüber gehört. */
    protected final void detail(@NotNull JComponent line) {
        line.setBorder(JBUI.Borders.emptyLeft(INDENT));
        choice(line);
    }

    protected final void note(@NotNull JComponent line) {
        notes.add(line);
        refreshed();
    }

    /** Warum sich eine Stelle nicht ändern lässt, mit Link dorthin, wenn es die Datei gibt. */
    protected final void blocked(@Nls @NotNull String reason, @Nullable FixAction open) {
        for (JComponent line : blockedLines(reason, open)) {
            detail(line);
        }
    }

    /** Die Zeilen von {@link #blocked}. */
    protected final @NotNull List<JComponent> blockedLines(@Nls @NotNull String reason, @Nullable FixAction open) {
        if (open == null) {
            return List.of(secondary(reason));
        }
        String location = Locations.of(open.param("file"), Integer.parseInt(open.param("line")));
        return List.of(secondary(reason),
                new ActionLink(MavenDetectiveBundle.message("change.open"), (ActionListener) e -> host.open(location)));
    }

    private void refreshed() {
        root.revalidate();
        root.repaint();
    }

    protected static @NotNull JComponent text(@Nls @NotNull String text) {
        return explanation(text, JBFont.label());
    }

    protected static @NotNull JComponent secondary(@Nls @NotNull String text) {
        JComponent area = explanation(text, JBFont.small());
        area.setForeground(DetectiveColors.SECONDARY);
        return area;
    }

    /** Text, der nur erklärt: Tab hält dort nicht. */
    static @NotNull JComponent explanation(@Nls @NotNull String text, @NotNull Font font) {
        JComponent area = DiagnosisCard.text(text, font);
        area.setFocusable(false);
        return area;
    }

    @Override
    public void dispose() {
        focus.close();
    }
}
