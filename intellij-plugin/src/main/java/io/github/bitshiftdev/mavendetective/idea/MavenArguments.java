package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.env.RunArguments;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Argumente eines Maven-Befehls zum Nachschlagen und Ändern; kennt kurze und lange Formen und {@code =}. */
final class MavenArguments {

    /** Beginnen mit {@code -f}, nennen aber keine POM: Fehlerverhalten und {@code --fail-on-severity}. */
    private static final Set<String> NOT_A_POM = Set.of("-ff", "-fae", "-fn", "-fos");

    private final List<String> args;

    MavenArguments(@NotNull List<String> args) {
        this.args = new ArrayList<>(args);
    }

    @NotNull List<String> list() {
        return List.copyOf(args);
    }

    void add(@NotNull String... more) {
        args.addAll(List.of(more));
    }

    /** Steht einer der Schalter da? */
    boolean has(@NotNull String... names) {
        for (String name : names) {
            if (args.contains(name)) {
                return true;
            }
        }
        return false;
    }

    /** Nimmt einen Schalter heraus, auch aus mehreren in einem Wort ({@code -oB}). */
    void remove(@NotNull MavenOption flag) {
        List<String> kept = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            MavenOption option = MavenOption.named(a);
            List<String> flags = MavenOption.flagsIn(a);
            if (option != null && option.takesValue() && i + 1 < args.size()) {
                kept.add(a);
                kept.add(args.get(++i));
            } else if (flags.contains(flag.flag())) {
                String rest = a.replace(flag.flag().substring(1), "");
                if (rest.length() > 1) {
                    kept.add(rest);
                }
            } else if (!flag.is(a)) {
                kept.add(a);
            }
        }
        args.clear();
        args.addAll(kept);
    }

    /** Hängt {@code flag} an, wenn es weder so noch als {@code longForm} schon da steht. */
    void addOnce(@NotNull String flag, @NotNull String longForm) {
        if (!has(flag, longForm)) {
            args.add(flag);
        }
    }

    /** Stellen der Goals und Phasen, also von allem, was weder Option noch deren Wert ist. */
    @NotNull Set<Integer> goals() {
        Set<Integer> out = new LinkedHashSet<>();
        for (int i = 0; i < args.size(); i++) {
            MavenOption option = MavenOption.named(args.get(i));
            if (option != null && option.takesValue()) {
                i++;
            } else if (!args.get(i).startsWith("-")) {
                out.add(i);
            }
        }
        return out;
    }

    /**
     * Die erste Option, der ihr Wert fehlt; {@code null}: keiner. Auch eine Option dahinter ist für Maven kein Wert:
     * {@code -pl -am} lehnt es ab.
     */
    @Nullable String optionWithoutValue() {
        for (int i = 0; i < args.size(); i++) {
            MavenOption option = MavenOption.named(args.get(i));
            if (option != null && option.takesValue()) {
                if (i + 1 == args.size() || MavenOption.named(args.get(i + 1)) != null) {
                    return args.get(i);
                }
                i++;
            }
        }
        return null;
    }

    /**
     * Kommt Maven ohne Goal aus: Es zeigt nur etwas an ({@code -v}, {@code -h}), verschlüsselt ein Passwort, oder die Goals
     * stehen in einer Datei?
     */
    boolean needsNoGoal() {
        return names(MavenOption.VERSION) || names(MavenOption.HELP) || names(MavenOption.AT_FILE)
                || names(MavenOption.ENCRYPT_PASSWORD) || names(MavenOption.ENCRYPT_MASTER_PASSWORD);
    }

    /** Steht die Option da, kurz oder lang, mit dem Wert daran oder dahinter? */
    boolean names(@NotNull MavenOption wanted) {
        for (int i = 0; i < args.size(); i++) {
            if (wanted.is(args.get(i)) || MavenOption.flagsIn(args.get(i)).contains(wanted.flag())) {
                return true;
            }
            MavenOption option = MavenOption.named(args.get(i));
            if (option != null && option.takesValue()) {
                i++;
            }
        }
        return false;
    }

    /** Werte einer Option, in welcher Schreibweise auch immer; fehlt einer, fehlt er auch hier. */
    @NotNull List<String> values(@NotNull MavenOption wanted) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            String attached = wanted.is(args.get(i)) ? wanted.valueIn(args.get(i)) : null;
            MavenOption option = MavenOption.named(args.get(i));
            if (attached != null) {
                out.add(attached);
            } else if (wanted.is(args.get(i)) || option != null && option.takesValue()) {
                i++;
                if (wanted.is(args.get(i - 1)) && i < args.size()) {
                    out.add(args.get(i));
                }
            }
        }
        return out;
    }

    /** Wählt der Befehl selbst Module ({@code -pl}, {@code --projects})? */
    boolean selectsProjects() {
        for (String a : args) {
            if (a.startsWith("-pl") || a.equals("--projects") || a.startsWith("--projects=")) {
                return true;
            }
        }
        return false;
    }

    /** Nennt der Befehl selbst eine POM ({@code -f}, {@code --file})? */
    boolean namesPom() {
        for (String a : args) {
            if (a.startsWith("-f") && !NOT_A_POM.contains(a) || a.equals("--file") || a.startsWith("--file=")) {
                return true;
            }
        }
        return false;
    }

    /** Wert einer {@code -D}-Property; {@code -Dname} allein zählt als {@code true}, {@code null}: nicht gesetzt. */
    @Nullable String property(@NotNull String name) {
        return new RunArguments().parse(args).getProperties().get(name);
    }

    void removeProperty(@NotNull String name) {
        List<String> kept = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            boolean separate = (a.equals("-D") || a.equals("--define")) && i + 1 < args.size();
            List<String> option = separate ? List.of(a, args.get(++i)) : List.of(a);
            if (!new RunArguments().parse(option).getProperties().containsKey(name)) {
                kept.addAll(option);
            }
        }
        args.clear();
        args.addAll(kept);
    }

    /** Nimmt alle {@code -P} heraus und liefert ihre Profile, {@code false}: ausgeschaltet. */
    @NotNull Map<String, Boolean> takeProfiles() {
        List<String> kept = new ArrayList<>();
        List<String> options = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            MavenOption option = MavenOption.named(a.startsWith("--") ? a : "-" + a);
            if (a.equals(MavenOption.PROFILES.flag()) || option == MavenOption.PROFILES) {
                if (i + 1 < args.size()) {
                    options.add(MavenOption.PROFILES.flag() + args.get(++i));
                }
            } else if (MavenOption.PROFILES.is(a)) {
                int assigned = a.indexOf('=');   // auch „-P=ci“; in einem Namen steht es nicht
                options.add(MavenOption.PROFILES.flag() + a.substring(assigned < 0 ? 2 : assigned + 1));
            } else {
                kept.add(a);
            }
        }
        args.clear();
        args.addAll(kept);
        RunArguments parsed = new RunArguments().parse(options);
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (String id : parsed.getActiveProfiles()) {
            out.put(id, true);
        }
        for (String id : parsed.getInactiveProfiles()) {
            out.put(id, false);
        }
        return out;
    }
}
