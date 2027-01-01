package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.extensions.ExtensionPointName;

/**
 * Das Plugin Maven Helper: Es bringt selbst einen Tab in der {@code pom.xml} mit, der unserem ähnelt.
 * <p>
 * Ob es aktiv ist, sagt eine optionale Abhängigkeit: {@code META-INF/maven-helper.xml} meldet diese Klasse als
 * Kennzeichen an, und die Plattform liest die Datei nur, wenn Maven Helper installiert und nicht abgeschaltet ist. Die
 * Methoden, die nach installierten Plugins fragen, sind ab 2026.2 intern.
 */
public final class MavenHelper {

    static final ExtensionPointName<MavenHelper> EP_NAME =
            new ExtensionPointName<>("io.github.bitshiftdev.mavendetective.mavenHelper");

    /** Ist das Plugin installiert und nicht abgeschaltet? */
    static boolean isActive() {
        return EP_NAME.hasAnyExtensions();
    }
}
