package io.github.bitshiftdev.mavendetective.idea.ui;

import com.intellij.openapi.util.IconLoader;
import com.intellij.util.ui.JBUI;
import io.github.bitshiftdev.mavendetective.idea.DetectiveSettings;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;

/**
 * Pom, das Maskottchen: der Fuchs mit Hut steht in leeren Bereichen und auf der Karte ohne Diagnose. Er ist
 * Schmuck; was er zeigt, sagt der Text daneben. Jede Stelle muss ohne ihn verständlich sein, denn in den
 * Einstellungen lässt er sich ausblenden. Wofür welche Pose gedacht ist, steht in {@code docs/mascot/README.md},
 * die Bilder erzeugt {@code tools/mascot/draw.py}.
 */
public enum Mascot {
    /** Etwas ist geschafft: grüner Build, nichts zu beanstanden. */
    HAPPY("freude"),
    /** Hier erscheint gleich etwas: noch nicht geprüft. */
    LOOKING("schaut"),
    /** Suche oder Filter lassen nichts übrig. */
    SURPRISED("staunt"),
    /** Gescheitert, und die Ursache ist nicht zu erkennen. */
    SAD("traurig"),
    /** Hier gibt es nichts zu tun: kein Maven-Projekt. */
    ASLEEP("schlaeft"),
    /** Begrüßung, bei genug Platz in der großen Fassung. */
    WAVING("winkt");

    /** Unter dieser Höhe (unskaliert) braucht der Text den Platz allein, etwa im flachen Tool-Window. */
    static final int MIN_HEIGHT = 170;
    /** Ab dieser Höhe (unskaliert) winkt Pom in der großen Fassung. */
    static final int MIN_HEIGHT_LARGE = 260;
    private static final Icon WAVING_LARGE = load("gross-winkt");

    private final Icon icon;

    Mascot(@NotNull String file) {
        this.icon = load(file);
    }

    private static @NotNull Icon load(@NotNull String file) {
        return IconLoader.getIcon("/mascot/pom-" + file + ".svg", Mascot.class);
    }

    /** Die kleine Fassung; {@code null}, wenn Pom ausgeblendet ist. */
    public @Nullable Icon icon() {
        return DetectiveSettings.getInstance().isShowMascot() ? icon : null;
    }

    /** Die Fassung, die in einen {@code height} Pixel hohen Bereich passt; {@code null}: ausgeblendet oder zu flach. */
    @Nullable Icon iconFor(int height) {
        if (height < JBUI.scale(MIN_HEIGHT)) {
            return null;
        }
        Icon small = icon();
        return small != null && this == WAVING && height >= JBUI.scale(MIN_HEIGHT_LARGE) ? WAVING_LARGE : small;
    }
}
