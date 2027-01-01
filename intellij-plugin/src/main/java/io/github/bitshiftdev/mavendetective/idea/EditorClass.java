package io.github.bitshiftdev.mavendetective.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Offene Java- oder Kotlin-Datei mit der Stelle der Einfügemarke.
 *
 * @param packageName leer: Default-Package
 * @param fileName    ohne Endung
 * @param className   Klasse an der Einfügemarke, verschachtelt als {@code Aussen$Innen}; {@code null}: die Datei hat keine
 * @param method      Methode an der Einfügemarke, sonst {@code null}
 */
record EditorClass(@NotNull String packageName, @NotNull String fileName, @Nullable String className, @Nullable String method) {

    /** Setzt das Package davor. */
    @NotNull String qualified(@NotNull String name) {
        return packageName.isEmpty() ? name : packageName + "." + name;
    }

    /** {@code Klasse#methode}, wie Surefire es versteht; ohne Methode nur die Klasse, ohne Klasse {@code null}. */
    @Nullable String classWithMethod() {
        return className == null || method == null ? className : className + "#" + method;
    }
}
