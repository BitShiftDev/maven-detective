package io.github.bitshiftdev.mavendetective.idea;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Beispielprojekt für Startpläne: {@code root} mit {@code core}, {@code group} ({@code g1}, {@code g2}) und {@code app}.
 * {@code outside} hat {@code root} als Parent, steht aber in keinem {@code <modules>} und ist ein eigener Build.
 */
final class SampleBuilds {

    static final Path BASE = Path.of("/work").toAbsolutePath();

    static final ReactorModule CORE = module("root/core", "core");
    static final ReactorModule G1 = module("root/group/g1", "g1");
    static final ReactorModule G2 = module("root/group/g2", "g2");
    static final ReactorModule GROUP = module("root/group", "group", G1, G2);
    static final ReactorModule APP = module("root/app", "app");
    static final ReactorModule ROOT = module("root", "root", CORE, GROUP, APP);
    static final ReactorModule OUTSIDE = module("outside", "outside");

    private SampleBuilds() {
    }

    static ReactorModule module(String directory, String artifactId, ReactorModule... modules) {
        return new ReactorModule(BASE.resolve(directory).resolve("pom.xml"), "test", artifactId, "1.0", List.of(modules));
    }

    static LaunchContext context(ReactorModule... roots) {
        return context(MavenOptions.NONE, roots);
    }

    static LaunchContext context(MavenOptions options, ReactorModule... roots) {
        return new LaunchContext(List.of(roots), Map.of(), options, "mvn", null, false);
    }

    static LaunchContext sample() {
        return context(ROOT, OUTSIDE);
    }

    static LaunchRequest request(String command, LaunchTarget target, ReactorModule... modules) {
        return new LaunchRequest(List.of(command.split(" ")), target, poms(modules));
    }

    static List<Path> poms(ReactorModule... modules) {
        List<Path> out = new ArrayList<>();
        for (ReactorModule m : modules) {
            out.add(m.pom());
        }
        return out;
    }
}
