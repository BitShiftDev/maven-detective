package io.github.bitshiftdev.mavendetective.core.io;

import java.util.ArrayList;
import java.util.List;

/**
 * Präfix, das vor jeder Zeile eines kopierten Logs steht, auch vor Zeilen ohne Maven-Level (Stacktraces,
 * {@code   symbol: …} von javac, Reste umbrochener Zeilen). Eine einzelne Zeile verrät dort nicht, ob das Zeichen
 * zum Text gehört: {@code > but was: <b>} schreibt JUnit, {@code 1.5 GB free} eine Anwendung. Deshalb fällt das
 * Präfix nur in Blöcken weg, in denen dahinter mindestens einmal ein Maven-Level steht.
 */
enum BlockPrefix {

    /** Zitat in Markdown oder E-Mail, auch verschachtelt: {@code > }, {@code >> }. */
    QUOTE {
        @Override
        int end(String line) {
            return LogPrefix.quoteEnd(line);
        }
    },

    /** Sekunden seit Beginn des Schritts, wie {@code docker build} sie vor die Ausgabe schreibt: {@code 2.232 }. */
    DOCKER_SECONDS {
        @Override
        int end(String line) {
            return LogPrefix.secondsEnd(line);
        }
    };

    /** Ende des Präfixes am Zeilenanfang samt einem Leerzeichen; 0, wenn dort keines steht. */
    abstract int end(String line);

    /** Zeilen ohne dieses Präfix; {@code lines} selbst, wenn kein Block es trägt. */
    List<String> strip(List<String> lines) {
        List<String> out = null;
        int start = 0;
        while (start < lines.size()) {
            int end = blockEnd(lines, start);
            if (hasLevel(lines, start, end)) {
                if (out == null) {
                    out = new ArrayList<String>(lines);
                }
                for (int i = start; i < end; i++) {
                    String line = lines.get(i);
                    out.set(i, line.substring(end(line)));
                }
            }
            start = end + 1;   // die Zeile hinter dem Block trägt das Präfix nicht
        }
        return out == null ? lines : out;
    }

    /** Erste Zeile ab {@code start} ohne das Präfix. */
    private int blockEnd(List<String> lines, int start) {
        int i = start;
        while (i < lines.size() && end(lines.get(i)) > 0) {
            i++;
        }
        return i;
    }

    private static boolean hasLevel(List<String> lines, int start, int end) {
        for (int i = start; i < end; i++) {
            if (LogPrefix.parse(lines.get(i)).getLevel() != null) {
                return true;
            }
        }
        return false;
    }
}
