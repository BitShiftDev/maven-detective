package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.idea.maven.project.BundledMaven3;
import org.jetbrains.idea.maven.project.MavenGeneralSettings;
import org.jetbrains.idea.maven.project.MavenInSpecificPath;
import org.jetbrains.idea.maven.server.MavenDistributionsCache;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/**
 * Popup mit Plugins: {@code app} verwendet {@code org.demo:stamp-maven-plugin}. Das lokale Repository ist leer bis auf
 * das, was ein Test hineinlegt, und die IDE importiert offline.
 */
abstract class GoalPluginTestCase extends GoalPopupTestCase {

    static final String STAMP = "org.demo:stamp-maven-plugin";

    @Override
    boolean importsOnSetUp() {
        return false;
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        MavenGeneralSettings general = general();
        general.setLocalRepository(repo.toString());
        general.setWorkOffline(true);
    }

    /** Das falsche Maven kann nicht importieren; das mitgelieferte liest die Plugins aus den POMs. */
    @Override
    void sync(int modules) {
        general().setMavenHomeType(BundledMaven3.INSTANCE);
        super.sync(modules);
        general().setMavenHomeType(new MavenInSpecificPath(maven.toString()));
        MavenDistributionsCache.getInstance(getProject()).cleanCaches();
    }

    /** Legt das Plugin ins lokale Repository, wie Maven es ablegt. */
    Path install(String artifactId, String version, String prefix, String... goals) throws IOException {
        repoPom("org.demo", artifactId, version);
        Path jar = artifactDir("org.demo", artifactId, version).resolve(artifactId + "-" + version + ".jar");
        StringBuilder mojos = new StringBuilder();
        for (String goal : goals) {
            mojos.append("<mojo><goal>").append(goal).append("</goal></mojo>");
        }
        try (OutputStream out = Files.newOutputStream(jar); JarOutputStream zip = new JarOutputStream(out)) {
            zip.putNextEntry(new JarEntry("META-INF/maven/plugin.xml"));
            zip.write("""
                    <plugin><groupId>org.demo</groupId><artifactId>%s</artifactId><version>%s</version><goalPrefix>%s</goalPrefix>
                    <mojos>%s</mojos></plugin>
                    """.formatted(artifactId, version, prefix, mojos).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return jar;
    }

    /** Trägt das Plugin in die POM eines Moduls ein; {@code version} darf {@code null} sein. */
    VirtualFile use(String directory, String artifactId, String version) throws IOException {
        String pom = Files.readString(pom(directory));
        String plugin = "<build><plugins><plugin><groupId>org.demo</groupId><artifactId>" + artifactId + "</artifactId>"
                + (version == null ? "" : "<version>" + version + "</version>") + "</plugin></plugins></build>";
        return write(pom(directory), pom.replaceAll("<build>.*</build>", "").replace("</project>", plugin + "</project>"));
    }
}
