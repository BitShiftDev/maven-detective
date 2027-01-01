package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.Texts;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Warum sich eine Version nicht ändern lässt, und wenn es an einer Stelle in einer POM liegt, der Weg dorthin. */
public final class PlanProblem {

    private final String text;
    private final String reason;
    private final FixAction open;

    private PlanProblem(String text, String reason, FixAction open) {
        this.text = text;
        this.reason = reason;
        this.open = open;
    }

    /** Liegt an keiner bestimmten Stelle. */
    static PlanProblem of(String text) {
        return new PlanProblem(text, text, null);
    }

    /**
     * Liegt an einer Stelle, die nicht geändert wird.
     *
     * @param text   für die Ausgabe ohne Link
     * @param reason neben einem Link, also ohne Pfad
     * @param label  was dort steht
     */
    static PlanProblem at(PomFile pom, int line, String label, String text, String reason) {
        FixAction open = !Files.isRegularFile(pom.getFile()) ? null : FixAction.of(FixAction.OPEN_FILE,
                Texts.t("exclude.open", label), "file", pom.getFile().toString(), "line", String.valueOf(line));
        return new PlanProblem(text, reason, open);
    }

    static List<String> texts(Collection<PlanProblem> problems) {
        List<String> out = new ArrayList<String>();
        for (PlanProblem p : problems) {
            out.add(p.text);
        }
        return out;
    }

    /** Ein Satz, der die Datei mit ihrem Pfad nennt. */
    public String getText() { return text; }
    /** Ein Satz ohne Pfad, für die Anzeige neben {@link #getOpen()}. */
    public String getReason() { return reason; }
    /** Öffnet die Stelle ({@code file} und {@code line}); {@code null}, wenn es keine gibt oder die Datei fehlt. */
    public FixAction getOpen() { return open; }
}
