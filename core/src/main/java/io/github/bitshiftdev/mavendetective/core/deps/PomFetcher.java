package io.github.bitshiftdev.mavendetective.core.deps;

import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.Texts;
import io.github.bitshiftdev.mavendetective.core.io.TextFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lädt POMs, die für eine Upgrade-Simulation lokal fehlen – <b>nur auf ausdrücklichen Wunsch</b>
 * (CLI {@code --fetch}, Knopf in der IDE); alles andere in Modul A geht nie ins Netz.
 *
 * <p>Dazu entsteht in einem temporären Verzeichnis eine POM, die die fehlenden Koordinaten als
 * {@code type=pom} deklariert, und Maven sammelt deren Baum mit {@code dependency:collect}. Das lädt
 * nur POMs (keine JARs), auch die der transitiven Dependencies und Parents. Die
 * {@code <repositories>} der Projekt-POMs werden übernommen, das lokale Repository explizit gesetzt. Auf demselben Weg
 * kommt ein einzelnes Plugin ({@link #fetchPlugin}).
 */
public final class PomFetcher {

    /** Feste Plugin-Version: ohne sie hinge das Ergebnis vom Metadaten-Stand im Repository ab. */
    private static final String PLUGIN = "org.apache.maven.plugins:maven-dependency-plugin:3.8.1:";
    public static final String GOAL = PLUGIN + "collect";
    private static final String GET = PLUGIN + "get";
    private static final Pattern HELP = Pattern.compile(" -> \\[Help \\d+\\]\\s*$");

    /** Version nur aus Zeichen, die in Versionen und Bereichen vorkommen – nichts, was XML bildet. */
    private static final Pattern GAV = Pattern.compile("^([\\w.\\-]+):([\\w.\\-]+):([\\w.\\-+\\[\\](),]+)(\\s.*)?$");
    private static final Pattern COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern REPOSITORIES = Pattern.compile("<repositories>(.*?)</repositories>", Pattern.DOTALL);
    private static final Pattern REPOSITORY = Pattern.compile("<repository>.*?</repository>", Pattern.DOTALL);
    private static final Pattern ID = Pattern.compile("<id>\\s*([^<]+?)\\s*</id>");
    private static final int TAIL = 40;

    /**
     * Startet Maven. Lokal über {@link ProcessBuilder} ({@link #LOCAL}); die IDE startet Maven für ein Projekt in WSL
     * dort, und dann sieht der Prozess Pfade anders als diese JVM.
     */
    public interface Launcher {

        /** Pfad dieser JVM so, wie ihn der gestartete Prozess als Argument versteht. */
        String pathArgument(Path path);

        /**
         * Startet {@code command} mit Ausgabe und Fehlerausgabe in einem Strom.
         *
         * @param directory   Arbeitsverzeichnis (Pfad dieser JVM) oder {@code null}
         * @param environment zusätzliche Umgebungsvariablen oder {@code null}
         */
        Process start(List<String> command, Path directory, Map<String, String> environment) throws IOException;
    }

    /** Maven auf dieser Maschine. */
    public static final Launcher LOCAL = new Launcher() {
        @Override
        public String pathArgument(Path path) {
            return path.toString();
        }

        @Override
        public Process start(List<String> command, Path directory, Map<String, String> environment) throws IOException {
            ProcessBuilder pb = new ProcessBuilder(command).redirectErrorStream(true);
            if (environment != null) {
                pb.environment().putAll(environment);
            }
            if (directory != null) {
                pb.directory(directory.toFile());
            }
            return pb.start();
        }
    };

    /** Wie Maven zum Laden startet; was nicht gesetzt ist, nimmt Maven aus seinen Vorgaben. */
    public static final class Maven {
        private final Launcher launcher;
        private final String executable;
        private Path directory;
        private Path localRepo;
        private Path settings;
        private Map<String, String> environment;

        /** @param executable Maven-Aufruf, siehe {@link PomFetcher#executable} */
        public Maven(Launcher launcher, String executable) {
            this.launcher = launcher;
            this.executable = executable;
        }

        /** Arbeitsverzeichnis, für {@code ./mvnw} und {@code .mvn/}. */
        public Maven directory(Path dir) {
            this.directory = dir;
            return this;
        }

        public Maven localRepo(Path repo) {
            this.localRepo = repo;
            return this;
        }

        /** Eigene {@code settings.xml} des Nutzers. */
        public Maven settings(Path file) {
            this.settings = file;
            return this;
        }

        /** Zusätzliche Umgebungsvariablen, zum Beispiel {@code JAVA_HOME} der IDE. */
        public Maven environment(Map<String, String> variables) {
            this.environment = variables;
            return this;
        }

        public String getExecutable() { return executable; }
    }

    /** Ergebnis eines Maven-Laufs. */
    public static final class Outcome {
        private final List<String> command;
        private final int exitCode;
        private final List<String> output;

        Outcome(List<String> command, int exitCode, List<String> output) {
            this.command = command;
            this.exitCode = exitCode;
            this.output = output;
        }

        public List<String> getCommand() { return command; }
        public int getExitCode() { return exitCode; }
        public boolean isOk() { return exitCode == 0; }
        /** Die letzten Zeilen der Ausgabe. */
        public List<String> getOutput() { return output; }

        /**
         * Die aussagekräftigsten Zeilen bei einem Fehler ({@code [ERROR]}), sonst das Ende. Die Ursache steht vor dem Verweis
         * auf die Hilfe ({@code -> [Help 1]}); {@code BUILD FAILURE} ist erst in Maven 4 ein Fehler.
         */
        public List<String> errors() {
            List<String> out = new ArrayList<String>();
            for (String l : output) {
                if (l.startsWith("[ERROR]") && !l.trim().equals("[ERROR]") && !l.contains("BUILD FAILURE")
                        && !l.toLowerCase(Locale.ROOT).contains("re-run maven")
                        && !l.contains("full stack trace") && !l.contains("For more information") && !l.contains("http://cwiki")
                        && !l.contains("https://cwiki")) {
                    out.add(HELP.matcher(l).replaceFirst(""));
                }
            }
            return out.isEmpty() ? output : out;
        }
    }

    private PomFetcher() {
    }

    /** Nur die Einträge aus {@code missing}, die mit {@code g:a:v} beginnen (ohne Duplikate). */
    public static List<String> coordinates(Collection<String> missing) {
        Set<String> out = new LinkedHashSet<String>();
        for (String m : missing) {
            Matcher x = GAV.matcher(m.trim());
            if (x.matches()) {
                out.add(x.group(1) + ":" + x.group(2) + ":" + x.group(3));
            }
        }
        return new ArrayList<String>(out);
    }

    /** {@code ./mvnw} im Projekt, sonst {@code <mavenHome>/bin/mvn}, sonst {@code mvn} aus dem PATH. */
    public static String executable(Path projectRoot, Path mavenHome) {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        if (projectRoot != null) {
            Path wrapper = projectRoot.resolve(windows ? "mvnw.cmd" : "mvnw");
            if (Files.isRegularFile(wrapper) && (windows || Files.isExecutable(wrapper))) {
                return wrapper.toString();
            }
        }
        if (mavenHome != null) {
            Path mvn = mavenHome.resolve("bin").resolve(windows ? "mvn.cmd" : "mvn");
            if (Files.isRegularFile(mvn)) {
                return mvn.toString();
            }
        }
        return windows ? "mvn.cmd" : "mvn";
    }

    /** Die temporäre POM: fehlende Koordinaten als {@code type=pom}, Repositories des Projekts. */
    static String fetchPom(Collection<String> gavs, Collection<String> repositories) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<project xmlns=\"http://maven.apache.org/POM/4.0.0\">\n");
        sb.append("  <modelVersion>4.0.0</modelVersion>\n");
        sb.append("  <groupId>maven-detective.fetch</groupId>\n");
        sb.append("  <artifactId>fetch</artifactId>\n");
        sb.append("  <version>1</version>\n");
        sb.append("  <packaging>pom</packaging>\n");
        if (!repositories.isEmpty()) {
            sb.append("  <repositories>\n");
            for (String r : repositories) {
                sb.append("    ").append(r.trim()).append('\n');
            }
            sb.append("  </repositories>\n");
        }
        if (!gavs.isEmpty()) {
            sb.append("  <dependencies>\n");
            for (String gav : gavs) {
                String[] p = gav.split(":");
                sb.append("    <dependency><groupId>").append(p[0]).append("</groupId><artifactId>").append(p[1])
                        .append("</artifactId><version>").append(p[2]).append("</version><type>pom</type></dependency>\n");
            }
            sb.append("  </dependencies>\n");
        }
        sb.append("</project>\n");
        return sb.toString();
    }

    /** {@code <repository>}-Blöcke aus den POMs (auch aus Profilen), je ID der erste. */
    static List<String> repositories(Collection<Path> poms) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        for (Path p : poms) {
            String xml;
            try {
                xml = TextFile.read(p).getText();
            } catch (IOException e) {
                continue;
            }
            // auskommentierte Repositories nicht mit anfragen
            Matcher rs = REPOSITORIES.matcher(COMMENT.matcher(xml).replaceAll(""));
            while (rs.find()) {
                Matcher r = REPOSITORY.matcher(rs.group(1));
                while (r.find()) {
                    Matcher id = ID.matcher(r.group());
                    String key = id.find() ? id.group(1) : r.group();
                    if (!out.containsKey(key) && !r.group().contains("${")) {
                        out.put(key, r.group());
                    }
                }
            }
        }
        return new ArrayList<String>(out.values());
    }

    /**
     * Lädt die POMs zu {@code gavs} (und ihren Baum) ins lokale Repository.
     *
     * @param executable  Maven-Aufruf, siehe {@link #executable}
     * @param projectRoot Arbeitsverzeichnis (für {@code ./mvnw} und {@code .mvn/})
     * @param localRepo   lokales Repository oder {@code null} (dann Mavens Standard)
     * @param projectPoms POMs, deren {@code <repositories>} übernommen werden
     * @param environment zusätzliche Umgebungsvariablen (z. B. {@code JAVA_HOME} der IDE) oder {@code null}
     * @param cancellation wird alle 200 ms geprüft; bei Abbruch wird Maven beendet
     */
    public static Outcome fetch(String executable, Path projectRoot, Path localRepo, Collection<String> gavs, Collection<Path> projectPoms,
                                Map<String, String> environment, Cancellation cancellation, long timeoutSeconds) throws IOException {
        return fetch(new Maven(LOCAL, executable).directory(projectRoot).localRepo(localRepo).environment(environment), gavs,
                projectPoms, cancellation, timeoutSeconds);
    }

    /** Wie oben, zum Beispiel mit Maven in WSL; Pfade in den Argumenten übersetzt der {@link Launcher}. */
    public static Outcome fetch(Maven maven, Collection<String> gavs, Collection<Path> projectPoms, Cancellation cancellation,
                                long timeoutSeconds) throws IOException {
        return run(maven, fetchPom(gavs, repositories(projectPoms)), Collections.singletonList(GOAL), cancellation, timeoutSeconds);
    }

    /**
     * Lädt JAR und POM eines Plugins, ohne dessen Dependencies: Das genügt, um seine Goals zu kennen.
     *
     * @param gav          Koordinaten; als Version geht auch {@code RELEASE}
     * @param repositories Plugin-Repositories des Projekts, ID und URL
     */
    public static Outcome fetchPlugin(Maven maven, String gav, Map<String, String> repositories, Cancellation cancellation,
                                      long timeoutSeconds) throws IOException {
        List<String> blocks = new ArrayList<String>();
        for (Map.Entry<String, String> r : repositories.entrySet()) {
            blocks.add("<repository><id>" + escape(r.getKey()) + "</id><url>" + escape(r.getValue()) + "</url></repository>");
        }
        // -U: Ein Fehlschlag bleibt sonst einen Tag lang gemerkt, und der zweite Versuch ginge gar nicht ins Netz
        return run(maven, fetchPom(Collections.<String>emptyList(), blocks),
                Arrays.asList("-U", GET, "-Dartifact=" + gav, "-Dtransitive=false"), cancellation, timeoutSeconds);
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static Outcome run(Maven maven, String pomText, List<String> arguments, Cancellation cancellation, long timeoutSeconds)
            throws IOException {
        Cancellation cancel = cancellation == null ? Cancellation.NONE : cancellation;
        Launcher launcher = maven.launcher;
        Path projectRoot = maven.directory;
        Path dir = Files.createTempDirectory("maven-detective-fetch");
        Path pom = dir.resolve("pom.xml");
        try {
            Files.write(pom, pomText.getBytes(StandardCharsets.UTF_8));
            List<String> cmd = new ArrayList<String>();
            cmd.add(maven.executable);
            cmd.add("-B");
            cmd.add("-f");
            cmd.add(launcher.pathArgument(pom));
            if (maven.settings != null) {
                cmd.add("-s");
                cmd.add(launcher.pathArgument(maven.settings));
            }
            if (maven.localRepo != null) {
                cmd.add("-Dmaven.repo.local=" + launcher.pathArgument(maven.localRepo));
            }
            cmd.addAll(arguments);
            final Process process = launcher.start(cmd, projectRoot != null && Files.isDirectory(projectRoot) ? projectRoot : null,
                    maven.environment);
            final Deque<String> tail = new ArrayDeque<String>();
            Thread reader = new Thread(new Runnable() {
                @Override
                public void run() {
                    BufferedReader r = new BufferedReader(new InputStreamReader(process.getInputStream(), Charset.defaultCharset()));
                    try {
                        for (String line = r.readLine(); line != null; line = r.readLine()) {
                            synchronized (tail) {
                                tail.addLast(line);
                                if (tail.size() > TAIL) {
                                    tail.removeFirst();
                                }
                            }
                        }
                    } catch (IOException ignored) {
                        // Prozess beendet
                    }
                }
            }, "maven-detective-fetch");
            reader.setDaemon(true);
            reader.start();
            long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(timeoutSeconds);
            try {
                while (!process.waitFor(200, TimeUnit.MILLISECONDS)) {
                    cancel.check();
                    if (System.currentTimeMillis() > deadline) {
                        destroyTree(process);
                        throw new IOException(Texts.t("fetch.timeout", timeoutSeconds));
                    }
                }
                reader.join(2000);
            } catch (InterruptedException e) {
                destroyTree(process);
                Thread.currentThread().interrupt();
                throw new IOException(Texts.t("fetch.interrupted"), e);
            } catch (RuntimeException e) {
                destroyTree(process);   // Abbruch durch den Aufrufer
                throw e;
            }
            List<String> out;
            synchronized (tail) {
                out = new ArrayList<String>(tail);
            }
            return new Outcome(cmd, process.exitValue(), out);
        } finally {
            deleteTree(dir);
        }
    }

    /**
     * Löscht das Verzeichnis samt Inhalt; Maven 4 legt neben der POM eigene Ordner an. Was sich nicht löschen lässt, etwa
     * weil unter Windows noch ein Prozess darauf zugreift, bleibt liegen: Das darf weder das Ergebnis noch einen Abbruch
     * verdrängen.
     */
    private static void deleteTree(Path dir) {
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    return delete(file);
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path directory, IOException e) {
                    return delete(directory);
                }

                private FileVisitResult delete(Path path) {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                        // bleibt liegen, der Rest wird trotzdem gelöscht
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
            // nur ein Rest im temporären Verzeichnis
        }
    }

    /** Befehl für die Anzeige, wenn jemand selbst laden will. */
    public static String manualCommand(String gav) {
        return "mvn dependency:get -Dartifact=" + gav + ":pom -Dtransitive=false";
    }

    /**
     * Beendet Maven samt Kindprozessen. Unter Windows startet {@code mvn.cmd}/{@code mvnw.cmd} die JVM als Kind von
     * {@code cmd.exe}; {@link Process#destroy()} träfe nur {@code cmd.exe}, Maven lüde weiter. Ab Java 9 über
     * {@code Process.descendants()} (per Reflection, der Kern bleibt Java-8-Bytecode); unter Java 8 nur der Prozess.
     */
    static void destroyTree(Process process) {
        try {
            Object stream = Process.class.getMethod("descendants").invoke(process);
            List<Object> children = new ArrayList<Object>();
            java.util.Iterator<?> it = ((java.util.stream.BaseStream<?, ?>) stream).iterator();
            while (it.hasNext()) {
                children.add(it.next());   // erst sammeln: nach dem Ende des Elternprozesses fehlt die Zuordnung
            }
            java.lang.reflect.Method kill = Class.forName("java.lang.ProcessHandle").getMethod("destroyForcibly");
            for (Object child : children) {
                kill.invoke(child);
            }
        } catch (Exception e) {
            // Java 8 oder keine Rechte: wenigstens den Prozess selbst
        }
        process.destroy();
    }
}
