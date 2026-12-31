package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.util.text.StringUtil;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleClasspath;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Größe der JARs im Classpath eines Moduls. Liest nur lokale Dateien; gehört in den Hintergrund. */
final class JarSizes {

    private static final long MISSING = -1;

    /** Bytes je {@link ModuleConflicts#key}; ohne Eintrag gibt es keine Größe, etwa für Klassenordner. */
    private final Map<String, Long> bytes = new HashMap<>();

    private JarSizes() {
    }

    static @NotNull JarSizes read(@NotNull ModuleClasspath classpath, @NotNull Cancellation cancellation) {
        JarSizes out = new JarSizes();
        for (ModuleClasspath.Entry e : classpath.getEntries()) {
            cancellation.check();
            Path file = e.getFile();
            if (e.isSelf() || file != null && Files.isDirectory(file)) {
                continue;
            }
            String key = ModuleConflicts.key(new DepNode(e.getGroupId(), e.getArtifactId(), e.getType(), e.getClassifier(), null, null));
            out.bytes.put(key, size(file));
        }
        return out;
    }

    private static long size(@Nullable Path file) {
        if (file == null) {
            return MISSING;
        }
        try {
            return Files.size(file);
        } catch (IOException ignored) {
            return MISSING;   // zwischen Suche und Lesen gelöscht
        }
    }

    /** Größe oder dass die Datei fehlt; {@code null} für Einträge ohne eigenes JAR im Classpath. */
    @Nls @Nullable String text(@NotNull DepNode node) {
        Long size = node.getState() == DepNode.State.INCLUDED ? bytes.get(ModuleConflicts.key(node)) : null;
        if (size == null) {
            return null;
        }
        return size == MISSING ? MavenDetectiveBundle.message("views.size.missing") : StringUtil.formatFileSize(size);
    }
}
