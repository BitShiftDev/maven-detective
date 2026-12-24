package io.github.bitshiftdev.mavendetective.core;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pakete des Kerns hängen nur in eine Richtung voneinander ab. {@code base} (Text- und Versionswerkzeuge) und
 * {@code pom} (gelesene POMs, Reactor, effektives Modell) liegen unten; Prüfungen, Modul A und Preflight bauen darauf auf.
 *
 * <p>Gelesen wird der Quelltext ohne Kommentare: Importe und voll ausgeschriebene Namen zählen, Verweise im Javadoc nicht.
 * Das Wurzelpaket ist zweigeteilt, weil es Grundlagen ({@code Texts}, {@code Cancellation}) und den Einstieg
 * {@code BuildDoctor} enthält.
 */
class PackageDependenciesTest {

    private static final String ROOT = "io.github.bitshiftdev.mavendetective.core";
    private static final Path SOURCES = Path.of("src/main/java", ROOT.replace('.', '/'));
    private static final Pattern REFERENCE = Pattern.compile(Pattern.quote(ROOT) + "\\.(?:([a-z]+)\\.)?([A-Z]\\w*)");
    private static final Pattern COMMENT = Pattern.compile("(?s)/\\*.*?\\*/|(?m)^\\s*//.*$");
    /** Klassen des Wurzelpakets, die auf anderen Paketen aufbauen. */
    private static final Set<String> ENTRY_POINTS = Set.of("BuildDoctor");

    @Test
    void packagesHaveNoCycles() throws IOException {
        Map<String, Set<String>> graph = dependencies();
        assertTrue(graph.size() > 10, "Quelltext nicht gefunden: " + SOURCES.toAbsolutePath());
        for (String start : graph.keySet()) {
            List<String> cycle = pathBackTo(start, start, graph, new TreeSet<>());
            assertTrue(cycle.isEmpty(), "Paket-Zyklus: " + String.join(" → ", cycle));
        }
    }

    @Test
    void basePackagesOnlyUseFoundations() throws IOException {
        Map<String, Set<String>> graph = dependencies();
        assertEquals(Set.of(), without(graph.get("base"), "(root)"), "base");
        assertEquals(Set.of(), without(graph.get("pom"), "(root)", "base"), "pom");
        assertEquals(Set.of(), graph.get("(root)"), "Texts, Cancellation … im Wurzelpaket");
    }

    private static Set<String> without(Set<String> all, String... allowed) {
        Set<String> rest = new TreeSet<>(all);
        rest.removeAll(Set.of(allowed));
        return rest;
    }

    /** Weg von {@code from} zurück zu {@code target}; leer, wenn es keinen gibt. */
    private static List<String> pathBackTo(String target, String from, Map<String, Set<String>> graph, Set<String> seen) {
        for (String next : graph.getOrDefault(from, Set.of())) {
            if (next.equals(target)) {
                return List.of(from, target);
            }
            if (seen.add(next)) {
                List<String> rest = pathBackTo(target, next, graph, seen);
                if (!rest.isEmpty()) {
                    List<String> path = new ArrayList<>(List.of(from));
                    path.addAll(rest);
                    return path;
                }
            }
        }
        return List.of();
    }

    private static Map<String, Set<String>> dependencies() throws IOException {
        List<Path> files;
        try (Stream<Path> all = Files.walk(SOURCES)) {
            files = all.filter(f -> f.toString().endsWith(".java")).toList();
        }
        Map<String, Set<String>> graph = new TreeMap<>();
        for (Path file : files) {
            Path directory = SOURCES.relativize(file).getParent();
            String simpleName = file.getFileName().toString().replace(".java", "");
            String from = node(directory == null ? null : directory.toString(), simpleName);
            Set<String> targets = graph.computeIfAbsent(from, k -> new TreeSet<>());
            Matcher m = REFERENCE.matcher(COMMENT.matcher(Files.readString(file)).replaceAll(""));
            while (m.find()) {
                String to = node(m.group(1), m.group(2));
                if (!to.equals(from)) {
                    targets.add(to);
                }
            }
        }
        return graph;
    }

    private static String node(String pkg, String simpleName) {
        if (pkg != null) {
            return pkg;
        }
        return ENTRY_POINTS.contains(simpleName) ? simpleName : "(root)";
    }
}
