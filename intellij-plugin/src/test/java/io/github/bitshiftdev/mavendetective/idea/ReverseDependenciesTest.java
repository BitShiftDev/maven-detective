package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import io.github.bitshiftdev.mavendetective.idea.ReverseDependencies.Item;
import io.github.bitshiftdev.mavendetective.idea.ui.LazyTreeModel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Umgekehrter Baum ohne Swing: alle Wege, auch über doppelte Stellen, und nichts vorab. */
class ReverseDependenciesTest {

    @TempDir
    Path tmp;

    private ReverseDependencies reverse(DepNode tree) {
        return reverse(tree, DependencyViewOptions.DEFAULT);
    }

    private ReverseDependencies reverse(DepNode tree, DependencyViewOptions options) {
        ModuleDependencies data = ModuleDependencies.of(new PomLocator(tmp, tmp), null, tree, Cancellation.NONE);
        return new ReverseDependencies(new VisibleDependencies(data, options), "");
    }

    private static DepNode root() {
        return new DepNode("org.example", "app", "jar", null, "1", null);
    }

    private static DepNode node(String artifactId, String version) {
        return new DepNode("org.x", artifactId, "jar", null, version, "compile");
    }

    private static DepNode node(String artifactId, DepNode.State state) {
        return node(artifactId, "1").setState(state);
    }

    private static List<String> names(List<Item> items) {
        List<String> out = new ArrayList<>();
        for (Item i : items) {
            out.add(i.node().getArtifactId());
        }
        return out;
    }

    private static Item item(List<Item> items, String artifactId) {
        for (Item i : items) {
            if (i.node().getArtifactId().equals(artifactId)) {
                return i;
            }
        }
        throw new AssertionError(artifactId + " nicht in " + names(items));
    }

    /**
     * Unabhängige Auswertung: für jeden Knoten seine Kinder ansehen und je Kind den Elternknoten notieren, ohne Index und
     * ohne den Code des umgekehrten Baums.
     */
    private static void collect(DepNode parent, Map<String, Set<String>> out) {
        for (DepNode child : parent.getChildren()) {
            Set<String> by = out.computeIfAbsent(ModuleConflicts.key(child), k -> new TreeSet<>());
            if (child.getState() != DepNode.State.EXCLUDED) {
                by.add(entry(parent, child));
            }
            collect(child, out);
        }
    }

    private static String entry(DepNode by, DepNode brought) {
        String requested = brought.getPremanagedVersion() != null ? brought.getPremanagedVersion() : brought.getVersion();
        return ModuleConflicts.key(by) + ":" + by.getVersion() + " verlangt " + requested + " bekommt " + brought.getVersion();
    }

    private void assertSameAsTree(DepNode tree) {
        Map<String, Set<String>> expected = new TreeMap<>();
        collect(tree, expected);
        ReverseDependencies reverse = reverse(tree);
        Map<String, Set<String>> actual = new TreeMap<>();
        for (Item top : reverse.top()) {
            Set<String> by = new TreeSet<>();
            for (Item i : reverse.children(top)) {
                assertTrue(by.add(entry(i.node(), i.brought())), "doppelte Zeile unter " + top.key());
                // eine Ebene tiefer dieselbe Antwort wie ganz oben
                if (!i.isModule() && !i.isRepeated()) {
                    assertEquals(expected.get(i.key()).size(), reverse.children(i).size(), i.key());
                }
            }
            actual.put(top.key(), by);
        }
        assertEquals(expected, actual);
    }

    /** {@code app → a → x → lib} und {@code app → b → x} (doppelt, ohne Kinder). */
    private static DepNode sharedThroughDuplicate() {
        DepNode tree = root();
        tree.add(node("a", "1")).add(node("x", "1")).add(node("lib", "1"));
        tree.add(node("b", "1")).add(node("x", DepNode.State.DUPLICATE));
        return tree;
    }

    @Test
    void duplicateEntriesBringTheirDependenciesToo() {
        ReverseDependencies reverse = reverse(sharedThroughDuplicate());
        List<Item> underLib = reverse.children(item(reverse.top(), "lib"));
        assertEquals(List.of("x"), names(underLib));
        List<Item> underX = reverse.children(underLib.get(0));
        assertEquals(List.of("a", "b"), names(underX));
        List<Item> underB = reverse.children(item(underX, "b"));
        assertEquals(List.of("app"), names(underB));
        assertTrue(underB.get(0).isModule());
        assertTrue(reverse.isLeaf(underB.get(0)));
    }

    @Test
    void everyArtifactNamesExactlyTheEntriesThatHaveItAsChild() {
        DepNode tree = sharedThroughDuplicate();
        DepNode c = tree.add(node("c", "1"));
        c.add(node("lib", "2").setState(DepNode.State.CONFLICT).setRelatedVersion("1"));
        c.add(node("managed", "1").setPremanagedVersion("3"));
        c.add(node("gone", DepNode.State.EXCLUDED));
        c.add(new DepNode("org.x", "lib", "jar", "tests", "1", "test")).add(node("c", DepNode.State.CYCLE));
        assertSameAsTree(tree);

        ReverseDependencies reverse = reverse(tree);
        assertTrue(reverse.isLeaf(item(reverse.top(), "gone")), "ausgeschlossen: niemand bringt es mit");
        Set<String> libs = new TreeSet<>();
        for (Item i : reverse.top()) {
            if (i.node().getArtifactId().equals("lib")) {
                libs.add(ModuleConflicts.label(i.node()));
            }
        }
        assertEquals(Set.of("org.x:lib", "org.x:lib:jar:tests"), libs);
    }

    @Test
    void randomTreesGiveTheSameAnswerAsTheTreeItself() {
        for (int seed = 0; seed < 50; seed++) {
            Random random = new Random(seed);
            DepNode tree = root();
            List<DepNode> parents = new ArrayList<>(List.of(tree));
            Set<String> included = new TreeSet<>();
            for (int i = 0; i < 200; i++) {
                DepNode parent = parents.get(random.nextInt(parents.size()));
                DepNode n = new DepNode("org.x", "a" + random.nextInt(40), "jar", random.nextInt(8) == 0 ? "tests" : null, "1", "compile");
                String key = ModuleConflicts.key(n);
                boolean known = false;
                for (DepNode c : parent.getChildren()) {
                    known |= ModuleConflicts.key(c).equals(key);
                }
                if (known) {
                    continue;
                }
                parent.add(n);
                if (included.add(key)) {
                    parents.add(n);
                } else {
                    n.setState(random.nextBoolean() ? DepNode.State.DUPLICATE : DepNode.State.CONFLICT);
                }
            }
            assertSameAsTree(tree);
        }
    }

    @Test
    void filterHidesRequestsButKeepsTheWayUp() {
        DepNode tree = root();
        tree.add(node("a", "1")).add(new DepNode("org.x", "lib", "jar", null, "1", "runtime"));
        tree.add(new DepNode("org.x", "t", "jar", null, "1", "test"))
                .add(new DepNode("org.x", "lib", "jar", null, "1", "test").setState(DepNode.State.DUPLICATE));
        DependencyViewOptions runtime = new DependencyViewOptions(Set.of(DependencyScope.RUNTIME), true, false);
        ReverseDependencies reverse = reverse(tree, runtime);
        assertEquals(List.of("lib"), names(reverse.top()));
        List<Item> by = reverse.children(reverse.top().get(0));
        assertEquals(List.of("a"), names(by), "die Stelle im Scope test ist ausgeblendet");
        assertTrue(reverse.children(by.get(0)).get(0).isModule(), "der Weg bis zum Modul bleibt");
    }

    @Test
    void cycleEndsWhereTheArtifactRepeats() {
        DepNode tree = root();
        tree.add(node("x", "1")).add(node("y", "1")).add(node("x", DepNode.State.CYCLE));
        ReverseDependencies reverse = reverse(tree);
        Item y = item(reverse.children(item(reverse.top(), "x")), "y");
        Item again = item(reverse.children(y), "x");
        assertTrue(again.isRepeated());
        assertTrue(reverse.isLeaf(again));
        assertTrue(reverse.children(again).isEmpty());
    }

    /** 13 Schichten zu 20 Artefakten, jedes braucht alle der nächsten: rund 5.000 Knoten, aber 20^13 Wege. */
    @Test
    void nothingThatGrowsWithTheNumberOfPathsIsComputedAhead() {
        int width = 20;
        int layers = 14;
        DepNode tree = root();
        List<DepNode> layer = new ArrayList<>();
        int nodes = 0;
        for (int i = 0; i < width; i++) {
            layer.add(tree.add(node("l0-" + i, "1")));
        }
        for (int l = 1; l < layers; l++) {
            List<DepNode> next = new ArrayList<>();
            for (int p = 0; p < width; p++) {
                for (int i = 0; i < width; i++) {
                    DepNode n = layer.get(p).add(node("l" + l + "-" + i, "1"));
                    nodes++;
                    if (p == 0) {
                        next.add(n);
                    } else {
                        n.setState(DepNode.State.DUPLICATE);
                    }
                }
            }
            layer = next;
        }
        assertTrue(nodes >= 5_000, "Knoten: " + nodes);
        ReverseDependencies reverse = reverse(tree);
        Object root = new Object();
        LazyTreeModel model = new LazyTreeModel(root, n -> n == root ? reverse.top() : reverse.children((Item) n),
                n -> n != root && reverse.isLeaf((Item) n));
        assertEquals(width * layers, model.getChildCount(root));
        assertEquals(1, model.loadedNodes(), "nur die oberste Ebene");

        Item at = item(reverse.top(), "l" + (layers - 1) + "-0");
        for (int l = layers - 2; l >= 0; l--) {
            assertFalse(model.isLeaf(at));
            assertEquals(width, model.getChildCount(at));
            at = (Item) model.getChild(at, width - 1);
        }
        assertEquals(1, model.getChildCount(at), "nur noch das Modul");
        assertEquals(layers + 1, model.loadedNodes(), "ein aufgeklappter Weg, sonst nichts");
    }
}
