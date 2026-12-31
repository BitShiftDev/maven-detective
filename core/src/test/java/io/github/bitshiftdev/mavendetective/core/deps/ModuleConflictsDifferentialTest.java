package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.deps.DependencyResolverDifferentialTest.RandomProject;
import io.github.bitshiftdev.mavendetective.core.deps.DependencyResolverDifferentialTest.Scenario;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Conflict;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts.Occurrence;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import io.github.bitshiftdev.mavendetective.core.testkit.MavenReference;
import io.github.bitshiftdev.mavendetective.core.testkit.TestRepository;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles.read;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Differenztest: {@link ModuleConflicts} muss dieselben verdrängten Vorkommen und ersetzten Versionen nennen wie Maven
 * Resolver im ausführlichen Baum – und aus dem Text von {@code mvn dependency:tree -Dverbose} dasselbe lesen wie aus
 * den POMs. Projekte wie in {@link DependencyResolverDifferentialTest}; die dort beschriebene Abweichung bei Zyklen
 * zwischen Artifacts gilt auch hier, die Zufallsgraphen haben deshalb keine.
 */
class ModuleConflictsDifferentialTest {

    @TempDir
    Path tmp;

    @ParameterizedTest(name = "{0}")
    @MethodSource("io.github.bitshiftdev.mavendetective.core.deps.DependencyResolverDifferentialTest#scenarios")
    void sameConflictsAsMavenInFixedScenarios(String name, Scenario scenario) throws IOException {
        TestRepository repo = TestRepository.at(tmp.resolve("repo"));
        assertSameAsMaven(scenario.build(tmp.resolve("project"), repo), repo);
    }

    @ParameterizedTest(name = "Startwert {0}")
    @MethodSource("io.github.bitshiftdev.mavendetective.core.deps.DependencyResolverDifferentialTest#seeds")
    void sameConflictsAsMavenInRandomGraphs(int seed) {
        RandomProject p = RandomProject.generate(seed, tmp);
        assertSameAsMaven(p.pom, p.repo);
    }

    private void assertSameAsMaven(Path pom, TestRepository repo) {
        PomLocator locator = new PomLocator(tmp.resolve("project"), repo.root());
        PomFile module = read(pom);
        String mavenTree = MavenReference.pluginTree(pom, repo.root());

        ModuleConflicts fromPoms = ModuleConflicts.resolve(locator, module);
        assertEquals(String.join("\n", MavenReference.conflicts(pom, repo.root())), String.join("\n", occurrences(fromPoms)), mavenTree);

        ModuleConflicts fromTree = ModuleConflicts.of(locator, module, parse(mavenTree));
        assertEquals(describe(fromTree), describe(fromPoms), mavenTree);
    }

    private static DepNode parse(String tree) {
        try {
            return DependencyTreeParser.parse(new StringReader(tree)).get(0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** In der Form von {@link MavenReference#conflicts}. */
    private static List<String> occurrences(ModuleConflicts conflicts) {
        List<String> out = new ArrayList<>();
        for (Conflict c : conflicts.getConflicts()) {
            for (Occurrence o : c.getOccurrences()) {
                String path = o.getNode().pathText();
                if (o.isDisplaced()) {
                    out.add(path + ", verdrängt von " + c.getVersion());
                }
                if (o.isReplaced()) {
                    out.add(path + ", ersetzt: " + o.getRequested());
                }
            }
        }
        Collections.sort(out);
        return out;
    }

    private static String describe(ModuleConflicts conflicts) {
        StringBuilder sb = new StringBuilder();
        for (Conflict c : conflicts.getConflicts()) {
            sb.append(c.getKind()).append(' ').append(c.getLabel()).append(' ').append(c.getVersion())
                    .append(c.isBelowRequested() ? " (unter der verlangten)" : "").append(", ").append(c.getOrigin().getType())
                    .append(' ').append(c.getOrigin().getFile()).append(':').append(c.getOrigin().getLine()).append('\n');
            for (Occurrence o : c.getOccurrences()) {
                sb.append("  ").append(o.getRequested()).append(' ').append(o.getScope()).append(' ').append(o.getNode().pathText())
                        .append(o.isDisplaced() ? " verdrängt" : "").append(o.isReplaced() ? " ersetzt" : "").append('\n');
            }
        }
        return sb.toString();
    }
}
