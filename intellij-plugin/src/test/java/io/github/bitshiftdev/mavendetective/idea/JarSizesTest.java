package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleClasspath;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Größe der JARs: aus dem lokalen Repository und aus {@code target}, sonst mit Begründung oder gar nicht. */
class JarSizesTest {

    private static final String MISSING = "JAR fehlt lokal";

    @TempDir
    Path tmp;
    private ModelProject files;

    @BeforeEach
    void setUp() throws IOException {
        MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.GERMAN);
        files = new ModelProject(tmp).parent("", "app", "web").module("app", "").module("web", "");
    }

    @AfterEach
    void tearDown() {
        MavenDetectiveBundle.useForTests(null);
    }

    private JarSizes read(DepNode tree, Cancellation cancellation) {
        PomLocator locator = files.locator();
        PomFile web = locator.load(files.pom("web"));
        Map<String, PomFile> reactor = Map.of(web.getGroupId() + ":" + web.getArtifactId(), web);
        return JarSizes.read(ModuleClasspath.of(locator, locator.load(files.pom("app")), tree, reactor), cancellation);
    }

    private void jar(String path, int bytes) throws IOException {
        Path file = files.repo.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[bytes]);
    }

    private static DepNode tree() {
        return new DepNode("org.example", "app", "jar", null, "1", null);
    }

    @Test
    void classifierAndTimestampedSnapshotHaveTheirOwnFile() throws IOException {
        jar("org/lib/a/1/a-1.jar", 10);
        jar("org/lib/a/1/a-1-tests.jar", 20);
        jar("org/lib/s/2-SNAPSHOT/s-2-SNAPSHOT.jar", 30);
        DepNode tree = tree();
        DepNode a = tree.add(new DepNode("org.lib", "a", "jar", null, "1", "compile"));
        DepNode tests = tree.add(new DepNode("org.lib", "a", "test-jar", "tests", "1", "test"));
        DepNode snapshot = tree.add(new DepNode("org.lib", "s", "jar", null, "2-20260101.120000-3", "compile"));
        JarSizes sizes = read(tree, Cancellation.NONE);
        assertEquals("10 B", sizes.text(a));
        assertEquals("20 B", sizes.text(tests));
        assertEquals("30 B", sizes.text(snapshot));
    }

    @Test
    void missingFileIsNamedAndNeverZero() {
        DepNode tree = tree();
        DepNode a = tree.add(new DepNode("org.lib", "a", "jar", null, "1", "compile"));
        assertEquals(MISSING, read(tree, Cancellation.NONE).text(a));
    }

    @Test
    void displacedAndDuplicateEntriesHaveNoSize() throws IOException {
        jar("org/lib/a/1/a-1.jar", 10);
        DepNode tree = tree();
        assertNotNull(tree.add(new DepNode("org.lib", "a", "jar", null, "1", "compile")));
        DepNode b = tree.add(new DepNode("org.lib", "b", "jar", null, "1", "compile"));
        DepNode displaced = b.add(new DepNode("org.lib", "a", "jar", null, "2", "compile").setState(DepNode.State.CONFLICT));
        DepNode duplicate = b.add(new DepNode("org.lib", "a", "jar", null, "1", "compile").setState(DepNode.State.DUPLICATE));
        JarSizes sizes = read(tree, Cancellation.NONE);
        assertNull(sizes.text(displaced));
        assertNull(sizes.text(duplicate));
    }

    @Test
    void moduleWithClassesHasNoSizeButABuiltJarHas() throws IOException {
        DepNode tree = tree();
        PomFile web = files.locator().load(files.pom("web"));
        DepNode module = tree.add(new DepNode(web.getGroupId(), "web", "jar", null, web.getVersion(), "compile"));
        Path target = files.pom("web").getParent().resolve("target");
        assertEquals(MISSING, read(tree, Cancellation.NONE).text(module));
        Files.createDirectories(target);
        Files.write(target.resolve("web-" + web.getVersion() + ".jar"), new byte[40]);
        assertEquals("40 B", read(tree, Cancellation.NONE).text(module));
        Files.createDirectories(target.resolve("classes"));
        assertNull(read(tree, Cancellation.NONE).text(module), "nur ein Klassenordner");
    }

    @Test
    void readingCanBeCancelled() {
        DepNode tree = tree();
        tree.add(new DepNode("org.lib", "a", "jar", null, "1", "compile"));
        assertThrows(CancellationException.class, () -> read(tree, () -> {
            throw new CancellationException();
        }));
    }
}
