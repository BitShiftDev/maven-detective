package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.util.io.FileUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.bitshiftdev.mavendetective.core.env.Host;
import io.github.bitshiftdev.mavendetective.core.env.PathMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * Kleinteile mit Plattform: Faltung der Download-Zeilen in der Konsole (Einstellung) und die Pfade eines Projekts,
 * das nicht in WSL liegt (Linux, macOS, Windows-Laufwerk) – dort übersetzt {@link IdeWsl} nichts.
 */
public class ConsoleAndPathsTest extends BasePlatformTestCase {

    private boolean foldBefore;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        foldBefore = DetectiveSettings.getInstance().isFoldDownloads();
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            DetectiveSettings.getInstance().setFoldDownloads(foldBefore);
            MavenDetectiveBundle.useForTests(null);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    public void testDownloadZeilenKlappenZusammenAndereNicht() {
        DetectiveSettings.getInstance().setFoldDownloads(true);
        DownloadConsoleFolding folding = new DownloadConsoleFolding();
        for (String line : List.of(
                "[INFO] Downloading from central: https://repo.maven.apache.org/maven2/org/a/a/1/a-1.pom",
                "[INFO] Downloaded from central: https://repo.maven.apache.org/maven2/org/a/a/1/a-1.pom (2.1 kB at 40 kB/s)",
                "Downloading from central: https://repo.maven.apache.org/maven2/org/a/a/1/a-1.jar",
                "[\u001B[1;34mINFO\u001B[m] Downloaded from central: https://repo.maven.apache.org/maven2/org/a/a/1/a-1.jar (1 kB at 1 kB/s)")) {
            assertTrue(line, folding.shouldFoldLine(getProject(), line));
        }
        for (String line : List.of("[INFO] BUILD FAILURE", "[ERROR] Failed to execute goal", "[INFO] Building app 1.0", "")) {
            assertFalse(line, folding.shouldFoldLine(getProject(), line));
        }
    }

    public void testAbgeschaltetKlapptNichtsZusammen() {
        DetectiveSettings.getInstance().setFoldDownloads(false);
        assertFalse(new DownloadConsoleFolding().shouldFoldLine(getProject(),
                "[INFO] Downloading from central: https://repo.maven.apache.org/maven2/org/a/a/1/a-1.pom"));
    }

    public void testPlatzhalterNenntDieZahlDerZeilen() {
        MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.GERMAN);
        DownloadConsoleFolding folding = new DownloadConsoleFolding();
        assertEquals("1 Download-Zeile (Maven Detective)", folding.getPlaceholderText(getProject(), List.of("a")));
        assertEquals("1200 Download-Zeilen (Maven Detective)",
                folding.getPlaceholderText(getProject(), java.util.Collections.nCopies(1200, "a")));
    }

    public void testProjektAusserhalbVonWslBautLokal() {
        assertNull(IdeWsl.distribution(getProject()));
        assertSame(PathMapper.NONE, IdeWsl.paths(getProject()));
        assertNull("kein Start in WSL", IdeWsl.launcher(getProject()));
        Host host = IdeWsl.host(getProject());
        assertEquals(Host.local().getUserHome(), host.getUserHome());
    }

    public void testPfadeBleibenWieGeschriebenOhneRandLeerzeichen() {
        Path pom = Paths.get("/home/dev/app/pom.xml");
        assertEquals(pom, IdeWsl.path(getProject(), "/home/dev/app/pom.xml"));
        assertEquals("Fundstellen aus Logs tragen oft Leerraum", pom, IdeWsl.path(getProject(), " /home/dev/app/pom.xml\t"));
        assertEquals(Paths.get("app/pom.xml"), IdeWsl.path(getProject(), "app/pom.xml"));
        assertNull("kein gültiger Pfad", IdeWsl.path(getProject(), "pom\u0000.xml"));
    }

    public void testMavenInWslNimmtDenWrapperDesProjekts() throws Exception {
        Path dir = FileUtil.createTempDirectory("wrapper", null, true).toPath();
        assertEquals("mvn", IdeWsl.mavenCommand(null));
        assertEquals("mvn", IdeWsl.mavenCommand(dir));
        Files.writeString(dir.resolve("mvnw"), "#!/bin/sh\n");
        assertEquals("./mvnw", IdeWsl.mavenCommand(dir));
        Files.createDirectories(dir.resolve("sub/mvnw"));
        assertEquals("ein Ordner namens mvnw ist kein Wrapper", "mvn", IdeWsl.mavenCommand(dir.resolve("sub")));
    }
}
