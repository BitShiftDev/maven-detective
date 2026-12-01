package io.github.bitshiftdev.mavendetective.core.deps;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verzeichnisse ({@code target/classes}) werden gecacht, Änderungen aber bemerkt. */
class JarIndexTest {

    @TempDir
    Path tmp;

    private Path classFile(Path dir, String name, String content) throws Exception {
        Path f = dir.resolve(name.replace('.', '/') + ".class");
        Files.createDirectories(f.getParent());
        Files.writeString(f, content);
        return f;
    }

    @Test
    void verzeichnisWirdNurBeiAenderungNeuGelesen() throws Exception {
        Path classes = Files.createDirectories(tmp.resolve("classes"));
        Path a = classFile(classes, "org.x.A", "a");
        classFile(classes, "org.x.B", "b");
        JarIndex index = new JarIndex();

        JarIndex.Contents first = index.read(classes);
        assertEquals(List.of("org.x.A", "org.x.B"), JarIndex.names(first));
        assertSame(first, index.read(classes), "unverändert: derselbe Inhalt aus dem Cache");

        long crcBefore = first.crc("org.x.A");
        Files.writeString(a, "geändert");
        Files.setLastModifiedTime(a, FileTime.fromMillis(Files.getLastModifiedTime(a).toMillis() + 5000));
        JarIndex.Contents changed = index.read(classes);
        assertNotEquals(crcBefore, changed.crc("org.x.A"));

        classFile(classes, "org.x.C", "c");
        assertTrue(index.read(classes).contains("org.x.C"));
    }

    @Test
    void sichtJeLaufLiestJedesVerzeichnisEinmal() throws Exception {
        Path classes = Files.createDirectories(tmp.resolve("classes"));
        classFile(classes, "org.x.A", "a");
        JarIndex run = new JarIndex().forRun();
        JarIndex.Contents once = run.read(classes);
        classFile(classes, "org.x.B", "b");
        assertSame(once, run.read(classes), "innerhalb eines Laufs zählt der erste Stand");
    }

    @Test
    void hatKlassenEndetBeimErstenFund() throws Exception {
        Path empty = Files.createDirectories(tmp.resolve("empty/META-INF"));
        Files.writeString(empty.resolve("MANIFEST.MF"), "x");
        assertFalse(new JarIndex().hasClasses(tmp.resolve("empty")));
        Path classes = Files.createDirectories(tmp.resolve("classes"));
        classFile(classes, "org.x.A", "a");
        assertTrue(new JarIndex().hasClasses(classes));
    }

    @Test
    void readingThroughNioGivesTheSameContentsAsZipFile() throws Exception {
        Path jar = tmp.resolve("lib.jar");
        try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String name : List.of("org/x/B.class", "org/x/A.class", "org/x/A$Inner.class", "module-info.class",
                    "META-INF/services/org.x.Spi", "META-INF/versions/11/org/x/A.class", "readme.txt")) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(name.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }

        JarIndex.Contents viaZipFile = JarIndex.readJarViaZipFile(jar);
        JarIndex.Contents viaNio = JarIndex.readJarViaNio(jar);

        assertEquals(List.of("org.x.A", "org.x.B"), JarIndex.names(viaNio));
        assertEquals(JarIndex.names(viaZipFile), JarIndex.names(viaNio));
        assertEquals(viaZipFile.crc("org.x.A"), viaNio.crc("org.x.A"));
        assertEquals(viaZipFile.crc("org.x.B"), viaNio.crc("org.x.B"));
        assertEquals(viaZipFile.getServices(), viaNio.getServices());
    }

    @Test
    void onlyWslRootsAreReadThroughNio() {
        assertTrue(JarIndex.isWslRoot("\\\\wsl.localhost\\Ubuntu\\"));
        assertTrue(JarIndex.isWslRoot("\\\\WSL$\\Debian\\"));
        assertFalse(JarIndex.isWslRoot("\\\\server\\share\\"));
        assertFalse(JarIndex.isWslRoot("C:\\"));
        assertFalse(JarIndex.isWslRoot("/"));
        assertFalse(JarIndex.isWslRoot(null));
    }
}
