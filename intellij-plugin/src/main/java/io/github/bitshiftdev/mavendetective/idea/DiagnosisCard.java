package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.icons.AllIcons;
import com.intellij.ide.DataManager;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.ui.popup.ListPopup;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorFontType;
import com.intellij.ui.JBColor;
import com.intellij.ui.RoundedLineBorder;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.components.panels.VerticalLayout;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.NamedColorUtil;
import com.intellij.util.ui.WrapLayout;
import io.github.bitshiftdev.mavendetective.core.Secrets;
import io.github.bitshiftdev.mavendetective.core.diagnosis.Confidence;
import io.github.bitshiftdev.mavendetective.core.diagnosis.Diagnosis;
import io.github.bitshiftdev.mavendetective.core.diagnosis.Evidence;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.env.SetupComparison;
import io.github.bitshiftdev.mavendetective.core.snapshot.Change;
import io.github.bitshiftdev.mavendetective.core.snapshot.SnapshotDiff;
import io.github.bitshiftdev.mavendetective.idea.ui.Badge;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectiveColors;
import io.github.bitshiftdev.mavendetective.idea.ui.FixBar;
import io.github.bitshiftdev.mavendetective.idea.ui.Locations;
import io.github.bitshiftdev.mavendetective.idea.ui.Mascot;
import io.github.bitshiftdev.mavendetective.idea.ui.Section;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.border.EmptyBorder;
import javax.swing.text.DefaultCaret;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.event.ActionListener;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Die Diagnose-Karte aus Swing-Komponenten: Kopf mit Nummer, Kategorie, Sicherheit als Badge und
 * Zeitpunkt; die Ursache in einem Satz; ein primärer Fix als Standardknopf, weitere im Menü, nicht
 * automatisch ausführbare als Anleitung; Belege, Änderungen seit grün, IDE-Vergleich und weitere
 * Treffer aufklappbar; unten „Bericht kopieren · Falsch erkannt?“.
 *
 * <p>Die Karte wird bei jedem Wechsel neu aufgebaut; welche Abschnitte aufgeklappt sind, merkt sie
 * sich über Läufe hinweg.
 */
final class DiagnosisCard {

    /** Was die Karte nach außen auslöst (Panel). */
    interface Host {
        void runFix(@NotNull FixAction fix, @NotNull BuildDoctorService.Result result);

        void showSetup();

        void copyReport();

        void reportMisdiagnosis(@NotNull BuildDoctorService.Result result);

        /** Log des Laufs im Log-Navigator, beim ersten Fehler. */
        void showLog(@NotNull BuildDoctorService.Result result);
    }

    static final String SECTION_EVIDENCE = "evidence";
    static final String SECTION_CHANGES = "changes";
    static final String SECTION_SETUP = "setup";
    static final String SECTION_MORE = "more";
    /** Client-Property der roten Karte: Komponente mit der Ursache (Anker für „Erste Schritte“). */
    static final String CAUSE = "MavenDetective.cause";
    private static final int MAX_CHANGES = 30;
    private static final int TAIL_LINES = 15;

    private final Project project;
    private final Host host;
    private final Map<String, Boolean> expanded = new HashMap<>(Map.of(
            SECTION_EVIDENCE, false, SECTION_CHANGES, true, SECTION_SETUP, false, SECTION_MORE, false));

    DiagnosisCard(@NotNull Project project, @NotNull Host host) {
        this.project = project;
        this.host = host;
    }

    // ---- Karten ---------------------------------------------------------------------------------

    /** Karte für einen roten Lauf bzw. Log aus der Zwischenablage; {@code index} = gezeigte Diagnose. */
    @NotNull JComponent red(@NotNull BuildDoctorService.Run run, int index, @NotNull java.util.function.IntConsumer select) {
        BuildDoctorService.Result result = run.result();
        if (result == null || result.diagnoses().isEmpty()) {
            return unknown(run);
        }
        Diagnosis d = result.diagnoses().get(Math.min(index, result.diagnoses().size() - 1));
        JPanel card = frame();
        card.add(header(AllIcons.General.Error, headline(d), badge(d.getConfidence()), run));
        JComponent cause = text(d.getCause(), JBFont.label().biggerOn(1));
        card.add(cause);
        card.putClientProperty(CAUSE, cause);
        accessible(card, MavenDetectiveBundle.message("card.accessible.red", headline(d), confidence(d.getConfidence())), d.getCause());
        JComponent fixes = fixes(d, result);
        if (fixes != null) {
            card.add(fixes);
        }
        JComponent manual = manualFixes(d);
        if (manual != null) {
            card.add(manual);
        }
        if (!d.getEvidence().isEmpty()) {
            card.add(section(SECTION_EVIDENCE, MavenDetectiveBundle.message("card.evidence", d.getEvidence().size()), evidence(d)));
        }
        SnapshotDiff changes = result.changes();
        if (changes != null) {
            card.add(section(SECTION_CHANGES, MavenDetectiveBundle.message("card.changes",
                    OverviewPanel.formatCreatedAt(changes.getGreen().getCreatedAt())), changes(changes)));
        }
        SetupComparison setup = result.setup();
        if (setup != null && !setup.getDifferences().isEmpty()) {
            card.add(section(SECTION_SETUP, MavenDetectiveBundle.message("card.setup", setup.getDifferences().size()), setup(setup)));
        }
        if (result.diagnoses().size() > 1) {
            card.add(section(SECTION_MORE, MavenDetectiveBundle.message("card.more", result.diagnoses().size() - 1),
                    more(result.diagnoses(), d, select)));
        }
        card.add(footer(result, true));
        return card;
    }

    /** Gescheitert, aber keine Fehlerzeile von Maven: letzte Zeilen zeigen, als Testfall melden lassen. */
    private @NotNull JComponent unknown(@NotNull BuildDoctorService.Run run) {
        JPanel card = frame();
        card.add(header(AllIcons.General.Warning, MavenDetectiveBundle.message("card.unknown.title"), null, run));
        accessible(card, MavenDetectiveBundle.message("card.unknown.title"), MavenDetectiveBundle.message("card.unknown.text"));
        card.add(withMascot(text(MavenDetectiveBundle.message("card.unknown.text"), JBFont.label()), Mascot.SAD));
        card.add(code(Secrets.mask(tail(run.result() == null ? null : run.result().rawLog(), TAIL_LINES))));
        if (run.result() != null) {
            card.add(footer(run.result(), false));
        }
        return card;
    }

    /** Grüner Lauf: kurze Bestätigung, er ist die neue Referenz. */
    @NotNull JComponent green(@NotNull BuildDoctorService.Run run) {
        JPanel card = frame();
        card.add(header(AllIcons.General.InspectionsOK, MavenDetectiveBundle.message("card.green.title"),
                new Badge(MavenDetectiveBundle.message("card.green.badge"), DetectiveColors.SUCCESS_BACKGROUND), run));
        card.add(withMascot(text(MavenDetectiveBundle.message("card.green.text"), JBFont.label()), Mascot.HAPPY));
        accessible(card, MavenDetectiveBundle.message("card.green.title"), MavenDetectiveBundle.message("card.green.text"));
        return card;
    }

    // ---- Bausteine ------------------------------------------------------------------------------

    /** Screenreader: Name (Art, Sicherheit) und Beschreibung (Ursache) der ganzen Karte. */
    private static void accessible(JComponent card, @Nls String name, @Nls String description) {
        card.getAccessibleContext().setAccessibleName(name);
        card.getAccessibleContext().setAccessibleDescription(description);
    }

    /** Pom rechts neben dem Text; ausgeblendet nur der Text. */
    private static JComponent withMascot(JComponent text, Mascot pose) {
        Icon icon = pose.visibleIcon();
        if (icon == null) {
            return text;
        }
        JPanel row = new JPanel(new BorderLayout(JBUI.scale(12), 0));
        row.setOpaque(false);
        row.add(text, BorderLayout.CENTER);
        row.add(new JBLabel(icon), BorderLayout.EAST);
        return row;
    }

    private static JPanel frame() {
        JPanel card = new JPanel(new VerticalLayout(JBUI.scale(10)));
        card.setBorder(JBUI.Borders.compound(new RoundedLineBorder(JBColor.border(), JBUI.scale(10)), JBUI.Borders.empty(12, 14)));
        return card;
    }

    /**
     * Kopf: Icon und Titel (bricht um, wird nie abgeschnitten), darunter Sicherheit, Zeitpunkt und Dauer, darunter
     * der Befehl des Laufs – auch im schmalen Tool-Window vollständig lesbar.
     */
    private static JComponent header(Icon icon, @Nls String title, @Nullable JComponent badge, BuildDoctorService.Run run) {
        Font font = JBFont.h3().asBold();
        JBTextArea text = text(title, font);
        JBLabel iconLabel = new JBLabel(icon);
        // Icon mittig zur ersten Textzeile
        int lineHeight = text.getFontMetrics(font).getHeight();
        iconLabel.setBorder(JBUI.Borders.emptyTop(Math.max(0, (lineHeight - icon.getIconHeight()) / 2)));
        JPanel iconBox = new JPanel(new BorderLayout());
        iconBox.setOpaque(false);
        iconBox.add(iconLabel, BorderLayout.NORTH);
        JPanel titleRow = new JPanel(new BorderLayout(JBUI.scale(8), 0));
        titleRow.setOpaque(false);
        titleRow.add(iconBox, BorderLayout.WEST);
        titleRow.add(text, BorderLayout.CENTER);

        JBLabel at = new JBLabel(when(run));
        at.setForeground(NamedColorUtil.getInactiveTextColor());
        // FlowLayout setzt hgap auch vor das erste Element: zusammen bündig mit dem Titeltext
        JPanel meta = new JPanel(new WrapLayout(FlowLayout.LEFT, JBUI.scale(8), 0));
        meta.setOpaque(false);
        meta.setBorder(new EmptyBorder(0, icon.getIconWidth(), 0, 0));
        if (badge != null) {
            meta.add(badge);
        }
        meta.add(at);

        JPanel header = new JPanel(new VerticalLayout(JBUI.scale(4)));
        header.setOpaque(false);
        header.add(titleRow);
        header.add(meta);
        if (run.command() != null) {
            JBTextArea command = text(run.command(), EditorColorsManager.getInstance().getGlobalScheme().getFont(EditorFontType.PLAIN));
            command.setForeground(NamedColorUtil.getInactiveTextColor());
            command.setBorder(new EmptyBorder(0, icon.getIconWidth() + JBUI.scale(8), 0, 0));
            command.getAccessibleContext().setAccessibleName(MavenDetectiveBundle.message("card.command"));
            header.add(command);
        }
        return header;
    }

    static @Nls @NotNull String headline(@NotNull Diagnosis d) {
        return (d.getNumber() > 0 ? "#" + d.getNumber() + " " : "") + d.getCategory();
    }

    static @Nls @NotNull String confidence(@NotNull Confidence c) {
        return MavenDetectiveBundle.message(c == Confidence.CERTAIN ? "confidence.certain" : "confidence.likely");
    }

    private static Badge badge(Confidence c) {
        return new Badge(confidence(c), c == Confidence.CERTAIN ? DetectiveColors.SUCCESS_BACKGROUND : DetectiveColors.WARNING_BACKGROUND);
    }

    /** „verify · 14:02 · 1 min 23 s“; Zwischenablage statt Name, Dauer nur, wenn bekannt. */
    static @Nls String when(BuildDoctorService.Run run) {
        String time = OverviewPanel.time(run.at());
        String when = run.fromClipboard() ? MavenDetectiveBundle.message("card.from.clipboard", time)
                : run.name() == null ? time : run.name() + " · " + time;
        String duration = RunDurations.format(run.duration());
        return duration == null ? when : when + " · " + duration;
    }

    /** Umbrechender, markierbarer Text ohne Rahmen. */
    static JBTextArea text(@Nls String text, Font font) {
        JBTextArea area = new JBTextArea();
        // Sonst wandert der Cursor beim Setzen ans Ende des Textes, und die Karte oder der Dialog rollt ihm nach
        ((DefaultCaret) area.getCaret()).setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
        area.setText(text);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setOpaque(false);
        area.setBorder(JBUI.Borders.empty());
        area.setFont(font);
        return area;
    }

    /** Logzeilen: Schrift des Editors, Hintergrund wie ein Codeblock. */
    private static JComponent code(String text) {
        JBTextArea area = text(text, EditorColorsManager.getInstance().getGlobalScheme().getFont(EditorFontType.PLAIN));
        area.setOpaque(true);
        area.setBackground(DetectiveColors.CODE_BACKGROUND);
        area.setBorder(JBUI.Borders.empty(4, 8));
        return area;
    }

    /** Erster ausführbarer Fix als Standardknopf, weitere ausführbare im Menü „Weitere Fixes“. */
    private @Nullable JComponent fixes(Diagnosis d, BuildDoctorService.Result result) {
        List<FixAction> supported = supportedFixes(d.getFixes());
        if (supported.isEmpty()) {
            return null;
        }
        // Bricht im schmalen Tool-Window um; negative Ränder heben den Abstand auf, den FlowLayout
        // links und oben/unten selbst einfügt, damit der Knopf bündig mit dem Text darüber steht
        JPanel row = new JPanel(new WrapLayout(FlowLayout.LEFT, JBUI.scale(12), JBUI.scale(4)));
        row.setBorder(new EmptyBorder(-JBUI.scale(4), -JBUI.scale(12), -JBUI.scale(4), 0));
        row.setOpaque(false);
        FixAction first = supported.get(0);
        JButton primary = FixBar.primary(new JButton(first.getLabel()));
        primary.addActionListener(e -> host.runFix(first, result));
        row.add(primary);
        if (supported.size() > 1) {
            ActionLink more = new ActionLink(MavenDetectiveBundle.message("card.more.fixes"));
            more.setDropDownLinkIcon();
            more.addActionListener(e -> {
                DefaultActionGroup group = new DefaultActionGroup();
                for (FixAction fix : supported.subList(1, supported.size())) {
                    group.add(DumbAwareAction.create(fix.getLabel(), ev -> host.runFix(fix, result)));
                }
                ListPopup popup = JBPopupFactory.getInstance().createActionGroupPopup(null, group,
                        DataManager.getInstance().getDataContext(more), JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, false);
                popup.showUnderneathOf(more);
            });
            row.add(more);
        }
        return row;
    }

    /** Fixes, die das Plugin nicht selbst ausführt: als Anleitung, nicht als ausgegrauter Knopf. */
    private static @Nullable JComponent manualFixes(Diagnosis d) {
        List<FixAction> manual = new ArrayList<>();
        for (FixAction f : d.getFixes()) {
            if (!FixRunner.isSupported(f)) {
                manual.add(f);
            }
        }
        if (manual.isEmpty()) {
            return null;
        }
        JPanel box = new JPanel(new VerticalLayout(JBUI.scale(4)));
        box.setOpaque(false);
        JBLabel title = new JBLabel(MavenDetectiveBundle.message("card.manual"), AllIcons.General.Information, JBLabel.LEADING);
        title.setFont(JBFont.label().asBold());
        box.add(title);
        for (FixAction f : manual) {
            JBTextArea step = text("• " + f.getLabel(), JBFont.label());
            step.setBorder(JBUI.Borders.emptyLeft(20));
            box.add(step);
        }
        return box;
    }

    /** Reihenfolge des Katalogs, nur was {@link FixRunner} ausführen kann. */
    static @NotNull List<FixAction> supportedFixes(@NotNull List<FixAction> fixes) {
        List<FixAction> out = new ArrayList<>();
        for (FixAction f : fixes) {
            if (FixRunner.isSupported(f)) {
                out.add(f);
            }
        }
        return out;
    }

    private JComponent evidence(Diagnosis d) {
        JPanel box = new JPanel(new VerticalLayout(JBUI.scale(6)));
        box.setOpaque(false);
        for (Evidence e : d.getEvidence()) {
            if (e.getKind() == Evidence.Kind.LOG_LINE && e.getFile() == null) {
                box.add(code(e.getText()));
            } else if (e.getFile() != null) {
                JPanel row = new JPanel(new VerticalLayout(JBUI.scale(2)));
                row.setOpaque(false);
                row.add(text(e.getText(), JBFont.label()));
                String target = Locations.of(e.getFile(), e.getLine());
                ActionLink link = new ActionLink(fileLabel(e.getFile(), e.getLine()), (ActionListener) ev -> Locations.open(project, target));
                link.setToolTipText(target);
                row.add(link);
                box.add(row);
            } else {
                box.add(text(e.getText(), JBFont.label()));
            }
        }
        return box;
    }

    /** {@code datei.xml:12} – voller Pfad steht im Tooltip. */
    static @NotNull String fileLabel(@NotNull String file, int line) {
        Path name;
        try {
            name = Paths.get(file).getFileName();
        } catch (RuntimeException e) {
            name = null;
        }
        return (name == null ? file : name.toString()) + (line > 0 ? ":" + line : "");
    }

    /** Zweispaltig: Bereich (JDK, Parent …) und vorher → nachher. */
    private static JComponent changes(SnapshotDiff diff) {
        String limited = limitation(diff);
        if (diff.isEmpty()) {
            if (limited == null) {
                return text(MavenDetectiveBundle.message("card.changes.none"), JBFont.label());
            }
            // Nicht „keine Änderung“ behaupten, wenn die Wirkung von -P/-D des Laufs gar nicht vergleichbar war
            JPanel box = new JPanel(new VerticalLayout(JBUI.scale(4)));
            box.setOpaque(false);
            box.add(text(MavenDetectiveBundle.message("card.changes.none.compared"), JBFont.label()));
            box.add(note(limited));
            return box;
        }
        JPanel grid = new JPanel(new GridBagLayout());
        grid.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.FIRST_LINE_START;
        c.insets = JBUI.insets(1, 0, 1, 12);
        List<Change> all = diff.getChanges();
        for (int i = 0; i < all.size() && i < MAX_CHANGES; i++) {
            Change ch = all.get(i);
            c.gridy = i;
            c.gridx = 0;
            c.weightx = 0;
            c.fill = GridBagConstraints.NONE;
            JBLabel area = new JBLabel(ch.getArea().label());
            area.setForeground(NamedColorUtil.getInactiveTextColor());
            grid.add(area, c);
            c.gridx = 1;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            JBTextArea value = text(changeText(ch), JBFont.label());
            if (ch.getSubject() != null) {
                value.setToolTipText(ch.getSubject());
            }
            grid.add(value, c);
        }
        if (all.size() > MAX_CHANGES) {
            c.gridy = MAX_CHANGES;
            c.gridx = 1;
            grid.add(new JBLabel(MavenDetectiveBundle.message("card.changes.more", all.size() - MAX_CHANGES)), c);
        }
        if (limited != null) {
            c.gridy = MAX_CHANGES + 1;
            c.gridx = 0;
            c.gridwidth = 2;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            c.insets = JBUI.insets(6, 0, 1, 12);
            grid.add(note(limited), c);
        }
        return grid;
    }

    /** Was der Vergleich nicht sehen konnte (Profile/-D des Laufs gegen den Maven-Import), sonst {@code null}. */
    static @Nullable @Nls String limitation(@NotNull SnapshotDiff diff) {
        switch (diff.getLimitation()) {
            case RUN_ARGUMENTS:
                return MavenDetectiveBundle.message("card.changes.limited.arguments");
            case IMPORT_PROFILES:
                String imported = String.join(", ", diff.importProfiles());
                return MavenDetectiveBundle.message("card.changes.limited.import",
                        imported.isEmpty() ? MavenDetectiveBundle.message("card.changes.limited.none") : imported);
            default:
                return null;
        }
    }

    private static JBTextArea note(@Nls String text) {
        JBTextArea note = text(text, JBFont.small());
        note.setForeground(NamedColorUtil.getInactiveTextColor());
        return note;
    }

    /**
     * Wert einer Änderung ohne den Bereich: „spring-boot-starter-parent 3.4.1 → 3.5.0 (2 Module)“.
     * Von {@code groupId:artifactId} bleibt die artifactId; der volle Name steht im Tooltip.
     */
    static @NotNull String changeText(@NotNull Change ch) {
        StringBuilder sb = new StringBuilder();
        String subject = ch.getSubject();
        if (subject != null && !subject.isEmpty()) {
            int colon = subject.lastIndexOf(':');
            sb.append(colon >= 0 && colon < subject.length() - 1 ? subject.substring(colon + 1) : subject).append(' ');
        }
        if (ch.getBefore() == null) {
            sb.append(MavenDetectiveBundle.message("card.change.added", String.valueOf(ch.getAfter())));
        } else if (ch.getAfter() == null) {
            sb.append(MavenDetectiveBundle.message("card.change.removed", ch.getBefore()));
        } else {
            sb.append(ch.getBefore()).append("  →  ").append(ch.getAfter());
        }
        int modules = ch.getModules().size();
        if (modules > 1) {
            sb.append("  ").append(MavenDetectiveBundle.message("card.change.modules", modules));
        } else if (modules == 1) {
            String module = ch.getModules().get(0);
            sb.append("  ").append(MavenDetectiveBundle.message("card.change.module", module.substring(module.lastIndexOf(':') + 1)));
        }
        return sb.toString().trim();
    }

    private JComponent setup(SetupComparison setup) {
        JPanel box = new JPanel(new VerticalLayout(JBUI.scale(6)));
        box.setOpaque(false);
        for (SetupComparison.Row r : setup.getDifferences()) {
            JBLabel aspect = new JBLabel("≠ " + r.getAspect(), AllIcons.General.Warning, JBLabel.LEADING);
            aspect.setFont(JBFont.label().asBold());
            box.add(aspect);
            box.add(text(r.getLeft() + "  ≠  " + r.getRight(), JBFont.label()));
            if (r.getHint() != null && !r.getHint().isEmpty()) {
                JBTextArea hint = text(r.getHint(), JBFont.small());
                hint.setForeground(NamedColorUtil.getInactiveTextColor());
                box.add(hint);
            }
        }
        box.add(new ActionLink(MavenDetectiveBundle.message("card.setup.show"), (ActionListener) e -> host.showSetup()));
        return box;
    }

    private static JComponent more(List<Diagnosis> all, Diagnosis shown, java.util.function.IntConsumer select) {
        JPanel box = new JPanel(new VerticalLayout(JBUI.scale(4)));
        box.setOpaque(false);
        for (int i = 0; i < all.size(); i++) {
            Diagnosis d = all.get(i);
            if (d == shown) {
                continue;
            }
            int index = i;
            ActionLink link = new ActionLink(headline(d) + " · " + confidence(d.getConfidence()), (ActionListener) e -> select.accept(index));
            link.setToolTipText(d.getCause());
            box.add(link);
        }
        return box;
    }

    private JComponent footer(BuildDoctorService.Result result, boolean report) {
        // Links brechen im schmalen Tool-Window um; der negative Rand hebt den hgap vor dem ersten auf
        JPanel row = new JPanel(new WrapLayout(FlowLayout.LEFT, JBUI.scale(6), 0));
        row.setBorder(new EmptyBorder(0, -JBUI.scale(6), 0, 0));
        row.setOpaque(false);
        if (report) {
            row.add(new ActionLink(MavenDetectiveBundle.message("doctor.copy.report"), (ActionListener) e -> host.copyReport()));
            JBLabel dot = new JBLabel("·");
            dot.setForeground(NamedColorUtil.getInactiveTextColor());
            row.add(dot);
        }
        row.add(new ActionLink(MavenDetectiveBundle.message("card.misdiagnosis"), (ActionListener) e -> host.reportMisdiagnosis(result)));
        if (result.rawLog() != null && !result.rawLog().isBlank()) {
            JBLabel dot = new JBLabel("·");
            dot.setForeground(NamedColorUtil.getInactiveTextColor());
            row.add(dot);
            ActionLink log = new ActionLink(MavenDetectiveBundle.message("card.show.log"), (ActionListener) e -> host.showLog(result));
            log.setToolTipText(MavenDetectiveBundle.message("card.show.log.tooltip"));
            row.add(log);
        }
        return row;
    }

    /** Aufklappbarer Abschnitt; der Zustand gilt für alle folgenden Karten. */
    private JComponent section(String id, @Nls String title, JComponent content) {
        return new Section(title, content, expanded.getOrDefault(id, false), on -> expanded.put(id, on));
    }

    /** Letzte nicht leere Zeilen, ohne ANSI-Farbcodes. */
    private static final java.util.regex.Pattern ANSI_CODES = java.util.regex.Pattern.compile("\u001B\\[[0-9;]*[A-Za-z]");

    static @NotNull String tail(@Nullable String log, int lines) {
        if (log == null || log.isBlank()) {
            return MavenDetectiveBundle.message("card.unknown.no.output");
        }
        // vom Ende her: bei einem 20-MB-Log nicht den ganzen Text durch Regex und split schicken (EDT, jeder Klick)
        List<String> out = new ArrayList<>();
        int end = log.length();
        while (end > 0 && out.size() < lines) {
            int nl = log.lastIndexOf('\n', end - 1);
            String chunk = log.substring(nl + 1, end);
            end = nl < 0 ? 0 : nl;
            // \r trennt wie \R (Windows-Zeilenende, Fortschrittsanzeigen)
            String[] parts = chunk.indexOf('\r') < 0 ? new String[] {chunk} : chunk.split("\r", -1);
            for (int k = parts.length - 1; k >= 0 && out.size() < lines; k--) {
                String line = parts[k].indexOf('\u001B') >= 0 ? ANSI_CODES.matcher(parts[k]).replaceAll("") : parts[k];
                if (!line.isBlank()) {
                    out.add(0, line);
                }
            }
        }
        return String.join("\n", out);
    }
}
