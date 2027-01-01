package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.deps.DisplacedVersions.Change;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Derselbe Verlangende mehrfach im Baum, etwa als JAR und als Test-JAR: Es zählt die höchste verlangte Version. */
class DisplacedVersionsTest {

    private static DepNode tree(String effective, String... requested) {
        DepNode root = node("app", "1", "jar");
        root.add(node("lib", effective, "jar"));
        for (int i = 0; i < requested.length; i++) {
            root.add(node("commons", "1", i == 0 ? "jar" : "test-jar")).add(node("lib", requested[i], "jar")
                    .setState(DepNode.State.CONFLICT).setRelatedVersion(effective));
        }
        return root;
    }

    private static DepNode node(String artifactId, String version, String type) {
        return new DepNode("org.acme", artifactId, type, null, version, "compile");
    }

    private static String change(DepNode before, DepNode after) {
        List<DepNode> displaced = new ArrayList<>();
        for (DepNode n : after.findAll("org.acme", "lib")) {
            if (UpgradeSimulator.isLoser(n)) {
                displaced.add(n);
            }
        }
        Collection<DepNode> highest = DisplacedVersions.highest(displaced);
        assertEquals(1, highest.size());
        DepNode only = highest.iterator().next();
        return DisplacedVersions.of(before).change(only) + " " + DisplacedVersions.requested(only);
    }

    @Test
    void highestRequestOfTheSameRequesterCounts() {
        assertEquals(Change.NONE + " 2.3", change(tree("1", "2.2", "2.3"), tree("1", "2.3", "2.2")));
        assertEquals(Change.REMAINS + " 2.2", change(tree("1", "2.2", "2.3"), tree("1", "2.2", "2.1")));
        assertEquals(Change.WORSE + " 2.4", change(tree("1", "2.2", "2.3"), tree("1", "2.2", "2.4")));
    }

    @Test
    void lowerEffectiveVersionIsWorseEvenIfTheRequestDropsToo() {
        assertEquals(Change.WORSE + " 2.2", change(tree("1.5", "2.3"), tree("1", "2.2")));
        assertEquals(Change.WORSE + " 2.4", change(tree("1", "2.3"), tree("1.5", "2.4")));
    }

    @Test
    void withoutADisplacedVersionBeforeTheConflictIsNew() {
        assertEquals(Change.NEW + " 2.3", change(tree("2.3", "2.3"), tree("1", "2.3")));
    }
}
