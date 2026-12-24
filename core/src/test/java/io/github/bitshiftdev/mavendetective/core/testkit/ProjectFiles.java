package io.github.bitshiftdev.mavendetective.core.testkit;

import io.github.bitshiftdev.mavendetective.core.pom.PomFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Dateien eines Testprojekts schreiben und lesen, ohne geprüfte Exceptions. */
public final class ProjectFiles {

    private ProjectFiles() {
    }

    /** Schreibt {@code pom} nach {@code dir/<artifactId>/pom.xml}. */
    public static Path module(Path dir, TestPom pom) {
        Path file = dir.resolve(pom.artifactId()).resolve("pom.xml");
        write(file, pom.xml());
        return file;
    }

    public static void write(Path file, String text) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static PomFile read(Path pom) {
        try {
            return PomFile.read(pom);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
