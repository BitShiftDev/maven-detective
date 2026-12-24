package io.github.bitshiftdev.mavendetective.idea.ui;

import com.intellij.openapi.util.IconLoader;
import org.jetbrains.annotations.NotNull;

import javax.swing.Icon;

/**
 * Pom, das Maskottchen: ein Fuchs mit Hut. Er ist Schmuck; was er zeigt, sagt der Text daneben, und jede Stelle
 * muss ohne ihn verständlich sein. Noch ist er nirgends in der Oberfläche eingebaut. Wofür welche Pose gedacht ist,
 * steht in {@code docs/mascot/README.md}, die Bilder erzeugt {@code tools/mascot/draw.py}.
 */
public enum Mascot {
    /** Grundform. */
    CALM("ruhig"),
    /** Etwas ist geschafft. */
    HAPPY("freude"),
    /** Hier erscheint gleich etwas. */
    LOOKING("schaut"),
    /** Etwas läuft und dauert. */
    THINKING("denkt"),
    /** Suche oder Filter lassen nichts übrig. */
    SURPRISED("staunt"),
    /** Etwas ist gescheitert. */
    SAD("traurig"),
    /** Hier gibt es nichts zu tun. */
    ASLEEP("schlaeft"),
    /** Begrüßung. */
    WAVING("winkt");

    private final Icon icon;
    private final Icon largeIcon;

    Mascot(@NotNull String file) {
        this.icon = load("pom-" + file);
        this.largeIcon = load("pom-gross-" + file);
    }

    private static @NotNull Icon load(@NotNull String file) {
        return IconLoader.getIcon("/mascot/" + file + ".svg", Mascot.class);
    }

    /** Kleine Fassung, 48 × 46, für Meldungen und leere Bereiche. */
    public @NotNull Icon icon() {
        return icon;
    }

    /** Große Fassung, 96 × 102, für große Flächen. */
    public @NotNull Icon largeIcon() {
        return largeIcon;
    }
}
