package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Wie das letzte Wort eines Befehls weitergehen kann. Jeder Vorschlag ist der ganze Befehl. Was schon darin steht, kommt
 * nicht noch einmal. Ein einzelnes Wort ohne Strich davor ergänzen schon die {@link GoalEntries}.
 */
final class CommandCompletion {

    /** Mehr liest niemand durch; ein weiterer Buchstabe ist schneller. */
    static final int MAX = 50;

    private static final String PROFILES = "-P";
    private static final String PROFILES_LONG = "--activate-profiles=";
    /** Vor der ID eines Profils: an, aus oder „darf fehlen“. */
    private static final String PROFILE_SIGNS = "!-+?";

    private final List<String> commonPhases;
    private final List<String> goals;
    private final List<String> profiles;

    /**
     * @param phases      alle, in der Reihenfolge des Lebenszyklus
     * @param pluginGoals Goals der gewählten Module, zum Beispiel {@code versions:set}
     * @param profiles    Profile, die die IDE kennt
     */
    CommandCompletion(@NotNull List<String> commonPhases, @NotNull List<String> phases, @NotNull List<String> pluginGoals,
                      @NotNull List<String> profiles) {
        this.commonPhases = commonPhases;
        Set<String> all = new LinkedHashSet<>(commonPhases);
        all.addAll(phases);
        all.addAll(pluginGoals);
        this.goals = List.copyOf(all);
        this.profiles = profiles;
    }

    @NotNull List<GoalEntries.Hit> suggestions(@NotNull TypedCommand typed) {
        List<TypedCommand.Word> words = typed.words();
        if (typed.open() || words.isEmpty()) {
            return List.of();
        }
        TypedCommand before = typed.ended() ? typed : typed.withoutLast();
        TypedCommand.Word last = typed.ended() ? new TypedCommand.Word("", "") : words.get(words.size() - 1);
        if (!last.typed().equals(last.value())) {
            return List.of();   // in Anführungszeichen: Was dazwischen kommt, weiß nur der Nutzer
        }
        return new Suggestions(before).of(last.value());
    }

    /**
     * Ist das letzte Wort der Anfang eines bekannten Goals oder Profils und keines heißt genau so? Ein Leerzeichen dahinter
     * oder Anführungszeichen machen es fertig. Optionen zählen nicht: {@code -Dskip} ist eine gültige Property.
     */
    boolean isUnfinished(@NotNull TypedCommand typed) {
        List<TypedCommand.Word> words = typed.words();
        if (typed.ended() || words.isEmpty()) {
            return false;
        }
        TypedCommand.Word last = words.get(words.size() - 1);
        if (!last.typed().equals(last.value())) {
            return false;
        }
        MavenOption previous = valueOf(typed.withoutLast().arguments());
        String head = previous == null ? profilesHead(last.value()) : previous == MavenOption.PROFILES ? "" : null;
        if (head != null) {
            return isStart(lastProfile(last.value().substring(head.length())), profiles);
        }
        return previous == null && !last.value().startsWith("-") && isStart(last.value(), goals);
    }

    private static boolean isStart(String word, List<String> names) {
        boolean start = false;
        for (String name : names) {
            if (name.equals(word)) {
                return false;
            }
            start |= name.startsWith(word);
        }
        return start;
    }

    /** Die Option am Ende, zu der das nächste Wort der Wert ist; {@code null}: Es ist ein eigenes. */
    private static @Nullable MavenOption valueOf(List<String> arguments) {
        MavenOption last = arguments.isEmpty() ? null : MavenOption.named(arguments.get(arguments.size() - 1));
        return last != null && last.takesValue() ? last : null;
    }

    /** Was in einem Wort mit Profilen vor ihnen steht; {@code null}: Es sind keine. */
    private static @Nullable String profilesHead(String word) {
        return word.startsWith(PROFILES) ? PROFILES : word.startsWith(PROFILES_LONG) ? PROFILES_LONG : null;
    }

    /** Das letzte Profil einer Liste ohne sein Zeichen: {@code de} in {@code ci,!de}. */
    private static String lastProfile(String list) {
        return withoutSigns(list.substring(list.lastIndexOf(',') + 1));
    }

    private static String withoutSigns(String profile) {
        int i = 0;
        while (i < profile.length() && PROFILE_SIGNS.indexOf(profile.charAt(i)) >= 0) {
            i++;
        }
        return profile.substring(i);
    }

    /** Die Vorschläge für ein Wort hinter einem Befehl. */
    private final class Suggestions {

        private final TypedCommand before;
        private final Set<String> used;
        private final Map<NameMatch.Quality, List<Candidate>> candidates = new EnumMap<>(NameMatch.Quality.class);

        /**
         * @param fixed Anfang des Worts, der stehen bleibt
         * @param match getroffene Stellen in {@code name}
         * @param note  was er bewirkt
         */
        private record Candidate(@NotNull String fixed, @NotNull String name, @NotNull NameMatch match, @Nls @NotNull String note) {
        }

        Suggestions(TypedCommand before) {
            this.before = before;
            this.used = new HashSet<>(before.arguments());
        }

        List<GoalEntries.Hit> of(String word) {
            List<String> arguments = before.arguments();
            MavenOption previous = valueOf(arguments);
            String head = profilesHead(word);
            if (previous != null) {
                if (previous == MavenOption.PROFILES) {
                    profiles("", word);
                }
            } else if (head != null) {
                profiles(head, word.substring(head.length()));
            } else if (word.startsWith("-")) {
                options(word);
            } else if (!arguments.isEmpty()) {
                goals(word);
            }
            List<GoalEntries.Hit> out = new ArrayList<>();
            for (List<Candidate> same : candidates.values()) {
                for (Candidate c : same.subList(0, Math.min(same.size(), MAX - out.size()))) {
                    out.add(hit(c));
                }
            }
            return out;
        }

        private void goals(String word) {
            String kind = MavenDetectiveBundle.message("goal.kind.command");
            for (String goal : word.isEmpty() ? commonPhases : goals) {
                NameMatch match = used.contains(goal) || goal.equals(word) ? null : match(word, goal);
                if (match != null) {
                    add("", goal, match, kind);
                }
            }
        }

        /** Ohne Suchtext passt alles; {@code null}: passt nicht. */
        private static @Nullable NameMatch match(String word, String name) {
            return word.isEmpty() ? new NameMatch(NameMatch.Quality.START, List.of()) : NameMatch.of(word, name);
        }

        /** Beim Namen einer Option zählen große und kleine Buchstaben: {@code -o} ist nicht {@code -O}. */
        private void options(String word) {
            for (MavenOption option : MavenOption.values()) {
                String explanation = option.explanation();
                if (explanation == null || isUsed(option)) {
                    continue;
                }
                String flag = option.flag();
                String longForm = option.longForm();
                if (flag != null && flag.startsWith(word)) {
                    option(option, flag, word.length(), explanation);
                } else if (longForm != null && longForm.startsWith(word)) {
                    option(option, longForm, word.length(), explanation);
                } else if (longForm != null && word.length() > 2 && longForm.startsWith("-" + word)) {
                    option(option, longForm, word.length() + 1, explanation);   // „-offl“: mit einem Strich zu wenig
                } else if (option == MavenOption.SKIP_TESTS && "-skipTests".startsWith(word)) {
                    option(option, String.valueOf(flag), 0, explanation);
                }
            }
        }

        private void option(MavenOption option, String name, int typed, @Nls String explanation) {
            if (name.length() != typed) {
                List<NameMatch.Range> ranges = typed == 0 ? List.of() : List.of(new NameMatch.Range(0, typed));
                add("", name, new NameMatch(NameMatch.Quality.START, ranges), explanation);
            }
        }

        private boolean isUsed(MavenOption option) {
            boolean once = option != MavenOption.DEFINE;
            return once && (used.contains(option.flag()) || used.contains(option.longForm())
                    || option == MavenOption.SKIP_TESTS && new MavenArguments(before.arguments()).property("skipTests") != null
                    || option == MavenOption.PROFILES && !inCommand().isEmpty());
        }

        /** Profile, die schon davor im Befehl stehen, an oder aus. */
        private Set<String> inCommand() {
            return new MavenArguments(before.arguments()).takeProfiles().keySet();
        }

        /**
         * @param head was vor der Liste der Profile im selben Wort steht
         * @param list Profile bis hierher, das letzte vielleicht angefangen: {@code ci,!de}
         */
        private void profiles(String head, String list) {
            int start = list.lastIndexOf(',') + 1;
            Set<String> known = new HashSet<>(inCommand());
            for (String part : list.substring(0, start).split(",")) {
                known.add(withoutSigns(part));
            }
            String id = lastProfile(list);
            String fixed = head + list.substring(0, list.length() - id.length());
            boolean off = list.substring(start).startsWith("!") || list.substring(start).startsWith("-");
            String note = off ? MavenDetectiveBundle.message("goal.kind.profile.off") : MavenDetectiveBundle.message("goal.kind.profile");
            for (String profile : profiles) {
                NameMatch match = known.contains(profile) || profile.equals(id) ? null : match(id, profile);
                if (match != null) {
                    add(fixed, profile, match, note);
                }
            }
        }

        private void add(String fixed, String name, NameMatch match, @Nls String note) {
            candidates.computeIfAbsent(match.quality(), q -> new ArrayList<>()).add(new Candidate(fixed, name, match, note));
        }

        private GoalEntries.Hit hit(Candidate c) {
            GoalEntry.Command command = new GoalEntry.Command(before.with(RunCommand.quote(c.fixed() + c.name())));
            String shown = command.name();
            int shift = shown.length() - c.name().length();
            List<NameMatch.Range> ranges = new ArrayList<>();
            for (NameMatch.Range r : shown.endsWith(c.name()) ? c.match().ranges() : List.<NameMatch.Range>of()) {
                ranges.add(new NameMatch.Range(shift + r.start(), shift + r.end()));
            }
            return new GoalEntries.Hit(command, GoalEntries.Mark.NONE, ranges, c.note());
        }
    }
}
