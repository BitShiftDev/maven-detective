package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.deps.ChangeEffect;
import io.github.bitshiftdev.mavendetective.core.deps.PlanProblem;
import io.github.bitshiftdev.mavendetective.core.deps.PomSimulation;
import io.github.bitshiftdev.mavendetective.core.deps.UpgradeSimulator;
import io.github.bitshiftdev.mavendetective.core.diagnosis.FixAction;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Änderungen an POMs, deren Wirkung schon feststeht, aber noch nicht geschrieben ist.
 *
 * @param fixes   was zu ändern ist
 * @param texts   je POM der Text, mit dem die Wirkung berechnet wurde
 * @param effect  Wirkung in Worten
 * @param blocked Stellen, die geändert werden müssten, aber nicht automatisch geändert werden
 */
record SimulatedChange(@NotNull List<FixAction> fixes, @NotNull Map<Path, String> texts, @NotNull ChangeEffect effect,
                       @NotNull List<PlanProblem> blocked) {

    /** Schritte, die nichts bewirken oder sich nicht anwenden lassen, entfallen. */
    static @NotNull SimulatedChange of(@NotNull PomSimulation.Result result, @NotNull ChangeEffect effect) {
        List<FixAction> fixes = new ArrayList<>();
        for (UpgradeSimulator.Step step : result.getSteps()) {
            fixes.add(step.getFix());
        }
        List<PlanProblem> blocked = new ArrayList<>();
        for (PlanProblem problem : result.getPlanProblems()) {
            if (problem.getOpen() != null) {
                blocked.add(problem);
            }
        }
        return new SimulatedChange(fixes, result.getTexts(), effect, blocked);
    }

    /** Erscheint die Vorschau auch dann, wenn der Nutzer sie abgeschaltet hat? */
    boolean needsPreview() {
        return effect.isIncomplete() || effect.isRisky();
    }

    /** Führt {@code plan} zu genau den Texten, mit denen die Wirkung berechnet wurde? Zeilenenden zählen nicht. */
    boolean matches(@NotNull PomChanges.Plan plan) {
        if (plan.files().size() != texts.size()) {
            return false;
        }
        for (PomChanges.FileChange change : plan.files()) {
            String simulated = texts.get(change.file().toAbsolutePath().normalize());
            if (simulated == null || !unix(simulated).equals(unix(change.after()))) {
                return false;
            }
        }
        return true;
    }

    private static String unix(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }
}
