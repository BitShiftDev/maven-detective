package io.github.bitshiftdev.mavendetective.core.deps;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gelesene POMs über mehrere {@link PomLocator} hinweg – für die IDE, die bei jeder Prüfung einen
 * neuen Locator baut. Ein Eintrag gilt, solange Änderungszeit und Größe der Datei gleich sind – aber nur,
 * wenn die Datei beim Lesen schon {@value #RACY_MILLIS} ms alt war (wie Gits „racily clean“): Dateisysteme mit
 * grober Zeitauflösung (FAT 2 s, HFS+ und manche Netzlaufwerke 1 s) zeigen eine zweite Änderung gleicher Länge
 * in derselben Sekunde sonst nie. Eben geänderte Dateien werden deshalb beim nächsten Zugriff neu gelesen.
 * Thread-sicher; {@link PomFile} wird nach dem Lesen nicht mehr verändert.
 */
public final class PomCache {

    private static final int MAX_ENTRIES = 20000;
    /** Gröbste übliche Zeitauflösung von Dateisystemen (FAT). */
    static final long RACY_MILLIS = 2000;

    private static final class Entry {
        final long modified;
        final long size;
        final boolean settled;
        final PomFile pom;

        Entry(long modified, long size, PomFile pom) {
            this.modified = modified;
            this.size = size;
            this.settled = isSettled(modified);
            this.pom = pom;
        }
    }

    /** War die Datei beim Lesen alt genug, dass eine weitere Änderung eine andere Zeit hätte? */
    private static boolean isSettled(long modified) {
        return System.currentTimeMillis() - modified > RACY_MILLIS;
    }

    private final Map<Path, Entry> entries = new ConcurrentHashMap<Path, Entry>();
    /** Andere Sichten auf dieselben Dateien (z. B. {@code ProjectPoms.Pom} beim Durchsuchen des Reactors). */
    private final Map<Path, View> views = new ConcurrentHashMap<Path, View>();

    /** Liest eine Datei in eine eigene Sicht; {@code null} = nicht lesbar. */
    public interface Reader<T> {
        T read(Path file) throws Exception;
    }

    private static final class View {
        final long modified;
        final long size;
        final boolean settled;
        final Object value;

        View(long modified, long size, Object value) {
            this.modified = modified;
            this.size = size;
            this.settled = isSettled(modified);
            this.value = value;
        }
    }

    /**
     * Wie {@link #load}, aber für eine andere Sicht auf die Datei: gecacht, solange Änderungszeit und Größe gleich
     * sind. Eine Sicht je Datei; {@code reader} muss für dieselbe Datei immer denselben Typ liefern.
     */
    @SuppressWarnings("unchecked")
    public <T> T view(Path file, Reader<T> reader) {
        BasicFileAttributes attrs = attributes(file);
        if (attrs == null) {
            views.remove(file);
            return null;
        }
        long modified = attrs.lastModifiedTime().toMillis();
        long size = attrs.size();
        View v = views.get(file);
        if (v != null && v.settled && v.modified == modified && v.size == size) {
            return (T) v.value;
        }
        T value;
        try {
            value = reader.read(file);
        } catch (Exception ex) {
            value = null;
        }
        if (views.size() >= MAX_ENTRIES) {
            views.clear();
        }
        views.put(file, new View(modified, size, value));
        return value;
    }

    /** Zeit und Größe mit einem Dateisystem-Aufruf; {@code null}, wenn die Datei fehlt oder nicht lesbar ist. */
    private static BasicFileAttributes attributes(Path file) {
        try {
            return Files.readAttributes(file, BasicFileAttributes.class);
        } catch (IOException e) {
            return null;
        }
    }

    /** Alles vergessen (IDE: wenig Speicher). */
    public void clear() {
        entries.clear();
        views.clear();
    }

    /** Gecachte oder frisch gelesene POM; {@code null}, wenn sie fehlt oder kaputt ist. */
    PomFile load(Path file) {
        BasicFileAttributes attrs = attributes(file);
        if (attrs == null) {
            entries.remove(file);
            return null;
        }
        long modified = attrs.lastModifiedTime().toMillis();
        long size = attrs.size();
        Entry e = entries.get(file);
        if (e != null && e.settled && e.modified == modified && e.size == size) {
            return e.pom;
        }
        PomFile pom;
        try {
            pom = PomFile.read(file);
        } catch (Exception ex) {
            pom = null;
        }
        if (entries.size() >= MAX_ENTRIES) {
            entries.clear();
        }
        entries.put(file, new Entry(modified, size, pom));
        return pom;
    }
}
