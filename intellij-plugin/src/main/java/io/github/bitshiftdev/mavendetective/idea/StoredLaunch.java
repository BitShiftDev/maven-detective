package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.util.xmlb.annotations.Attribute;
import com.intellij.util.xmlb.annotations.Property;
import com.intellij.util.xmlb.annotations.Tag;
import com.intellij.util.xmlb.annotations.XCollection;
import com.intellij.util.xmlb.annotations.XMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Ein {@link LastLaunch} im Workspace; öffentliche Felder, damit die Plattform sie als XML ablegt. Pfade relativ zum Projekt. */
@Tag("launch")
public final class StoredLaunch {

    @Attribute
    public String name;
    @Attribute
    public String executor;
    @Attribute
    public String target;
    @Property(surroundWithTag = false)
    public ProjectGoals.Goal goal;
    @XCollection(propertyElementName = "scope", elementName = "module", valueAttributeName = "pom")
    public List<String> scope = new ArrayList<>();
    /** {@code null}: Run-Konfiguration. */
    @Property(surroundWithTag = false)
    public Plan plan;

    /** Ein {@link LaunchPlan.Ready}. */
    @Tag("plan")
    public static final class Plan {
        @Attribute
        public String directory;
        @Attribute
        public String pom;
        @Attribute
        public String command;
        @XCollection(propertyElementName = "arguments", elementName = "argument", valueAttributeName = "value")
        public List<String> arguments = new ArrayList<>();
        @XMap(propertyElementName = "profiles", entryTagName = "profile", keyAttributeName = "id", valueAttributeName = "on")
        public Map<String, Boolean> profiles = new LinkedHashMap<>();
        @XMap(propertyElementName = "properties", entryTagName = "property", keyAttributeName = "name")
        public Map<String, String> properties = new LinkedHashMap<>();
        @XMap(propertyElementName = "modules", entryTagName = "module", keyAttributeName = "pom", valueAttributeName = "name")
        public Map<String, String> modules = new LinkedHashMap<>();
        @Attribute
        public boolean nonRecursive;
        @Attribute
        public boolean errors;
        @Attribute
        public boolean debug;
        @Attribute
        public String threads;
    }

    static @NotNull StoredLaunch of(@NotNull LastLaunch launch, @NotNull ProjectPaths paths) {
        StoredLaunch out = new StoredLaunch();
        out.name = launch.name();
        out.executor = launch.executor();
        GoalRun run = launch.run();
        if (run != null) {
            out.goal = ProjectGoals.Goal.of(run.goal());
            if (run.scope() != null) {
                out.target = run.scope().target().name();
                out.scope = new ArrayList<>(run.scope().modules());
            }
        }
        out.plan = launch.plan() == null ? null : plan(launch.plan(), paths);
        return out;
    }

    /** Skip Tests, Offline, Snapshots, Fehlerverhalten und Prüfsummen stehen in einem Plan immer bei den Argumenten. */
    private static Plan plan(LaunchPlan.Ready plan, ProjectPaths paths) {
        Plan out = new Plan();
        out.directory = paths.relative(plan.directory());
        out.pom = plan.pomFileName();
        out.command = plan.command();
        out.arguments = new ArrayList<>(plan.goals());
        out.profiles = new LinkedHashMap<>(plan.profiles());
        for (Map.Entry<Path, String> m : plan.modules().entrySet()) {
            out.modules.put(paths.relative(m.getKey()), m.getValue());
        }
        MavenOptions options = plan.options();
        out.properties = new LinkedHashMap<>(options.properties());
        out.nonRecursive = options.nonRecursive();
        out.errors = options.errors();
        out.debug = options.debug();
        out.threads = options.threads();
        return out;
    }

    /** {@code null}: unvollständig, oder etwas, das erst eine neuere Version kennt. */
    @Nullable LastLaunch launch(@NotNull ProjectPaths paths) {
        GoalRun run = StoredResult.run(goal, target, scope);
        if (name == null || executor == null) {
            return null;
        }
        if (plan == null) {
            return run == null || run.scope() != null ? null : new LastLaunch(name, executor, run, null);
        }
        LaunchPlan.Ready ready = ready(plan, name, paths);
        return ready == null ? null : new LastLaunch(name, executor, run, ready);
    }

    private static LaunchPlan.@Nullable Ready ready(Plan plan, String name, ProjectPaths paths) {
        Path directory = plan.directory == null ? null : paths.absolute(plan.directory);
        Map<Path, String> modules = new LinkedHashMap<>();
        for (Map.Entry<String, String> m : plan.modules.entrySet()) {
            Path pom = paths.absolute(m.getKey());
            if (pom == null) {
                return null;
            }
            modules.put(pom, m.getValue());
        }
        if (directory == null || plan.command == null || modules.isEmpty() || plan.arguments.isEmpty()) {
            return null;
        }
        MavenOptions options = new MavenOptions(false, plan.properties, false, false, plan.nonRecursive, plan.errors, plan.debug,
                plan.threads, "", "");
        return new LaunchPlan.Ready(directory, plan.pom, plan.arguments, plan.profiles, options, plan.command, name, modules);
    }
}
