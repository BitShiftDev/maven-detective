package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.wsl.WSLCommandLineOptions;
import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.util.io.FileUtil;
import io.github.bitshiftdev.mavendetective.core.deps.PomFetcher;
import io.github.bitshiftdev.mavendetective.core.env.Host;
import io.github.bitshiftdev.mavendetective.core.env.PathMapper;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Projekt in WSL, IDE unter Windows: Maven läuft in der Distribution und schreibt Linux-Pfade ins Log, die IDE liest
 * dieselben Dateien als {@code \\wsl.localhost\<Distribution>\…}. Einzige Stelle mit der WSL-API der Plattform
 * ({@code com.intellij.execution.wsl}, öffentlich und nicht als intern markiert – anders als die Pfad-Funktionen der
 * EEL-API in 2025.3). Unter Linux und macOS und für Projekte auf einem Windows-Laufwerk gilt {@link Host#local()}.
 */
public final class IdeWsl {

    private static final Logger LOG = Logger.getInstance(IdeWsl.class);
    private static final String WRAPPER = "mvnw";

    /**
     * Host je Distribution (Schlüssel: ihr Name). Umgebung und Home holt die Plattform über einen Prozess in WSL, deshalb
     * gemerkt; höchstens ein Eintrag je installierter Distribution, geleert mit {@link IdeCaches#clear()}.
     */
    private static final Map<String, Host> HOSTS = new ConcurrentHashMap<>();

    private IdeWsl() {
    }

    /** Distribution, in der das Projekt liegt; {@code null} außerhalb von Windows oder für Projekte auf einem Laufwerk. */
    static @Nullable WSLDistribution distribution(@NotNull Project project) {
        if (!SystemInfo.isWindows) {
            return null;
        }
        String base = project.getBasePath();
        WslPath wsl = base == null ? null : WslPath.parseWindowsUncPath(FileUtil.toSystemDependentName(base));
        return wsl == null ? null : wsl.getDistribution();
    }

    /**
     * Wo Maven für dieses Projekt läuft: für ein Projekt in WSL Home und Login-Umgebung der Distribution samt
     * Pfad-Übersetzung, sonst {@link Host#local()}. Startet beim ersten Aufruf je Distribution Prozesse in WSL –
     * nicht auf dem EDT aufrufen.
     */
    static @NotNull Host host(@NotNull Project project) {
        WSLDistribution d = distribution(project);
        if (d == null) {
            return Host.local();
        }
        Host known = HOSTS.get(d.getMsId());
        if (known != null) {
            return known;
        }
        Host loaded = load(d);
        if (loaded.getUserHome() != null) {   // WSL nicht erreichbar: nicht merken, beim nächsten Mal erneut fragen
            HOSTS.put(d.getMsId(), loaded);
        }
        return loaded;
    }

    /**
     * Home und Umgebung holt die Plattform über {@code runBlockingCancellable}; seit 2026.x verlangt das einen
     * Indicator oder Job im Thread, ein Pool-Thread hat keinen. Läuft der Aufruf schon unter einem Indicator, gilt
     * dieser, damit der Abbruch des Aufrufers greift; sonst ein eigener.
     */
    private static Host load(WSLDistribution d) {
        if (ProgressManager.getGlobalProgressIndicator() != null) {
            return loadNow(d);
        }
        return ProgressManager.getInstance().runProcess(() -> loadNow(d), new EmptyProgressIndicator());
    }

    private static Host loadNow(WSLDistribution d) {
        Map<String, String> env = null;
        String home = null;
        try {
            env = d.getEnvironment();
            home = d.getUserHome();
            d.getMntRoot();   // einmal auflösen: später übersetzt paths() /mnt/c/… ohne Prozess, auch auf dem EDT
        } catch (ProcessCanceledException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Maven Detective: Umgebung der WSL-Distribution " + d.getMsId() + " nicht lesbar", e);
        }
        Path userHome = home == null ? null : toPath(d.getWindowsPath(home));
        return new Host(userHome, env == null ? Map.of() : env, paths(d), false);
    }

    /**
     * Übersetzung der Pfade, wie Maven sie im Projekt schreibt; {@link PathMapper#NONE}, wenn es nicht in WSL liegt.
     * Ohne Prozess (nur Text) – darf auf dem EDT laufen.
     */
    static @NotNull PathMapper paths(@NotNull Project project) {
        WSLDistribution d = distribution(project);
        return d == null ? PathMapper.NONE : paths(d);
    }

    /**
     * Linux-Pfade ({@code /home/…}, {@code /mnt/c/…}) werden zu Pfaden unter Windows; UNC-Pfade nur, wenn sie in
     * derselben Distribution liegen. Alles andere (fremde Netzwerkpfade, Windows-Pfade) bleibt unübersetzt und
     * damit den üblichen Regeln überlassen.
     */
    private static PathMapper paths(WSLDistribution d) {
        return text -> {
            if (text.startsWith("/") && !text.startsWith("//")) {
                return toPath(d.getWindowsPath(text));
            }
            WslPath wsl = WslPath.parseWindowsUncPath(text);
            return wsl != null && wsl.getDistributionId().equalsIgnoreCase(d.getMsId()) ? toPath(text) : null;
        };
    }

    /**
     * Pfad für einen Link oder Quick-Fix: übersetzt, wenn das Projekt in WSL liegt, sonst wie geschrieben (ohne
     * Leerraum am Rand, wie in WSL); {@code null}, wenn er hier kein gültiger Pfad ist.
     */
    public static @Nullable Path path(@NotNull Project project, @NotNull String text) {
        String trimmed = text.trim();
        Path mapped = paths(project).map(trimmed);
        return mapped != null ? mapped : toPath(trimmed);
    }

    /** Startet Maven in der Distribution des Projekts; {@code null}, wenn es nicht in WSL liegt. */
    static @Nullable PomFetcher.Launcher launcher(@NotNull Project project) {
        WSLDistribution d = distribution(project);
        return d == null ? null : new WslLauncher(project, d);
    }

    /** Maven-Aufruf in WSL: der Wrapper des Projekts, sonst {@code mvn} aus dem PATH der Login-Shell. */
    static @NotNull String mavenCommand(@Nullable Path projectRoot) {
        return projectRoot != null && Files.isRegularFile(projectRoot.resolve(WRAPPER)) ? "./" + WRAPPER : "mvn";
    }

    static void clear() {
        HOSTS.clear();
    }

    private static @Nullable Path toPath(@Nullable String text) {
        if (text == null) {
            return null;
        }
        try {
            return Paths.get(text);
        } catch (InvalidPathException e) {
            return null;
        }
    }

    /** Startet über {@link WSLDistribution#patchCommandLine}: ein Login-Shell in WSL, Arbeitsverzeichnis dort. */
    private static final class WslLauncher implements PomFetcher.Launcher {
        private final Project project;
        private final WSLDistribution distribution;

        WslLauncher(Project project, WSLDistribution distribution) {
            this.project = project;
            this.distribution = distribution;
        }

        @Override
        public String pathArgument(Path path) {
            String linux = distribution.getWslPath(path);
            return linux != null ? linux : path.toString();
        }

        @Override
        public Process start(List<String> command, @Nullable Path directory, @Nullable Map<String, String> environment)
                throws IOException {
            GeneralCommandLine cl = new GeneralCommandLine(command).withRedirectErrorStream(true);
            if (environment != null) {
                cl.withEnvironment(environment);
            }
            WSLCommandLineOptions options = new WSLCommandLineOptions().setExecuteCommandInLoginShell(true);
            if (directory != null) {
                options.setRemoteWorkingDirectory(pathArgument(directory));
            }
            try {
                return distribution.patchCommandLine(cl, project, options).createProcess();
            } catch (ExecutionException e) {
                throw new IOException(e.getMessage(), e);
            }
        }
    }
}
