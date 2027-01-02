package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.Secrets;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Ein Maven-Befehl, wie ihn jemand tippt oder aus dem Terminal kopiert, ohne {@code mvn} davor und mit einem Leerzeichen
 * zwischen den Wörtern. Anführungszeichen gelten wie in der Shell, einfache wie doppelte; {@code \"} ist ein Zeichen, ein
 * anderer Backslash bleibt, er gehört meist zu einem Windows-Pfad.
 *
 * @param words jedes Wort einmal wie getippt und einmal so, wie Maven es bekommt
 * @param open  ein Anführungszeichen hat kein Ende; was gemeint ist, ist dann unklar
 * @param ended hinter dem letzten Wort steht schon ein Leerzeichen: Als Nächstes kommt ein neues
 */
record TypedCommand(@NotNull List<Word> words, boolean open, boolean ended) {

    private static final Set<String> MAVEN = Set.of("mvn", "mvnw", "mvn.cmd", "mvnw.cmd", "./mvnw", ".\\mvnw", ".\\mvnw.cmd");
    /** So setzt eine Shell den Befehl in der nächsten Zeile fort. */
    private static final String CONTINUED = "\\";

    record Word(@NotNull String typed, @NotNull String value) {
    }

    static @NotNull TypedCommand of(@NotNull String text) {
        List<Word> words = new ArrayList<>();
        StringBuilder value = new StringBuilder();
        int start = -1;
        char quote = 0;
        String line = oneLine(text);
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote == 0 && Character.isWhitespace(c)) {
                if (start >= 0) {
                    words.add(new Word(line.substring(start, i), value.toString()));
                    value.setLength(0);
                    start = -1;
                }
                continue;
            }
            if (start < 0) {
                start = i;
            }
            if (c == '\\' && quote != '\'' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                value.append('"');
                i++;
            } else if (quote == 0 && (c == '"' || c == '\'')) {
                quote = c;
            } else if (c == quote) {
                quote = 0;
            } else {
                value.append(c);
            }
        }
        boolean ended = start < 0;
        if (!ended) {
            words.add(new Word(line.substring(start), value.toString()));
        }
        words.removeIf(w -> w.typed().equals(CONTINUED));
        if (!words.isEmpty() && MAVEN.contains(words.get(0).typed())) {
            words.remove(0);
        }
        return new TypedCommand(List.copyOf(words), quote != 0, ended);
    }

    /** Macht aus mehreren Zeilen eine, ohne den {@code \} am Ende einer fortgesetzten; eine einzelne bleibt, wie sie ist. */
    static @NotNull String oneLine(@NotNull String text) {
        if (text.indexOf('\n') < 0 && text.indexOf('\r') < 0) {
            return text;
        }
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\\R")) {
            String part = line.strip();
            if (part.endsWith(CONTINUED)) {
                part = part.substring(0, part.length() - 1).stripTrailing();
            }
            if (!part.isEmpty()) {
                out.append(out.isEmpty() ? "" : " ").append(part);
            }
        }
        return out.toString();
    }

    /** Ist {@code line} der Text mit einem Leerzeichen für jeden Zeilenumbruch? Leerraum am Rand zählt nicht. */
    static boolean isSameInOneLine(@NotNull String text, @NotNull String line) {
        return text.replaceAll("\\R", " ").strip().equals(line.strip());
    }

    @NotNull TypedCommand withoutLast() {
        return new TypedCommand(words.subList(0, words.size() - 1), open, true);
    }

    /** Hängt ein Wort an, so wie man es tippen würde. */
    @NotNull TypedCommand with(@NotNull String word) {
        List<Word> out = new ArrayList<>(words);
        out.addAll(of(word).words());
        return new TypedCommand(List.copyOf(out), false, false);
    }

    boolean isEmpty() {
        return words.isEmpty();
    }

    /** Der Befehl zum Merken und Weitertippen, mit allem, was er enthält. */
    @NotNull String text() {
        List<String> out = new ArrayList<>();
        for (Word w : words) {
            out.add(w.typed());
        }
        return String.join(" ", out);
    }

    /** Der Befehl zum Anzeigen, Geheimnisse maskiert. */
    @NotNull String shown() {
        List<String> out = new ArrayList<>();
        String before = null;
        for (Word w : words) {
            boolean secret = !w.value().equals(Secrets.mask(w.value()));
            // Anführungszeichen mitten im Wort könnten den Rest eines Geheimnisses stehen lassen
            String typed = secret ? RunCommand.quote(w.value()) : w.typed();
            String masked = MavenOption.withoutSecret(before, w.value());
            out.add(masked == null ? typed : RunCommand.quote(masked));
            before = w.value();
        }
        return Secrets.mask(String.join(" ", out));
    }

    boolean hasSecret() {
        return !text().equals(shown());
    }

    /** So bekommt ihn Maven. */
    @NotNull List<String> arguments() {
        List<String> out = new ArrayList<>();
        for (Word w : words) {
            out.add(w.value());
        }
        return out;
    }
}
