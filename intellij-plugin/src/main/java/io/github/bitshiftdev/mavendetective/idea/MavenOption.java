package io.github.bitshiftdev.mavendetective.idea;

import io.github.bitshiftdev.mavendetective.core.Secrets;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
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

    /** Ist das nächste Argument ein Passwort im Klartext? Am Namen einer Property ist es nicht zu erkennen. */
    static boolean isSecretNext(@NotNull String argument) {
        MavenOption option = named(argument);
        return option == ENCRYPT_PASSWORD || option == ENCRYPT_MASTER_PASSWORD;
    }

    /** {@code --encrypt-password=…} ohne das Passwort; {@code null}: Das Argument ist etwas anderes. */
    static @Nullable String withoutPassword(@NotNull String argument) {
        int assigned = argument.indexOf('=');
        return assigned > 0 && isSecretNext(argument.substring(0, assigned)) ? argument.substring(0, assigned + 1) + Secrets.MASK : null;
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
