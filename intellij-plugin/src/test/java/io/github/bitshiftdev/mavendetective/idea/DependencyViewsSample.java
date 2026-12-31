package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.deps.DepNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Modul {@code app} mit je einem riskanten, einem festgelegten und einem harmlosen Konflikt samt passendem Baum. */
final class DependencyViewsSample {

    private DependencyViewsSample() {
    }

    static ModelProject files(Path tmp) throws IOException {
        ModelProject p = new ModelProject(tmp).parent("", "app", "web")
                .module("app", ModelProject.dep("org.lib:client:1.0") + ModelProject.dep("org.lib:core:1.0")
                        + ModelProject.dep("org.lib:util:5.0"))
                .module("web", ModelProject.dep("org.web:only:1"))
                .repoPom("org.lib:client:1.0", "org.lib:core:2.0", "org.lib:json:3.0", "org.lib:util:4.0")
                .repoPom("org.lib:core:1.0").repoPom("org.lib:json:2.5").repoPom("org.lib:util:5.0", "org.lib:json:3.0")
                .repoPom("org.web:only:1");
        Path pom = p.pom("app");
        String managed = "  <dependencyManagement>\n  <dependencies>\n" + ModelProject.dep("org.lib:json:2.5")
                + "  </dependencies>\n  </dependencyManagement>\n</project>";
        Files.writeString(pom, Files.readString(pom).replace("</project>", managed), StandardCharsets.UTF_8);
        return p;
    }

    static DepNode tree() {
        DepNode root = new DepNode("org.example", "app", "jar", null, "1", null);
        DepNode client = root.add(node("client", "1.0"));
        client.add(node("core", "2.0").setState(DepNode.State.CONFLICT).setRelatedVersion("1.0"));
        client.add(node("json", "2.5").setPremanagedVersion("3.0"));
        client.add(node("util", "4.0").setState(DepNode.State.CONFLICT).setRelatedVersion("5.0"));
        root.add(node("core", "1.0"));
        root.add(new DepNode("org.lib", "core", "jar", "tests", "1.0", "test"));
        DepNode util = root.add(node("util", "5.0"));
        util.add(node("json", "2.5").setPremanagedVersion("3.0").setState(DepNode.State.DUPLICATE));
        return root;
    }

    private static DepNode node(String artifactId, String version) {
        return new DepNode("org.lib", artifactId, "jar", null, version, "compile");
    }
}
