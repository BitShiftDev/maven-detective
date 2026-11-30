package io.github.bitshiftdev.mavendetective.core.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Logs, die nicht in UTF-8 vorliegen: Unter Windows schreibt Maven in der Codepage der Konsole, die
 * PowerShell leitet als UTF-16 mit BOM um. Die Befehle dürfen daran nicht scheitern (Fixture 12 unter
 * Windows: „Fehler: Input length = 1“ statt einer Diagnose).
 */
class LogEncodingCommandTest {

    @TempDir
    Path tmp;

    private static String[] run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), new ByteArrayInputStream(new byte[0]));
        return new String[] {String.valueOf(code), out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8)};
    }

    /** Testlog mit Surefires Zusammenfassung ({@code »}) und einem Umlaut, CRLF wie unter Windows. */
    private static String windowsLog() throws Exception {
        String log = new String(Files.readAllBytes(Paths.get(LogEncodingCommandTest.class
                .getResource("/logs/runtime-class-conflict__no-such-method.log").toURI())), StandardCharsets.UTF_8);
        return (log + "[ERROR] Errors: \n"
                + "[ERROR]   IndexerTest.indexesDocument:31 » NoSuchMethod 'com.fasterxml.jackson.databind.ObjectMapper'\n"
                + "[ERROR] Verzeichnis C:\\Users\\Jürgen\\app\n").replace("\n", "\r\n");
    }

    private Path write(String name, String text, Charset cs, byte... bom) throws Exception {
        byte[] body = text.getBytes(cs);
        byte[] bytes = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, bytes, 0, bom.length);
        System.arraycopy(body, 0, bytes, bom.length, body.length);
        return Files.write(tmp.resolve(name), bytes);
    }

    @Test
    void diagnoseLiestLogInWindowsCodepage() throws Exception {
        Path log = write("build.log", windowsLog(), Charset.forName("windows-1252"));
        String[] r = run("diagnose", log.toString(), "--project", tmp.toString(), "--id");
        assertEquals("0", r[0], r[2]);
        assertEquals("runtime-class-conflict", r[1].trim(), r[2]);
    }

    @Test
    void diagnoseLiestUtf16MitBom() throws Exception {
        Path log = write("build.log", windowsLog(), StandardCharsets.UTF_16LE, (byte) 0xFF, (byte) 0xFE);
        String[] r = run("diagnose", log.toString(), "--project", tmp.toString(), "--id");
        assertEquals("0", r[0], r[2]);
        assertEquals("runtime-class-conflict", r[1].trim(), r[2]);
    }

    @Test
    void outlineUndEvaluateLesenLogInWindowsCodepage() throws Exception {
        Path dir = Files.createDirectories(tmp.resolve("logs"));
        Path log = write("logs/build.log", windowsLog(), Charset.forName("windows-1252"));
        String[] outline = run("outline", log.toString());
        assertEquals("0", outline[0], outline[2]);
        assertTrue(outline[1].contains("Jürgen") || outline[1].contains("Erster Fehler"), outline[1]);
        String[] evaluate = run("evaluate", dir.toString());
        assertEquals("0", evaluate[0], evaluate[2]);
        assertTrue(evaluate[1].contains("runtime-class-conflict"), evaluate[1]);
    }
}
