package io.github.bitshiftdev.mavendetective.idea.ui;

import com.intellij.openapi.util.IconLoader;
import com.intellij.util.ui.JBUI;
import io.github.bitshiftdev.mavendetective.idea.DetectiveSettings;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;

/**
 * Pom, das Maskottchen: ein Fuchs mit Hut in leeren Bereichen und auf der Karte ohne Diagnose. Er ist Schmuck; was
 * er zeigt, sagt der Text daneben, und jede Stelle muss ohne ihn verständlich sein, denn in den Einstellungen lässt
 * er sich ausblenden. Wofür welche Pose gedacht ist, steht in {@code docs/mascot/README.md}, die Bilder erzeugt
 * {@code tools/mascot/draw.py}.
 */
public enum Mascot {
    /** Grundform. */
    CALM("ruhig"),
    /** Etwas ist geschafft: grüner Build, nichts zu beanstanden. */
    HAPPY("freude"),
    /** Hier erscheint gleich etwas: noch nicht geprüft. */
    LOOKING("schaut"),
    /** Etwas läuft und dauert. */
    THINKING("denkt"),
    /** Suche oder Filter lassen nichts übrig. */
    SURPRISED("staunt"),
    /** Etwas ist gescheitert, und die Ursache ist nicht zu erkennen. */
    SAD("traurig"),
    /** Hier gibt es nichts zu tun: kein Maven-Projekt. */
    ASLEEP("schlaeft"),
    /** Begrüßung, bei genug Platz in der großen Fassung. */
    WAVING("winkt");

    /** Unter dieser Höhe (unskaliert) braucht der Text den Platz allein, etwa im flachen Tool-Window. */
    static final int MIN_HEIGHT = 170;
    /** Ab dieser Höhe (unskaliert) winkt Pom in der großen Fassung. */
    static final int MIN_HEIGHT_LARGE = 260;

    private final Icon icon;
    private final Icon largeIcon;

    Mascot(@NotNull String file) {
        this.icon = load("pom-" + file);
        this.largeIcon = load("pom-gross-" + file);
    }

    private static @NotNull Icon load(@NotNull String file) {
        return IconLoader.getIcon("/mascot/" + file + ".svg", Mascot.class);
    }

    /** Kleine Fassung, 48 × 46, für Meldungen und leere Bereiche; unabhängig von der Einstellung. */
    public @NotNull Icon icon() {
        return icon;
    }

    /** Große Fassung, 96 × 102, für große Flächen; unabhängig von der Einstellung. */
    public @NotNull Icon largeIcon() {
        return largeIcon;
    }

    /** Die kleine Fassung; {@code null}, wenn Pom in den Einstellungen ausgeblendet ist. */
    public @Nullable Icon visibleIcon() {
        return DetectiveSettings.getInstance().isShowMascot() ? icon : null;
    }

    /**
     * Die Fassung, die in einen {@code height} Pixel hohen Bereich passt; {@code null}, wenn Pom ausgeblendet oder der
     * Bereich zu flach ist.
     */
    @Nullable Icon iconFor(int height) {
        if (height < JBUI.scale(MIN_HEIGHT) || !DetectiveSettings.getInstance().isShowMascot()) {
            return null;
        }
        return this == WAVING && height >= JBUI.scale(MIN_HEIGHT_LARGE) ? largeIcon : icon;
    }
}
