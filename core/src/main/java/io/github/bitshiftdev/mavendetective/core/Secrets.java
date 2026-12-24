package io.github.bitshiftdev.mavendetective.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Entfernt Zugangsdaten aus allem, was das Programm zeigt oder ablegt: Karte, Markdown-Bericht, Preflight,
 * Events und Schnappschüsse. Diese Ausgaben landen in CI-Logs, Tickets und Chats.
 *
 * <p>Erkannt werden Zugangsdaten in URLs ({@code https://user:token@host}) und Zuweisungen, deren Name nach einem
 * Geheimnis klingt ({@code -Dgpg.passphrase=…}, {@code ?token=…}). Maskieren ist idempotent.
 */
public final class Secrets {

    /** Ersatz für einen geheimen Wert. */
    public static final String MASK = "***";

    /** Alles zwischen {@code ://} und dem letzten {@code @} vor dem Pfad. */
    private static final Pattern USER_INFO = Pattern.compile("://[^/\\s\"'<>]+@");
    /** Name vor einem {@code =}; beginnt nur an einer Wortgrenze, damit die Suche linear bleibt. */
    private static final Pattern ASSIGNMENT = Pattern.compile("(?<![\\w.\\-])([\\w.\\-]{1,200}+)=");

    private static final String[] SECRET_WORDS = {"password", "passwd", "passwort", "kennwort", "passphrase", "token", "secret",
            "credential", "apikey", "privatekey", "accesskey"};
    /** Kurze Wörter zählen nur als letzter Namensteil: {@code db.pass}, aber nicht {@code bypass.cache}. */
    private static final Pattern SECRET_ENDING = Pattern.compile("(?:^|[._\\-])(?:pass|pwd|pw)$|[a-z0-9](?:Pass|Pwd|Pw)$");
    /** SonarQube nimmt das Token auch als {@code -Dsonar.login} an. */
    private static final String SONAR_LOGIN = "sonar.login";

    private static final String VALUE_DELIMITERS = "&;,)]}<>\"'";

    private Secrets() {
    }

    /**
     * Freier Text (Logzeile, Befehl, auch mehrzeilig) ohne Zugangsdaten; {@code null} bleibt {@code null}.
     * {@code true}, {@code false}, leere Werte und Ausdrücke ({@code ${env.TOKEN}}) sind keine Geheimnisse.
     */
    public static String mask(String text) {
        if (text == null) {
            return null;
        }
        String out = text;
        if (out.indexOf('@') >= 0 && out.contains("://")) {
            out = USER_INFO.matcher(out).replaceAll("://" + Matcher.quoteReplacement(MASK) + "@");
        }
        return out.indexOf('=') < 0 ? out : maskAssignments(out);
    }

    /** Wie {@link #mask(String)} für alle Texte in verschachtelten Maps und Listen (JSON); liefert eine Kopie. */
    public static Object maskAll(Object json) {
        if (json instanceof String) {
            return mask((String) json);
        }
        if (json instanceof Map) {
            Map<Object, Object> out = new LinkedHashMap<Object, Object>();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) json).entrySet()) {
                out.put(e.getKey(), maskAll(e.getValue()));
            }
            return out;
        }
        if (json instanceof List) {
            List<Object> out = new ArrayList<Object>();
            for (Object o : (List<?>) json) {
                out.add(maskAll(o));
            }
            return out;
        }
        return json;
    }

    /** Klingt der Name einer Property nach einem Geheimnis ({@code gpg.passphrase}, {@code nexusToken})? */
    public static boolean isSecretName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.equals(SONAR_LOGIN) || SECRET_ENDING.matcher(name).find()) {
            return true;
        }
        String letters = lower.replace(".", "").replace("-", "").replace("_", "");
        for (String word : SECRET_WORDS) {
            if (letters.contains(word)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Ist {@code value} ein Geheimnis, das nirgends stehen darf? {@code false} für unverdächtige Namen, schon
     * Maskiertes und die Ausnahmen von {@link #mask(String)}.
     */
    public static boolean isSecret(String name, String value) {
        return value != null && isSecretName(name) && !isHarmless(value);
    }

    private static String maskAssignments(String text) {
        Matcher m = ASSIGNMENT.matcher(text);
        StringBuilder out = null;
        int copied = 0;
        int from = 0;
        while (m.find(from)) {
            from = m.end();
            String name = m.group(1);
            boolean define = name.startsWith("-D");
            if (!isSecretName(define ? name.substring(2) : name)) {
                continue;
            }
            char opening = m.start() > 0 ? text.charAt(m.start() - 1) : ' ';
            int end = valueEnd(text, m.end(), opening, define);
            if (isHarmless(text.substring(m.end(), end))) {
                continue;
            }
            if (out == null) {
                out = new StringBuilder(text.length());
            }
            out.append(text, copied, m.end()).append(MASK);
            copied = end;
            from = end;
        }
        return out == null ? text : out.append(text, copied, text.length()).toString();
    }

    /**
     * Ende des Werts ab {@code start}: das schließende Anführungszeichen, wenn der Wert oder die ganze Zuweisung
     * ({@code "-Dname=mit Leerzeichen"}, {@code opening}) darin steht, sonst der nächste Leerraum. Außerhalb von
     * {@code -D} enden Werte auch an Trennern wie {@code &}.
     */
    private static int valueEnd(String text, int start, char opening, boolean define) {
        if (start < text.length() && isQuote(text.charAt(start))) {
            int close = closingQuote(text, start + 1, text.charAt(start));
            if (close >= 0) {
                return close + 1;
            }
        }
        if (isQuote(opening)) {
            int close = closingQuote(text, start, opening);
            if (close >= 0) {
                return close;
            }
        }
        int i = start;
        while (i < text.length()) {
            char c = text.charAt(i);
            int brace = text.startsWith("${", i) ? text.indexOf('}', i) : -1;
            if (Character.isWhitespace(c) || !define && VALUE_DELIMITERS.indexOf(c) >= 0) {
                break;
            }
            i = brace > 0 ? brace + 1 : i + 1;
        }
        return i;
    }

    /** Schließendes Anführungszeichen in derselben Zeile ({@code \"} zählt nicht), sonst -1. */
    private static int closingQuote(String text, int from, char quote) {
        for (int i = from; i < text.length() && text.charAt(i) != '\n'; i++) {
            char c = text.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == quote) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isQuote(char c) {
        return c == '"' || c == '\'';
    }

    private static boolean isHarmless(String value) {
        return value.isEmpty() || value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false")
                || value.startsWith("${") && value.indexOf('}') == value.length() - 1 || value.startsWith(MASK);
    }
}
