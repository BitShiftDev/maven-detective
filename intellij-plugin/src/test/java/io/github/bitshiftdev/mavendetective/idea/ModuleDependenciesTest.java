package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import io.github.bitshiftdev.mavendetective.idea.ui.LazyTreeModel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Rechenlogik der Ansichten Konflikte, Liste und Baum ohne Swing: Zustände, Index, Auswahl über einen neuen Stand, Suche. */
class ModuleDependenciesTest {

    @TempDir
    Path tmp;

    private static ModuleDependencies of(ModelProject p, DepNode tree) {
        PomLocator locator = p.locator();
        return ModuleDependencies.of(locator, locator.load(p.pom("app")), tree, Cancellation.NONE);
    }

    private ModelProject project(String dependencies) throws IOException {
        return new ModelProject(tmp).parent("", "app").module("app", dependencies);
    }

    private static DepNode root() {
        return new DepNode("org.example", "app", "jar", null, "1", null);
    }

    private static DepNode node(String gav) {
        String[] p = gav.split(":");
        return new DepNode(p[0], p[1], "jar", null, p[2], "compile");
    }

    @Test
    void emptyTreeCountsAsNotLoadedWhenThePomDeclaresDependencies() throws IOException {
        assertEquals(ModuleDependencies.State.NOT_LOADED, of(project(ModelProject.dep("org.a:a:1")), root()).state());
    }

    @Test
    void emptyTreeIsEmptyWhenThePomDeclaresNothing() throws IOException {
        ModuleDependencies data = of(project(""), root());
        assertEquals(ModuleDependencies.State.EMPTY, data.state());
        assertNull(data.conflicts());
    }

    @Test
    void missingTreeIsNotLoaded() throws IOException {
        ModuleDependencies data = of(project(""), null);
        assertEquals(ModuleDependencies.State.NOT_LOADED, data.state());
        assertNull(data.conflicts());
    }

    @Test
    void artifactsWithClassifierStaySeparate() throws IOException {
        DepNode tree = root();
        DepNode jar = tree.add(node("org.a:a:1"));
        DepNode tests = tree.add(new DepNode("org.a", "a", "test-jar", null, "2", "test"));
        ModuleDependencies data = of(project(""), tree);

        assertSame(jar, data.byKey(ModuleConflicts.key(jar)));
        assertSame(tests, data.byKey(ModuleConflicts.key(tests)));
        assertSame(jar, data.find("org.a", "a"));
        assertTrue(data.conflicts().getConflicts().isEmpty(), "verschiedene Artefakte widersprechen sich nicht");
    }

    @Test
    void findPrefersTheDependencyOnTheClasspath() throws IOException {
        DepNode tree = root();
        DepNode a = tree.add(node("org.a:a:1"));
        a.add(node("org.b:b:1").setState(DepNode.State.CONFLICT).setRelatedVersion("2"));
        DepNode b = tree.add(node("org.c:c:1")).add(node("org.b:b:2"));

        assertSame(b, of(project(""), tree).find("org.b", "b"));
        assertNull(of(project(""), tree).find("org.b", "x"));
    }

    @Test
    void selectionSurvivesANewTree() throws IOException {
        DepNode old = root();
        DepNode oldDisplaced = old.add(node("org.a:a:1")).add(node("org.b:b:1").setState(DepNode.State.CONFLICT));
        DepNode oldApplies = old.add(node("org.b:b:2"));
        DepNode next = root();
        DepNode applies = next.add(node("org.b:b:3"));
        DepNode displaced = next.add(node("org.a:a:2")).add(node("org.b:b:1").setState(DepNode.State.CONFLICT));
        ModuleDependencies data = of(project(""), next);

        assertSame(applies, data.counterpart(oldApplies));
        assertSame(displaced, data.counterpart(oldDisplaced), "dieselbe Stelle, nicht nur dasselbe Artefakt");
        assertNull(data.counterpart(node("org.gone:gone:1")));
    }

    @Test
    void cancellationStopsTheEvaluation() throws IOException {
        DepNode tree = root();
        tree.add(node("org.a:a:1"));
        PomLocator locator = project("").locator();
        assertThrows(CancellationException.class, () -> ModuleDependencies.of(locator, null, tree, () -> {
            throw new CancellationException();
        }));
    }

    // ---- Suche ------------------------------------------------------------------------------

    private DependencyTreeSearch search(DepNode tree, String query, DependencyScope... scopes) {
        DependencyViewOptions options = scopes.length == 0 ? DependencyViewOptions.DEFAULT
                : new DependencyViewOptions(Set.of(scopes), true, false);
        ModuleDependencies data = ModuleDependencies.of(new PomLocator(tmp, tmp), null, tree, Cancellation.NONE);
        return new DependencyTreeSearch(new VisibleDependencies(data, options), query);
    }

    @Test
    void searchFindsOnlyWhatTheFilterShows() {
        DepNode tree = root();
        DepNode parent = tree.add(node("org.a:hit-parent:1"));
        DepNode shown = parent.add(new DepNode("org.b", "hit", "jar", null, "1", "test"));
        DepNode hidden = parent.add(node("org.b:hit-hidden:1"));
        DependencyTreeSearch search = search(tree, "hit", DependencyScope.TEST);

        assertEquals(1, search.hits());
        assertFalse(search.isHit(parent), "steht nur als Elternteil da");
        assertEquals(List.of(parent), search.children(tree));
        assertEquals(List.of(shown), search.children(parent));
        assertFalse(search.isVisible(hidden));
        assertTrue(search.isLeaf(shown));
    }

    @Test
    void searchKeepsParentsOfHitsAndWhatAHitBrings() {
        DepNode tree = root();
        DepNode a = tree.add(node("org.a:a:1"));
        DepNode hit = a.add(node("org.b:hit:1"));
        DepNode below = hit.add(node("org.c:c:1"));
        DepNode sibling = a.add(node("org.d:d:1"));
        DepNode other = tree.add(node("org.e:e:1"));
        DependencyTreeSearch search = search(tree, "hit");

        assertEquals(1, search.hits());
        assertEquals(List.of(a), search.children(tree));
        assertEquals(List.of(hit), search.children(a));
        assertEquals(List.of(below), search.children(hit));
        assertFalse(search.isVisible(sibling));
        assertFalse(search.isVisible(other));
        assertTrue(search.isVisible(below));
    }

    @Test
    void searchOpensOnlyTheFirstHits() {
        DepNode tree = root();
        DepNode a = tree.add(node("org.a:a:1"));
        List<DepNode> hits = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            hits.add(a.add(node("org.b:hit" + i + ":1")));
        }
        DependencyTreeSearch search = search(tree, "hit");
        assertEquals(300, search.hits());
        assertEquals(hits.subList(0, DependencyTreeSearch.MAX_OPENED), search.opened());
    }

    @Test
    void treeModelAsksForChildrenOnlyOnce() {
        DepNode tree = root();
        DepNode a = tree.add(node("org.a:a:1"));
        a.add(node("org.b:b:1"));
        DependencyTreeSearch all = search(tree, "");
        LazyTreeModel model = new LazyTreeModel(tree, n -> new ArrayList<>(all.children((DepNode) n)), n -> all.isLeaf((DepNode) n));

        assertFalse(model.isLeaf(a));
        assertEquals(0, model.loadedNodes(), "ob ein Knoten Kinder hat, baut sie nicht auf");
        assertSame(model.children(tree), model.children(tree));
        assertNotSame(model.children(tree), model.children(a));
        assertEquals(2, model.loadedNodes());
    }
}
