package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.Secrets;
import io.github.bitshiftdev.mavendetective.core.deps.PomFetcher;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;

/** Lädt ein Plugin mit Maven ins lokale Repository. Nur aufrufen, wenn der Nutzer das gerade verlangt hat. */
final class PluginDownload {

    private static final Logger LOG = Logger.getInstance(PluginDownload.class);

    static final long TIMEOUT_SECONDS = 900;
    /** Was Maven sonst noch sagt, steht im Log der IDE. */
    private static final int MAX_ERROR_CHARS = 300;
    /** Welches Goal Maven dafür ausgeführt hat, sagt dem Nutzer nichts; die Ursache steht dahinter. */
    private static final Pattern PREFIX =
            Pattern.compile("^\\[ERROR]\\s*(?:Failed to execute goal \\S+ \\([^)]*\\) on project [^:]+: )?");

    private PluginDownload() {
    }

    /**
     * Wartet, bis Maven fertig ist; nicht auf dem EDT aufrufen.
     *
     * @return warum es nicht ging; {@code null}: geladen
     */
    static @Nls @Nullable String run(@NotNull Project project, @NotNull PluginId plugin, @NotNull Cancellation check) {
        PomFetcher.Maven maven = IdeMaven.mavenForDownloads(project).localRepo(IdeMaven.localRepository(project));
        String coordinates = plugin.version() == null ? plugin.ga() + ":RELEASE" : plugin.coordinates();
        PomFetcher.Outcome outcome;
        try {
            outcome = PomFetcher.fetchPlugin(maven, coordinates, IdeMaven.pluginRepositories(project, plugin), check, TIMEOUT_SECONDS);
        } catch (IOException e) {
            return MavenDetectiveBundle.message("goal.download.failed", plugin.artifactId(), Secrets.mask(String.valueOf(e.getMessage())));
        }
        if (outcome.isOk()) {
            return null;
        }
        LOG.info("Maven Detective: " + coordinates + " nicht geladen\n" + Secrets.mask(String.join("\n", outcome.getOutput())));
        return MavenDetectiveBundle.message("goal.download.failed", plugin.artifactId(), reason(outcome.errors()));
    }

    private static String reason(List<String> errors) {
        String first = errors.isEmpty() ? "" : errors.get(0);
        String text = Secrets.mask(PREFIX.matcher(first).replaceFirst("").trim());
        return text.length() <= MAX_ERROR_CHARS ? text : text.substring(0, MAX_ERROR_CHARS) + "…";
    }
}
