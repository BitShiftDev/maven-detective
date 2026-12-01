package io.github.bitshiftdev.mavendetective.core.env;

import java.nio.file.Path;

/**
 * Übersetzt Pfade, wie Maven sie schreibt, in Pfade dieser JVM. Nötig, wenn Maven woanders läuft als die
 * Analyse: IDE unter Windows, Projekt in WSL – im Log steht {@code /home/dev/app/pom.xml}, hier heißt die Datei
 * {@code \\wsl.localhost\Ubuntu\home\dev\app\pom.xml}.
 */
public interface PathMapper {

    /** Pfade gelten, wie sie sind (Maven und Analyse auf derselben Maschine). */
    PathMapper NONE = new PathMapper() {
        @Override
        public Path map(String buildPath) {
            return null;
        }
    };

    /**
     * Pfad dieser JVM zu {@code buildPath}; {@code null}, wenn der Pfad nicht übersetzt werden muss oder kann –
     * dann gilt er, wie er ist. Ein Ergebnis darf geöffnet werden, auch als UNC-Pfad: Die Übersetzung liefert nur
     * Pfade der eigenen Umgebung, nie einen fremden Rechner. Darf nicht blockieren (läuft in Prüfungen und beim
     * Klick auf einen Link).
     *
     * @param buildPath Pfad aus Log, Session, Umgebungsvariable oder settings.xml, ohne Leerraum außen
     */
    Path map(String buildPath);
}
