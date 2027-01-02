package io.github.bitshiftdev.mavendetective.idea;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Jedes Modul hat ein Profil {@code nur…} mit seinem Namen, {@code app} braucht {@code core}. Was Maven 3.9.11 und
 * 4.0.0-rc-7 zu diesen Befehlen sagen, ist auf der Kommandozeile gemessen.
 */
class BuiltModulesTest {

    private static final List<ReactorModule> MODULES = SampleBuilds.ROOT.withDescendants();

    private static KnownProfiles profiles() {
        Map<Path, KnownProfiles.Module> modules = new HashMap<>();
        List<String> all = new ArrayList<>(List.of("nirgends"));
        for (ReactorModule m : MODULES) {
            String own = "nur" + m.artifactId();
            all.add(own);
            modules.put(m.pom(), new KnownProfiles.Module(new TreeSet<>(List.of(own, "nurroot")),
                    m == SampleBuilds.APP ? Set.of(SampleBuilds.CORE.pom(), SampleBuilds.ROOT.pom()) : Set.of()));
        }
        return new KnownProfiles(all, modules);
    }

    private static LaunchPlan.Ready plan(String command, LaunchTarget target, LaunchContext ide) {
        return assertInstanceOf(LaunchPlan.Ready.class, LaunchPlanner.plan(SampleBuilds.request(command, target, SampleBuilds.APP), ide));
    }

    /** Namen der Module; {@code null}: nicht sicher. */
    private static String built(String command, LaunchTarget target, LaunchContext ide) {
        Set<ReactorModule> built = BuiltModules.of(plan(command, target, ide), ide, profiles());
        if (built == null) {
            return null;
        }
        Set<String> out = new TreeSet<>();
        for (ReactorModule m : built) {
            out.add(m.artifactId());
        }
        return String.join(" ", out);
    }

    @ParameterizedTest
    @CsvSource({"MODULE, app", "WITH_REQUIRED, app core root", "WITH_DEPENDENTS, app", "ROOT, app core g1 g2 group root"})
    void targetDecides(LaunchTarget target, String modules) {
        assertEquals(modules, built("verify", target, SampleBuilds.sample()));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "verify -pl :core | core",
            "verify -pl core | core",
            "verify -pl core/pom.xml | core",
            "verify -pl ./app/../core | core",
            "verify --projects=test:core | core",
            "verify -pl :core,:g1 | core g1",
            "verify -pl :core -pl :g1 | core g1",
            "verify -pl :group | g1 g2 group",
            "verify -pl :group -N | group",
            "verify -pl :app -am | app core root",
            "verify -pl :core -amd | app core",
            "verify -pl :core --also-make-dependents | app core",
            "verify -am | app core root",
            "verify -f core | core",
            "verify -f core/pom.xml | core",
            "verify --file=group | g1 g2 group",
            "verify -fcore | core",
            "verify -N | app"})
    void commandDecidesWhereItSaysMore(String command, String modules) {
        assertEquals(modules, built(command, LaunchTarget.MODULE, SampleBuilds.sample()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"verify -pl !:core", "verify -pl -:core", "verify -pl ?:core", "verify -pl :nope", "verify -pl other:core",
            "verify -rf :app", "verify -r", "verify -f core -am", "verify -f core -pl :core", "verify -f nope", "verify -N -am",
            "verify -s mine.xml", "verify -gs=mine.xml", "-af goals.txt"})
    void uncertainSelectionSaysNothing(String command) {
        assertNull(built(command, LaunchTarget.MODULE, SampleBuilds.sample()));
    }

    @Test
    void nonRecursiveSettingOfTheIdeCounts() {
        MavenOptions options = new MavenOptions(false, Map.of(), false, false, true, false, false, null, "", "");
        assertEquals("root", built("verify", LaunchTarget.ROOT, SampleBuilds.context(options, SampleBuilds.ROOT)));
    }

    @ParameterizedTest
    @CsvSource({"-pl :core,", "-N,", "-s x.xml,", "-T 2, app"})
    void selectionInMavenConfigIsUncertain(String file, String modules) {
        LaunchContext ide = new LaunchContext(List.of(SampleBuilds.ROOT), Map.of(), MavenOptions.NONE, "mvn", null, false,
                Map.of(SampleBuilds.ROOT.pom(), List.of(file.split(" "))));
        assertEquals(modules, built("verify", LaunchTarget.MODULE, ide));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
            "nurcore | MODULE | nurcore",
            "!nurcore | MODULE | nurcore",
            "nurcore | WITH_REQUIRED | -",
            "nurcore | WITH_DEPENDENTS | nurcore",
            "nurcore | ROOT | -",
            "nurroot,nurapp | MODULE | -",
            "nurg1,nurcore,nurapp | MODULE | nurg1,nurcore",
            "?nurcore | MODULE | -",
            "unbekannt | MODULE | -"})
    void profileOfAnotherModuleIsMissing(String ids, LaunchTarget target, String missing) {
        LaunchPlan.Ready plan = plan("verify -P" + ids, target, SampleBuilds.sample());
        List<String> out = profiles().missingIn(BuiltModules.of(plan, SampleBuilds.sample(), profiles()), plan.profiles().keySet());
        assertEquals(missing == null ? List.of() : List.of(missing.split(",")), out);
    }

    @Test
    void moduleTheIdeCouldNotReadSaysNothing() {
        KnownProfiles some = new KnownProfiles(List.of("nurcore"), Map.of());
        assertEquals(List.of(), some.missingIn(List.of(SampleBuilds.APP), List.of("nurcore")));
        LaunchPlan.Ready plan = plan("verify", LaunchTarget.WITH_REQUIRED, SampleBuilds.sample());
        assertNull(BuiltModules.of(plan, SampleBuilds.sample(), some));
    }

    // ---- Was ein Modul braucht ---------------------------------------------------------------

    private static KnownProfiles.Source source(Path dir, String artifactId, Path parent, String content) throws IOException {
        Path pom = Files.createDirectories(dir.resolve(artifactId)).resolve("pom.xml");
        Files.writeString(pom, "<project><parent><artifactId>p</artifactId></parent><artifactId>" + artifactId + "</artifactId>" + content + "</project>");
        return new KnownProfiles.Source(pom, artifactId, parent, Set.of(), Set.of());
    }

    private static String dependency(String artifactId) {
        return "<dependencies><dependency><groupId>g</groupId><artifactId>" + artifactId + "</artifactId></dependency></dependencies>";
    }

    private static Set<String> needs(KnownProfiles profiles, KnownProfiles.Source of) {
        Set<Path> needs = profiles.modules().get(of.pom()).needs();
        if (needs == null) {
            return null;
        }
        Set<String> out = new TreeSet<>();
        for (Path p : needs) {
            out.add(p.getParent().getFileName().toString());
        }
        return out;
    }

    @Test
    void needsAlsoCountFromInactiveProfilesAndParents(@TempDir Path dir) throws IOException {
        KnownProfiles.Source a = source(dir, "a", null, "");
        KnownProfiles.Source b = source(dir, "b", null, "");
        KnownProfiles.Source plugin = source(dir, "plugin", null, "");
        KnownProfiles.Source bom = source(dir, "bom", null, "");
        KnownProfiles.Source parent = source(dir, "parent", null,
                "<dependencyManagement>" + dependency("bom") + "</dependencyManagement><profiles><profile>" + dependency("a") + "</profile></profiles>");
        KnownProfiles.Source child = source(dir, "child", parent.pom(),
                "<build><plugins><plugin><artifactId>plugin</artifactId></plugin></plugins></build>");
        KnownProfiles.Source open = source(dir, "open", null, dependency("${which}"));
        KnownProfiles.Source ofIde = new KnownProfiles.Source(a.pom(), "a", null, Set.of(), Set.of("b", "guava"));
        KnownProfiles profiles = KnownProfiles.of(List.of(), List.of(ofIde, b, plugin, bom, parent, child, open));
        assertEquals(Set.of("b"), needs(profiles, a));
        assertEquals(Set.of(), needs(profiles, b));
        assertEquals(Set.of("a"), needs(profiles, parent));
        assertEquals(Set.of("a", "parent", "plugin"), needs(profiles, child));
        assertNull(needs(profiles, open));
    }

    @Test
    void profilesOfTheParentCount(@TempDir Path dir) throws IOException {
        KnownProfiles.Source parent = new KnownProfiles.Source(source(dir, "parent", null, "").pom(), "parent", null, Set.of("up"), Set.of());
        KnownProfiles.Source child = new KnownProfiles.Source(source(dir, "child", null, "").pom(), "child", parent.pom(), Set.of("own"), Set.of());
        KnownProfiles profiles = KnownProfiles.of(List.of("up", "own"), List.of(child, parent));
        assertEquals(Set.of("up", "own"), profiles.modules().get(child.pom()).ids());
        assertEquals(Set.of("up"), profiles.modules().get(parent.pom()).ids());
    }

    @Test
    void profilesOfAParentInTheRepository(@TempDir Path repository) throws IOException {
        Path up = Files.createDirectories(repository.resolve("org/ext/up/1")).resolve("up-1.pom");
        Path top = Files.createDirectories(repository.resolve("org/ext/top/2")).resolve("top-2.pom");
        Files.writeString(up, "<project><parent><groupId>org.ext</groupId><artifactId>top</artifactId><version>2</version></parent>"
                + "<artifactId>up</artifactId><profiles><profile><id>one</id></profile></profiles></project>");
        assertNull(KnownProfiles.ofParent(repository, "org.ext", "up", "1"));
        Files.writeString(top, "<project><artifactId>top</artifactId><profiles><profile><id>two</id></profile></profiles></project>");
        assertEquals(Set.of("one", "two"), KnownProfiles.ofParent(repository, "org.ext", "up", "1"));
        assertNull(KnownProfiles.ofParent(repository, "org.ext", "up", null));
    }

    @Test
    void unreadablePomLeavesNeedsOpen(@TempDir Path dir) throws IOException {
        KnownProfiles.Source broken = source(dir, "broken", null, "<");
        KnownProfiles.Source child = source(dir, "child", broken.pom(), "");
        KnownProfiles.Source orphan = source(dir, "orphan", dir.resolve("unknown/pom.xml"), "");
        KnownProfiles profiles = KnownProfiles.of(List.of(), List.of(broken, child, orphan));
        assertNull(needs(profiles, broken));
        assertNull(needs(profiles, child));
        assertNull(profiles.modules().get(orphan.pom()));
    }
}
