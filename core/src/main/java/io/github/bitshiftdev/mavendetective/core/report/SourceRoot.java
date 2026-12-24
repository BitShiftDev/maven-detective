package io.github.bitshiftdev.mavendetective.core.report;

import io.github.bitshiftdev.mavendetective.core.check.Text;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * Wurzel des Repositorys, relativ zu der CI-Systeme Dateien nennen: das nächste Verzeichnis mit {@code .git} ab dem
 * Projekt aufwärts, sonst das Projekt selbst. Übersetzt auch Pfade aus einem Log, das auf einem anderen Rechner entstand.
 */
final class SourceRoot {

    private static final Pattern SEPARATOR = Pattern.compile("[\\\\/]+");
    /** {@code settings.xml} und Artifacts unter {@code ~/.m2}, auch die eines anderen Rechners. */
    private static final Pattern LOCAL_REPOSITORY = Pattern.compile("[\\\\/]\\.m2[\\\\/]");

    /** {@code null}, wenn das Projektverzeichnis unbekannt ist. */
    private final Path project;
    private final Path root;

    private SourceRoot(Path project, Path root) {
        this.project = project;
        this.root = root;
    }

    static SourceRoot of(Path project) {
        if (project == null) {
            return new SourceRoot(null, null);
        }
        Path start = project.toAbsolutePath().normalize();
        for (Path p = start; p != null; p = p.getParent()) {
            // in einem Worktree oder Submodul ist .git eine Datei
            if (Files.exists(p.resolve(".git"))) {
                return new SourceRoot(start, p);
            }
        }
        return new SourceRoot(start, start);
    }

    /**
     * {@code file} als URI relativ zur Wurzel, oder {@code null}, wenn die Datei nicht zum Projekt gehört
     * ({@code settings.xml}, lokales Repository). Liegt der Pfad auf einem anderen Rechner, zählt das längste Ende, das
     * es im Projekt oder unter der Wurzel gibt: {@code /home/runner/work/shop/shop/api/pom.xml} → {@code api/pom.xml}.
     */
    String relativeUri(String file) {
        if (root == null || LOCAL_REPOSITORY.matcher(file).find()) {
            return null;
        }
        Path here = Text.localPath(file);
        if (here != null && here.isAbsolute() && !here.normalize().startsWith(root) && Files.exists(here)) {
            return null;   // eine Datei dieses Rechners außerhalb des Projekts, z. B. die globale settings.xml
        }
        String[] names = SEPARATOR.split(file.trim());
        String inRoot = longestExistingEnd(root, names);
        if (inRoot != null) {
            return inRoot;
        }
        return root.equals(project) ? null : longestExistingEnd(project, names);
    }

    /** Datei im Projektverzeichnis als URI, auch wenn es sie nicht gibt. */
    String projectUri(String name) {
        return root == null ? name : uri(project.resolve(name));
    }

    private String longestExistingEnd(Path base, String[] names) {
        String basePath = base.toString().replace('\\', '/') + "/";
        String wanted = String.join("/", names);
        if (wanted.startsWith(basePath)) {
            return existing(base, wanted.substring(basePath.length()));
        }
        for (int from = 0; from < names.length; from++) {
            StringBuilder end = new StringBuilder();
            for (int i = from; i < names.length; i++) {
                end.append(i > from ? "/" : "").append(names[i]);
            }
            String found = existing(base, end.toString());
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** URI von {@code relative} unter {@code base}, wenn dort eine Datei liegt; der Pfad bleibt immer unter der Wurzel. */
    private String existing(Path base, String relative) {
        if (relative.isEmpty() || relative.startsWith("/") || relative.indexOf(':') >= 0) {
            return null;   // absolut, Laufwerk oder Netzwerkpfad: resolve() verließe das Projekt
        }
        try {
            Path p = base.resolve(relative).normalize();
            return p.startsWith(base) && Files.isRegularFile(p) ? uri(p) : null;
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private String uri(Path file) {
        String relative = root.relativize(file).toString().replace('\\', '/');
        try {
            return new URI(null, null, "/" + relative, null).toASCIIString().substring(1);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Kein gültiger Pfad: " + file, e);
        }
    }
}
