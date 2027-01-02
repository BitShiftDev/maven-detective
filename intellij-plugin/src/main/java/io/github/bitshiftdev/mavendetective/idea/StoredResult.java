package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.util.xmlb.annotations.Attribute;
import com.intellij.util.xmlb.annotations.Property;
import com.intellij.util.xmlb.annotations.Tag;
import com.intellij.util.xmlb.annotations.XCollection;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** Ein {@link GoalResults.Result} im Workspace; öffentliche Felder, damit die Plattform sie als XML ablegt. */
@Tag("result")
public final class StoredResult {

    @Attribute
    public boolean green;
    @Attribute
    public long millis = RunDurations.UNKNOWN;
    /** {@code null}: Run-Konfiguration. */
    @Attribute
    public String target;
    @Property(surroundWithTag = false)
    public ProjectGoals.Goal goal;
    @Property(surroundWithTag = false)
    @XCollection(elementName = "module", valueAttributeName = "pom")
    public List<String> modules = new ArrayList<>();

    static @NotNull StoredResult of(@NotNull GoalResults.Result result) {
        StoredResult out = new StoredResult();
        out.green = result.green();
        out.millis = result.millis();
        out.goal = ProjectGoals.Goal.of(result.run().goal());
        GoalRun.Scope scope = result.run().scope();
        if (scope != null) {
            out.target = scope.target().name();
            out.modules = new ArrayList<>(scope.modules());
        }
        return out;
    }

    /** {@code null}: unvollständig, oder etwas, das erst eine neuere Version kennt. */
    @Nullable GoalResults.Result result() {
        GoalRun run = run(goal, target, modules);
        return run == null || millis < 0 ? null : new GoalResults.Result(run, green, millis);
    }

    /** @param target {@code null}: Run-Konfiguration */
    static @Nullable GoalRun run(@Nullable ProjectGoals.Goal goal, @Nullable String target, @NotNull List<String> modules) {
        SavedGoal saved = goal == null ? null : goal.saved();
        if (saved == null) {
            return null;
        }
        if (saved.kind() == SavedGoal.Kind.CONFIGURATION) {
            return GoalRun.configuration(saved);
        }
        for (LaunchTarget t : LaunchTarget.values()) {
            if (t.name().equals(target)) {
                return new GoalRun(saved, new GoalRun.Scope(t, List.copyOf(modules)));
            }
        }
        return null;
    }
}
