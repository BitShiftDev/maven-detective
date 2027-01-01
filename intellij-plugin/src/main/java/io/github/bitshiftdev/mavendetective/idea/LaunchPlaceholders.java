package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Platzhalter wie {@code $moduleName$} in einem Befehl. Ersetzt wird in den schon zerlegten Argumenten und nur einmal:
 * Ein Wert mit Leerzeichen bleibt so ein Argument, und das {@code $} in {@code Aussen$Innen} ist kein neuer Platzhalter.
 */
final class LaunchPlaceholders {

    /** Ohne Leerzeichen, damit {@code "-Da=$x -Db=$y"} keiner ist. */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$([^\\s$]+)\\$");

    private static final String MODULE_NAME = "moduleName";
    private static final String CLASS = "class";
    private static final String FULL_CLASS = "fullClass";
    private static final String CLASS_WITH_METHOD = "classWithMethod";
    private static final String FULL_CLASS_WITH_METHOD = "fullClassWithMethod";
    private static final String MODULES = "modules";
    private static final String VERSION = "version";

    private static final Set<String> FROM_EDITOR = Set.of(CLASS, FULL_CLASS, CLASS_WITH_METHOD, FULL_CLASS_WITH_METHOD);

    /**
     * Ein Platzhalter, dessen Wert der Aufrufer nennt.
     *
     * @param name       Text zwischen den {@code $}
     * @param suggestion {@code null}: kein Vorschlag
     */
    record Open(@NotNull String name, @Nullable String suggestion) {
    }

    /**
     * @param command Argumente nach dem Ersetzen; nur vollständig, wenn nichts offen ist und kein Grund dasteht
     * @param open    Platzhalter ohne Wert, jeder einmal
     * @param reason  warum sich ein Platzhalter nicht bestimmen lässt; {@code null}: alle bestimmt oder offen
     */
    record Resolved(@NotNull List<String> command, @NotNull List<Open> open, @Nls @Nullable String reason) {
    }

    private final ReactorModule root;
    private final List<ReactorModule> modules;
    private final @Nullable EditorClass editor;
    private final Map<String, String> given;
    private final Map<String, Open> open = new LinkedHashMap<>();
    private @Nls @Nullable String reason;

    private LaunchPlaceholders(ReactorModule root, List<ReactorModule> modules, @Nullable EditorClass editor, Map<String, String> given) {
        this.root = root;
        this.modules = modules;
        this.editor = editor;
        this.given = given;
    }

    /** Braucht der Befehl die offene Datei ({@link EditorClass})? */
    static boolean needEditor(@NotNull List<String> command) {
        for (String argument : command) {
            Matcher m = PLACEHOLDER.matcher(argument);
            while (m.find()) {
                if (FROM_EDITOR.contains(m.group(1))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * @param modules gewählte Module aus {@code root}; beim Ziel Root das Root selbst
     * @param given   Werte des Aufrufers für offene Platzhalter, Schlüssel ist der Name
     */
    static @NotNull Resolved resolve(@NotNull List<String> command, @NotNull ReactorModule root, @NotNull List<ReactorModule> modules,
                                     @Nullable EditorClass editor, @NotNull Map<String, String> given) {
        LaunchPlaceholders p = new LaunchPlaceholders(root, modules, editor, given);
        List<String> out = new ArrayList<>();
        for (String argument : command) {
            out.add(p.replace(argument));
        }
        return new Resolved(out, List.copyOf(p.open.values()), p.reason);
    }

    private String replace(String argument) {
        Matcher m = PLACEHOLDER.matcher(argument);
        StringBuilder out = new StringBuilder();
        List<String> names = new ArrayList<>();
        while (m.find()) {
            names.add(m.group(1));
            String value = value(m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement(value == null ? m.group() : value));
        }
        m.appendTail(out);
        if (!names.isEmpty() && out.toString().isBlank()) {
            names.forEach(this::ask);   // ein leeres Argument verschöbe die folgenden, etwa hinter -pl
        }
        return out.toString();
    }

    /** {@code null}: offen oder nicht zu bestimmen. */
    private @Nullable String value(String name) {
        if (FROM_EDITOR.contains(name)) {
            return fromEditor(name);
        }
        if (MODULE_NAME.equals(name)) {
            if (modules.size() > 1) {
                fail(MavenDetectiveBundle.message("launch.reason.single.module", name));
                return null;
            }
            return modules.get(0).artifactId();
        }
        String value = given.get(name);
        if (value == null) {
            ask(name);
        }
        return value;
    }

    private @Nullable String fromEditor(String name) {
        if (editor == null) {
            fail(MavenDetectiveBundle.message("launch.reason.no.class", name));
            return null;
        }
        boolean atCaret = CLASS_WITH_METHOD.equals(name) || FULL_CLASS_WITH_METHOD.equals(name);
        String value = atCaret ? editor.classWithMethod() : editor.fileName();
        if (value == null) {
            fail(MavenDetectiveBundle.message("launch.reason.file.without.class", name, editor.fileName()));
            return null;
        }
        return FULL_CLASS.equals(name) || FULL_CLASS_WITH_METHOD.equals(name) ? editor.qualified(value) : value;
    }

    private void fail(@Nls String text) {
        if (reason == null) {
            reason = text;
        }
    }

    private void ask(String name) {
        open.putIfAbsent(name, new Open(name, suggestion(name)));
    }

    private @Nullable String suggestion(String name) {
        return switch (name) {
            case MODULES -> submodules();
            case VERSION -> version();
            default -> null;
        };
    }

    /** Alle Untermodule der gewählten Module, wie {@code -pl} sie versteht. */
    private @Nullable String submodules() {
        ModuleSelectors selectors = new ModuleSelectors(root);
        Set<String> out = new LinkedHashSet<>();
        for (ReactorModule module : modules) {
            for (ReactorModule m : module.withDescendants()) {
                if (m != module) {
                    out.add(selectors.selector(m));
                }
            }
        }
        return out.isEmpty() ? null : String.join(",", out);
    }

    /** Version der gewählten Module, wenn alle dieselbe haben. */
    private @Nullable String version() {
        String version = modules.get(0).version();
        for (ReactorModule m : modules) {
            if (version == null || !version.equals(m.version())) {
                return null;
            }
        }
        return version;
    }
}
