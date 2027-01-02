package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Argumente aus {@code .mvn/maven.config}, die Maven jedem Befehl mitgibt. */
final class MavenConfigFile {

    private static final Logger LOG = Logger.getInstance(MavenConfigFile.class);

    private MavenConfigFile() {
    }

    /**
     * Liest die Datei, die für einen Start in diesem Ordner gilt; leer, wenn es keine gibt. Maven sucht {@code .mvn} auch in
     * den Ordnern darüber und nimmt das erste.
     */
    static @NotNull List<String> arguments(@NotNull Path directory) {
        for (Path d = directory; d != null; d = d.getParent()) {
            if (Files.isDirectory(d.resolve(".mvn"))) {
                Path file = d.resolve(".mvn").resolve("maven.config");
                return Files.isRegularFile(file) ? read(file) : List.of();
            }
        }
        return List.of();
    }

    /** Seit Maven 3.9 steht je Zeile ein Argument, vorher trennten auch Leerzeichen; beides ist so zu lesen. */
    private static List<String> read(Path file) {
        List<String> out = new ArrayList<>();
        try {
            for (String line : new String(Files.readAllBytes(file), StandardCharsets.UTF_8).split("\\R")) {
                if (!line.startsWith("#")) {
                    out.addAll(TypedCommand.of(line).arguments());
                }
            }
        } catch (IOException e) {
            LOG.warn("Maven Detective: " + file + " nicht lesbar", e);
        }
        return out;
    }
}
