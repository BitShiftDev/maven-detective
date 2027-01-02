package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.Secrets;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Optionen von Maven 3.9 und 4, soweit sie beim Zerlegen und Vervollständigen eines Befehls zählen. Eine eigene Liste, weil
 * {@code MavenCommandLineOptions} der IDE nicht sagt, welche einen Wert verlangen, und nur englische Erklärungen hat.
 */
enum MavenOption {
    SKIP_TESTS("-DskipTests", null, false, "option.skip.tests"),
    DEFINE("-D", "--define", true, "option.define"),
    PROFILES("-P", "--activate-profiles", true, "option.profiles"),
    OFFLINE("-o", "--offline", false, "option.offline"),
    UPDATE_SNAPSHOTS("-U", "--update-snapshots", false, "option.update.snapshots"),
    NO_SNAPSHOT_UPDATES("-nsu", "--no-snapshot-updates", false, "option.no.snapshot.updates"),
    PROJECTS("-pl", "--projects", true, "option.projects"),
    ALSO_MAKE("-am", "--also-make", false, "option.also.make"),
    ALSO_MAKE_DEPENDENTS("-amd", "--also-make-dependents", false, "option.also.make.dependents"),
    RESUME_FROM("-rf", "--resume-from", true, "option.resume.from"),
    THREADS("-T", "--threads", true, "option.threads"),
    FAIL_AT_END("-fae", "--fail-at-end", false, "option.fail.at.end"),
    FAIL_FAST("-ff", "--fail-fast", false, "option.fail.fast"),
    FAIL_NEVER("-fn", "--fail-never", false, "option.fail.never"),
    FILE("-f", "--file", true, "option.file"),
    NON_RECURSIVE("-N", "--non-recursive", false, "option.non.recursive"),
    ERRORS("-e", "--errors", false, "option.errors"),
    /** Ohne lange Form: {@code --debug} hält in Maven 4 die JVM an und wartet auf einen Debugger. */
    DEBUG("-X", null, false, "option.debug"),
    QUIET("-q", "--quiet", false, "option.quiet"),
    BATCH_MODE("-B", "--batch-mode", false, "option.batch.mode"),
    NO_TRANSFER_PROGRESS("-ntp", "--no-transfer-progress", false, "option.no.transfer.progress"),
    SHOW_VERSION("-V", "--show-version", false, "option.show.version"),
    VERSION("-v", "--version", false, "option.version"),
    HELP("-h", "--help", false, "option.help"),
    SETTINGS("-s", "--settings", true, "option.settings"),
    GLOBAL_SETTINGS("-gs", "--global-settings", true, "option.global.settings"),
    TOOLCHAINS("-t", "--toolchains", true, "option.toolchains"),
    GLOBAL_TOOLCHAINS("-gt", "--global-toolchains", true, "option.global.toolchains"),
    LOG_FILE("-l", "--log-file", true, "option.log.file"),
    STRICT_CHECKSUMS("-C", "--strict-checksums", false, "option.strict.checksums"),
    LAX_CHECKSUMS("-c", "--lax-checksums", false, "option.lax.checksums"),
    BUILDER("-b", "--builder", true, "option.builder"),
    COLOR(null, "--color", true, "option.color"),
    // Beim Zerlegen zu kennen, aber nicht vorgeschlagen: veraltet oder nicht in Maven 3 und 4 dasselbe
    LONG_DEBUG(null, "--debug", false, null),
    VERBOSE(null, "--verbose", false, null),
    RESUME("-r", "--resume", false, null),
    NON_INTERACTIVE(null, "--non-interactive", false, null),
    FORCE_INTERACTIVE(null, "--force-interactive", false, null),
    FAIL_ON_SEVERITY("-fos", "--fail-on-severity", true, null),
    AT_FILE("-af", "--at-file", true, null),
    CACHE_NOT_FOUND("-canf", "--cache-artifact-not-found", true, null),
    DESCRIPTOR_POLICY("-sadp", "--strict-artifact-descriptor-policy", true, null),
    IGNORE_TRANSITIVE_REPOSITORIES("-itr", "--ignore-transitive-repositories", false, null),
    LEGACY_LOCAL_REPOSITORY("-llr", "--legacy-local-repository", false, null),
    ENCRYPT_MASTER_PASSWORD("-emp", "--encrypt-master-password", true, null),
    ENCRYPT_PASSWORD("-ep", "--encrypt-password", true, null),
    PROJECT_SETTINGS("-ps", "--project-settings", true, null),
    INSTALLATION_SETTINGS("-is", "--install-settings", true, null),
    INSTALLATION_TOOLCHAINS("-it", "--install-toolchains", true, null),
    RAW_STREAMS(null, "--raw-streams", false, null);

    private static final Map<String, MavenOption> BY_NAME = new HashMap<>();

    static {
        for (MavenOption o : values()) {
            if (o.flag != null) {
                BY_NAME.put(o.flag, o);
            }
            if (o.longForm != null) {
                BY_NAME.put(o.longForm, o);
            }
        }
    }

    private final @Nullable String flag;
    private final @Nullable String longForm;
    private final boolean takesValue;
    private final @Nullable String textKey;

    MavenOption(@Nullable String flag, @Nullable String longForm, boolean takesValue, @Nullable String textKey) {
        this.flag = flag;
        this.longForm = longForm;
        this.takesValue = takesValue;
        this.textKey = textKey;
    }

    /** Die Option, die genau so heißt, kurz oder lang; {@code null}: keine bekannte. */
    static @Nullable MavenOption named(@NotNull String argument) {
        return BY_NAME.get(argument);
    }

    /**
     * Ist das Argument diese Option, mit oder ohne Wert daran? Maven nimmt auch {@code -settings x}, {@code -s=x} und bei
     * einem Buchstaben {@code -sx}; {@code -show-version} ist aber nicht {@code -s}.
     */
    boolean is(@NotNull String argument) {
        MavenOption option = withValue(argument);
        if (option != null) {
            return option == this;
        }
        return takesValue && flag != null && flag.length() == 2 && argument.startsWith(flag);
    }

    /**
     * Schalter, die zusammen in einem Wort stehen: {@code -oB} ist für Maven {@code -o -B}. Leer, wenn das Wort etwas
     * anderes ist, auch ein einzelner Schalter.
     */
    static @NotNull List<String> flagsIn(@NotNull String argument) {
        if (argument.length() < 3 || argument.charAt(0) != '-' || withValue(argument) != null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (char c : argument.substring(1).toCharArray()) {
            MavenOption option = named("-" + c);
            if (option == null || option.takesValue) {
                return List.of();
            }
            out.add("-" + c);
        }
        return out;
    }

    /** Wert, der an dieser Option hängt: {@code -Tx}, {@code -T=x}; {@code null}: Er folgt als eigenes Argument. */
    @Nullable String valueIn(@NotNull String argument) {
        int assigned = argument.indexOf('=');
        if (withValue(argument) == this) {
            return assigned < 0 ? null : argument.substring(assigned + 1);
        }
        return argument.substring(assigned == 2 ? 3 : 2);
    }

    /** Die Option vor einem {@code =} oder allein, lang auch mit einem Strich; {@code null}: keine bekannte. */
    private static @Nullable MavenOption withValue(String argument) {
        int assigned = argument.indexOf('=');
        String name = assigned < 0 ? argument : argument.substring(0, assigned);
        MavenOption option = named(name);
        return option == null && name.startsWith("-") ? named("-" + name) : option;
    }

    /**
     * Das Argument ohne sein Geheimnis, wo {@link Secrets#mask} es nicht oder nicht ganz erkennt: Passwort zum Verschlüsseln
     * und Property hinter {@code -D} mit Leerzeichen oder {@code --define=}.
     *
     * @param before das Argument davor; {@code null}: keines
     * @return {@code null}: kein solches Geheimnis
     */
    static @Nullable String withoutSecret(@Nullable String before, @NotNull String argument) {
        MavenOption option = before == null ? null : named(before);
        if (isPassword(option)) {
            return Secrets.MASK;
        }
        int assigned = argument.indexOf('=');
        if (assigned > 0 && isPassword(withValue(argument))) {
            return argument.substring(0, assigned + 1) + Secrets.MASK;
        }
        int start = option == DEFINE ? 0 : assigned > 0 && withValue(argument) == DEFINE ? assigned + 1 : -1;
        int value = start < 0 ? 0 : argument.indexOf('=', start) + 1;
        return value > 0 && Secrets.isSecret(argument.substring(start, value - 1), argument.substring(value))
                ? argument.substring(0, value) + Secrets.MASK : null;
    }

    /** Enthält eines dieser Argumente ein Geheimnis? */
    static boolean hasSecret(@NotNull List<String> arguments) {
        String before = null;
        for (String argument : arguments) {
            if (withoutSecret(before, argument) != null || !argument.equals(Secrets.mask(argument))) {
                return true;
            }
            before = argument;
        }
        return false;
    }

    private static boolean isPassword(@Nullable MavenOption option) {
        return option == ENCRYPT_PASSWORD || option == ENCRYPT_MASTER_PASSWORD;
    }

    /** {@code null}: gibt es nur lang. */
    @Nullable String flag() {
        return flag;
    }

    /** {@code null}: gibt es nur kurz. */
    @Nullable String longForm() {
        return longForm;
    }

    boolean takesValue() {
        return takesValue;
    }

    /** {@code null}: nicht zum Vorschlagen. */
    @Nls @Nullable String explanation() {
        return textKey == null ? null : MavenDetectiveBundle.message(textKey);
    }

    /**
     * Ist das Argument für sich eine ganze Option: ein Schalter oder Name und Wert in einem ({@code -Pci}, {@code -T4},
     * {@code --file=x})? Eine Option, deren Wert erst folgt, ist es nicht.
     */
    static boolean isWhole(@NotNull String argument) {
        MavenOption exact = named(argument);
        if (exact != null) {
            return !exact.takesValue;
        }
        int assigned = argument.startsWith("--") ? argument.indexOf('=') : -1;
        if (assigned > 0) {
            MavenOption option = named(argument.substring(0, assigned));
            return option != null && option.takesValue && assigned < argument.length() - 1;
        }
        // Nur die Optionen, deren Wert man üblicherweise anhängt: „-fa“ ist eher ein angefangenes „-fae“ als eine POM „a“
        return argument.startsWith("-D") || argument.startsWith("-P")
                || argument.startsWith("-T") && Character.isDigit(argument.charAt(2));
    }
}
