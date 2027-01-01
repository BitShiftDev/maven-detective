package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.util.Disposer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Stellt ein, ob das Plugin Maven Helper in einem Test als aktiv gilt; es ist in der Test-IDE nicht installiert. */
final class MavenHelperFake {

    /** Entfernt das Kennzeichen wieder; {@code null}, solange Maven Helper als nicht aktiv gilt. */
    private static @Nullable Disposable marker;

    private MavenHelperFake() {
    }

    /** Gilt bis zum nächsten Aufruf, längstens bis {@code parent} entsorgt wird. */
    static void setActive(boolean active, @NotNull Disposable parent) {
        if (marker != null) {
            Disposer.dispose(marker);
        }
        if (active) {
            Disposable added = Disposer.newDisposable(parent, "Maven Helper");
            Disposer.register(added, () -> marker = null);
            marker = added;
            MavenHelper.EP_NAME.getPoint().registerExtension(new MavenHelper(), added);
        }
    }
}
