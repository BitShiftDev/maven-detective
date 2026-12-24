package io.github.bitshiftdev.mavendetective.core.pom;

import io.github.bitshiftdev.mavendetective.core.testkit.MavenReference;
import io.github.bitshiftdev.mavendetective.core.testkit.TestPom;
import io.github.bitshiftdev.mavendetective.core.testkit.TestRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;

import static io.github.bitshiftdev.mavendetective.core.pom.EffectiveModelDifferentialTest.describe;
import static io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles.module;
import static io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles.read;
import static io.github.bitshiftdev.mavendetective.core.testkit.ProjectFiles.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Differenztest für Profile: Welche gelten und was sie am Modell ändern, muss {@link ProfileContext} mit
 * {@link EffectiveModel} genauso sehen wie Mavens Model-Builder.
 */
class ProfileDifferentialTest {

    private static final String LIB_2 = "<properties><lib.version>2.0</lib.version></properties>";

    /** Bedingungen, je für sich und zu zweit kombiniert. */
    private static final String[] CONDITIONS = {
        "<activeByDefault>true</activeByDefault>", "<activeByDefault>false</activeByDefault>",
        "<jdk>17</jdk>", "<jdk>1.8</jdk>", "<jdk>!1.8</jdk>", "<jdk>!17</jdk>", "<jdk>[11,)</jdk>", "<jdk>[17,18)</jdk>",
        "<jdk>(17,)</jdk>", "<jdk>(,17]</jdk>", "<jdk>(,17.0.9]</jdk>", "<jdk>[1.8,11)</jdk>", "<jdk>[21,)</jdk>", "<jdk>[17.0.9]</jdk>",
        "<jdk>(17.0.8,17.0.9)</jdk>", "<jdk>[1.5,1.8]</jdk>", "<jdk>[x,)</jdk>", "<jdk>17.0.9</jdk>",
        "<os><family>unix</family></os>", "<os><family>windows</family></os>", "<os><family>!windows</family></os>",
        "<os><family>mac</family></os>", "<os><family>Unix</family></os>", "<os><name>linux</name></os>", "<os><name>!Linux</name></os>",
        "<os><arch>amd64</arch></os>", "<os><arch>!AMD64</arch></os>", "<os><version>6.1</version></os>",
        "<os><version>regex:6\\..*</version></os>", "<os><version>!6.1</version></os>", "<os/>",
        "<os><name>linux</name><arch>aarch64</arch></os>",
        "<property><name>ci</name></property>", "<property><name>!ci</name></property>",
        "<property><name>ci</name><value>true</value></property>", "<property><name>ci</name><value>!true</value></property>",
        "<property><name>env</name><value>prod</value></property>", "<property><name>env</name><value>!prod</value></property>",
        "<property><name>env.CI</name></property>", "<property><name>!env.CI</name></property>",
        "<property><name>env.CI</name><value>yes</value></property>", "<property><name>java.version</name><value>17.0.9</value></property>",
        "<property><name>packaging</name><value>war</value></property>", "<property><name>packaging</name><value>jar</value></property>",
        "<property><name>os.name</name></property>",
        "<file><exists>flag.txt</exists></file>", "<file><missing>flag.txt</missing></file>",
        "<file><exists>${basedir}/flag.txt</exists></file>", "<file><exists>${project.basedir}/nichts</exists></file>",
        "<file><missing>${basedir}/nichts</missing></file>", "<file><exists>${user.home}/flag.txt</exists></file>",
        "<file><exists>${basedir}/src</exists></file>", "<file><exists>${env.DIR}/flag.txt</exists></file>",
        "<file><exists></exists></file>",
    };

    @TempDir
    Path tmp;
    private TestRepository repo;
    private Path project;

    @BeforeEach
    void setUp() throws IOException {
        repo = TestRepository.at(tmp.resolve("repo"));
        project = tmp.resolve("project");
        write(project.resolve("app/flag.txt"), "x");
        Files.createDirectories(project.resolve("app/src"));
    }

    private MavenReference.Run run(String java, String os, String version) {
        MavenReference.Run r = new MavenReference.Run();
        r.system.setProperty("java.version", java);
        r.system.setProperty("os.name", os);
        r.system.setProperty("os.arch", "amd64");
        r.system.setProperty("os.version", version);
        r.system.setProperty("user.home", tmp.resolve("home").toString());
        return r;
    }

    private List<MavenReference.Run> runs() {
        List<MavenReference.Run> runs = new ArrayList<>();
        runs.add(run("17.0.9", "Linux", "6.1"));
        MavenReference.Run windows = run("1.8.0_392", "Windows 11", "10.0");
        windows.user.setProperty("ci", "true");
        windows.system.setProperty("env.CI", "yes");
        windows.system.setProperty("env.DIR", project.resolve("app").toString());
        runs.add(windows);
        MavenReference.Run mac = run("21", "Mac OS X", "14.2");
        mac.user.setProperty("env", "prod");
        mac.user.setProperty("ci", "");
        mac.inactive.add("other");
        runs.add(mac);
        MavenReference.Run explicit = run("11.0.2", "Linux", "5.4.0-77");
        explicit.active.add("other");
        explicit.system.setProperty("env", "test");
        runs.add(explicit);
        MavenReference.Run off = run("17", "Linux", "6.1");
        off.active.add("p");
        off.inactive.add("p");
        off.inactive.add("d");
        runs.add(off);
        return runs;
    }

    /** Derselbe Lauf, wie ihn {@code BuildProfiles} beschreibt. */
    private static ProfileContext context(MavenReference.Run run) {
        Map<String, String> env = new HashMap<>();
        Map<String, String> properties = new HashMap<>();
        for (String name : run.system.stringPropertyNames()) {
            if (name.startsWith("env.")) {
                env.put(name.substring(4), run.system.getProperty(name));
            } else if (name.equals("env")) {
                properties.put(name, run.system.getProperty(name));
            }
        }
        for (String name : run.user.stringPropertyNames()) {
            properties.put(name, run.user.getProperty(name));
        }
        return ProfileContext.builder().explicit(run.active, run.inactive).userProperties(properties)
                .javaVersion(run.system.getProperty("java.version"))
                .environment(env, Path.of(run.system.getProperty("user.home")))
                .os(run.system.getProperty("os.name"), run.system.getProperty("os.arch"), run.system.getProperty("os.version"))
                .build();
    }

    private void assertSameAsMaven(Path pom, MavenReference.Run run, String what) {
        boolean windowsRun = run.system.getProperty("os.name").startsWith("Windows");
        boolean windowsHost = ";".equals(System.getProperty("path.separator"));
        if (what.toLowerCase(Locale.ROOT).contains("<family>unix") && windowsRun != windowsHost) {
            return; // Maven fragt dafür den Pfadtrenner der laufenden JVM, der sich hier nicht umstellen lässt
        }
        EffectiveModel ours = new PomLocator(new ProjectPoms(project), repo.root(), context(run)).model(read(pom));
        for (PomFile p : ours.getChain()) {
            assertTrue(p.getUndecidedProfiles().isEmpty(), what + ": alles bekannt, trotzdem offen: " + p);
        }
        assertEquals(describe(MavenReference.effectiveModel(pom, repo.root(), run)), describe(ours), what);
    }

    private static TestPom app(String condition) {
        return TestPom.of("org.app", "app", "1.0").property("lib.version", "1.0").dependency("org.lib", "lib", "${lib.version}")
                .profile("p", condition, LIB_2)
                .profile("other", "", "<properties><other>x</other></properties>")
                .profile("d", "<activeByDefault>true</activeByDefault>", "<properties><by.default>x</by.default></properties>");
    }

    @Test
    void jedeBedingungWieMaven() throws IOException {
        for (String condition : CONDITIONS) {
            Path pom = module(project, app(condition));
            int i = 0;
            for (MavenReference.Run run : runs()) {
                assertSameAsMaven(pom, run, condition + ", Lauf " + i++);
            }
        }
    }

    @Test
    void zweiBedingungenMuessenBeideZutreffen() throws IOException {
        Random random = new Random(4711);
        List<MavenReference.Run> runs = runs();
        for (int i = 0; i < 300; i++) {
            String a = CONDITIONS[random.nextInt(CONDITIONS.length)];
            String b = CONDITIONS[random.nextInt(CONDITIONS.length)];
            if (a.split("[/>]", 2)[0].equals(b.split("[/>]", 2)[0])) {
                continue; // dasselbe Element zweimal ist kein gültiges Modell
            }
            Path pom = module(project, app(a + b));
            int run = random.nextInt(runs.size());
            assertSameAsMaven(pom, runs.get(run), a + b + ", Lauf " + run);
        }
    }

    interface Scenario {
        Path build(Path project, TestRepository repo) throws IOException;
    }

    private static String deps(String... entries) {
        return "<dependencies>" + String.join("", entries) + "</dependencies>";
    }

    private static String managed(String... entries) {
        return "<dependencyManagement>" + deps(entries) + "</dependencyManagement>";
    }

    private static String dep(String ga, String version, String... extra) {
        String[] p = ga.split(":");
        return "<dependency><groupId>" + p[0] + "</groupId><artifactId>" + p[1] + "</artifactId>"
                + (version == null ? "" : "<version>" + version + "</version>") + String.join("", extra) + "</dependency>";
    }

    private static final String DEFAULT = "<activeByDefault>true</activeByDefault>";

    static Stream<Arguments> scenarios() {
        return Stream.of(
                Arguments.of("Version kommt aus dem Management eines Profils", (Scenario) (dir, repo) ->
                        module(dir, TestPom.of("org.app", "app", "1.0").dependency("org.a", "a", null)
                                .profile("base", DEFAULT, managed(dep("org.a:a", "1.0")))
                                .profile("other", "", managed(dep("org.a:a", "2.0"))))),
                Arguments.of("Profil ersetzt Einträge ganz und behält ihren Platz", (Scenario) (dir, repo) ->
                        module(dir, TestPom.of("org.app", "app", "1.0")
                                .managed("org.m", "m", "1.0", "<scope>test</scope>").managed("org.n", "n", "1.0")
                                .dependency("org.a", "a", "1.0", "<scope>runtime</scope>").dependency("org.b", "b", "1.0")
                                .dependency("org.m", "m", null)
                                .profile("d", DEFAULT, managed(dep("org.m:m", "2.0")),
                                        deps(dep("org.c:c", "1.0"), dep("org.a:a", "2.0"))))),
                Arguments.of("Doppelte Einträge fallen erst durch ein Profil zusammen", (Scenario) (dir, repo) ->
                        module(dir, TestPom.of("org.app", "app", "1.0")
                                .managed("org.m", "m", "1.0").managed("org.m", "m", "2.0", "<scope>runtime</scope>")
                                .dependency("org.m", "m", null)
                                .profile("d", DEFAULT, managed(dep("org.n:n", "1.0"))))),
                Arguments.of("Profil des Parents gilt für das Kind, das Kind gewinnt", (Scenario) (dir, repo) -> {
                    write(dir.resolve("pom.xml"), TestPom.of("org.app", "root", "3.0").packaging("pom").module("app")
                            .property("a.version", "1.0").property("b.version", "1.0")
                            .managed("org.a", "a", "${a.version}").managed("org.b", "b", "${b.version}")
                            .profile("d", DEFAULT, "<properties><a.version>2.0</a.version><b.version>2.0</b.version></properties>",
                                    deps(dep("org.c:c", "1.0"))).xml());
                    return module(dir, TestPom.of(null, "app", null).parent("org.app", "root", "3.0")
                            .property("b.version", "3.0").dependency("org.a", "a", null).dependency("org.b", "b", null));
                }),
                Arguments.of("activeByDefault des Parents fällt nur durch Profile des Parents weg", (Scenario) (dir, repo) -> {
                    write(dir.resolve("pom.xml"), TestPom.of("org.app", "root", "3.0").packaging("pom").module("app")
                            .profile("d", DEFAULT, "<properties><from.default>x</from.default></properties>").xml());
                    return module(dir, TestPom.of(null, "app", null).parent("org.app", "root", "3.0")
                            .profile("other", "", "<properties><from.other>x</from.other></properties>")
                            .profile("child-default", DEFAULT, "<properties><child.default>x</child.default></properties>"));
                }),
                Arguments.of("Bedingungen des Parents im Ordner und mit dem Packaging des Moduls", (Scenario) (dir, repo) -> {
                    write(dir.resolve("pom.xml"), TestPom.of("org.app", "root", "3.0").packaging("pom").module("app")
                            .profile("file", "<file><exists>${basedir}/flag.txt</exists></file>", LIB_2)
                            .profile("jar", "<property><name>packaging</name><value>jar</value></property>",
                                    "<properties><jar>x</jar></properties>").xml());
                    return module(dir, TestPom.of(null, "app", null).parent("org.app", "root", "3.0"));
                }),
                Arguments.of("BOM-Import aus einem Profil", (Scenario) (dir, repo) -> {
                    repo.pom(TestPom.of("org.bom", "one", "1").packaging("pom").managed("org.y", "y", "1.0"));
                    repo.pom(TestPom.of("org.bom", "two", "1").packaging("pom").managed("org.y", "y", "2.0"));
                    return module(dir, TestPom.of("org.app", "app", "1.0").bom("org.bom", "one", "1").dependency("org.y", "y", null)
                            .profile("other", "", managed(dep("org.bom:two", "1", "<type>pom</type>", "<scope>import</scope>"))));
                }),
                Arguments.of("Im importierten BOM gilt -P nicht, activeByDefault schon", (Scenario) (dir, repo) -> {
                    repo.pom(TestPom.of("org.bom", "bom", "1").packaging("pom").property("y.version", "1.0")
                            .managed("org.y", "y", "${y.version}")
                            .profile("other", "", "<properties><y.version>9.0</y.version></properties>")
                            .profile("d", DEFAULT, "<properties><y.version>2.0</y.version></properties>",
                                    managed(dep("org.z:z", "1.0"))));
                    return module(dir, TestPom.of("org.app", "app", "1.0").bom("org.bom", "bom", "1")
                            .dependency("org.y", "y", null).dependency("org.z", "z", null)
                            .profile("other", "", "<properties><own>x</own></properties>"));
                }),
                Arguments.of("Bedingungen im importierten BOM", (Scenario) (dir, repo) -> {
                    repo.pom(TestPom.of("org.bom", "bom", "1").packaging("pom").property("y.version", "1.0")
                            .managed("org.y", "y", "${y.version}")
                            .profile("jdk", "<jdk>[11,)</jdk>", "<properties><y.version>2.0</y.version></properties>")
                            .profile("file", "<file><exists>${basedir}/flag.txt</exists></file>",
                                    "<properties><y.version>3.0</y.version></properties>")
                            .profile("absent", "<property><name>!nie</name></property>", managed(dep("org.z:z", "4.0"))));
                    return module(dir, TestPom.of("org.app", "app", "1.0").bom("org.bom", "bom", "1")
                            .dependency("org.y", "y", null).dependency("org.z", "z", null));
                }),
                Arguments.of("Mehrere aktive Profile: das letzte gewinnt", (Scenario) (dir, repo) ->
                        module(dir, TestPom.of("org.app", "app", "1.0").dependency("org.a", "a", "${v}")
                                .profile("other", "", "<properties><v>1</v></properties>", deps(dep("org.b:b", "1")))
                                .profile("os", "<os><family>unix</family></os>", "<properties><v>2</v></properties>", deps(dep("org.b:b", "2")))
                                .profile("jdk", "<jdk>[1.8,)</jdk>", "<properties><v>3</v></properties>", deps(dep("org.b:b", "3")))))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("scenarios")
    void inhaltWieMaven(String name, Scenario scenario) throws IOException {
        Path pom = scenario.build(project, repo);
        int i = 0;
        for (MavenReference.Run run : runs()) {
            assertSameAsMaven(pom, run, name + ", Lauf " + i++);
        }
    }
}
