package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Was zu einem Suchtext in der Liste steht: die passenden {@link GoalEntries}, Vorschläge und der Text selbst als Befehl. */
final class GoalSearch {

    private final GoalEntries entries;
    private final Set<String> phases;
    private final CommandCompletion completion;
    private final boolean loaded;

    /** @param loaded ist bekannt, was es gibt? Vorher steht ein angefangenes Wort nicht als Befehl da: Vielleicht passt es ja */
    GoalSearch(@NotNull GoalEntries.Available available, @NotNull GoalEntries entries, boolean loaded) {
        this.entries = entries;
        this.phases = new HashSet<>(available.phases());
        this.completion = new CommandCompletion(available.commonPhases(), available.phases(), entries.plugins().goalNames(),
                available.profiles());
        this.loaded = loaded;
    }

    /**
     * Ein vollständiger Befehl steht oben, davor nur, was genau so heißt. Sonst kommen zuerst die Einträge, dann die
     * Vorschläge, und der Text selbst steht ganz unten.
     */
    @NotNull List<GoalEntries.Hit> find(@NotNull String text) {
        List<GoalEntries.Hit> found = entries.find(text);
        TypedCommand typed = TypedCommand.of(text);
        if (typed.isEmpty()) {
            return found;
        }
        GoalEntry.Command command = new GoalEntry.Command(typed);
        List<GoalEntries.Hit> same = new ArrayList<>();
        List<GoalEntries.Hit> others = new ArrayList<>();
        Set<GoalEntry> known = new HashSet<>();
        boolean listed = false;
        for (GoalEntries.Hit hit : found) {
            known.add(hit.entry());
            boolean named = isNamed(hit.entry(), text.trim(), typed.text());
            (named ? same : others).add(hit);
            listed |= hit.entry().equals(command)
                    || named && typed.words().size() == 1 && !(hit.entry() instanceof GoalEntry.Unavailable);
        }
        for (GoalEntries.Hit suggestion : completion.suggestions(typed)) {
            if (!known.contains(suggestion.entry())) {
                others.add(suggestion);
            }
        }
        List<GoalEntries.Hit> own = listed ? List.of() : List.of(new GoalEntries.Hit(command, GoalEntries.Mark.TYPED, List.of()));
        List<GoalEntries.Hit> out = new ArrayList<>(same);
        if (isComplete(typed)) {
            out.addAll(own);
            out.addAll(others);
        } else {
            out.addAll(others);
            if (loaded) {
                out.addAll(own);
            }
        }
        return out;
    }

    private static boolean isNamed(GoalEntry entry, String text, String command) {
        return entry instanceof GoalEntry.Command ? entry.name().equals(command)
                : entry.name().equalsIgnoreCase(command) || entry.name().equalsIgnoreCase(text);
    }

    /**
     * Mehr als ein Argument, und jedes ist eine bekannte Phase, ein Goal mit Doppelpunkt oder eine Option samt Wert. Das
     * letzte ist nicht nur der Anfang eines bekannten Goals oder Profils.
     */
    private boolean isComplete(TypedCommand typed) {
        List<String> arguments = typed.arguments();
        if (typed.open() || arguments.size() < 2) {
            return false;
        }
        MavenArguments all = new MavenArguments(arguments);
        if (all.optionWithoutValue() != null || completion.isUnfinished(typed)) {
            return false;
        }
        Set<Integer> goals = all.goals();
        for (int i = 0; i < arguments.size(); i++) {
            String argument = arguments.get(i);
            MavenOption option = MavenOption.named(argument);
            if (option != null && option.takesValue()) {
                i++;
            } else if (goals.contains(i) ? !phases.contains(argument) && !isGoal(argument) : !MavenOption.isWhole(argument)) {
                return false;
            }
        }
        return true;
    }

    /** {@code präfix:goal} oder mit Koordinaten davor; nach dem letzten Doppelpunkt muss schon etwas stehen. */
    private static boolean isGoal(String argument) {
        int colon = argument.lastIndexOf(':');
        return colon > 0 && colon < argument.length() - 1;
    }
}
