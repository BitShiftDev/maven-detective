package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.ide.plugins.PluginManager;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.openapi.util.Disposer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;

/** Das Plugin Maven Helper: Es bringt selbst einen Tab in der {@code pom.xml} mit, der unserem ähnelt. */
final class MavenHelper {

    private static final String PLUGIN_ID = "MavenRunHelper";

    /** Nur für Tests; {@code null}: die installierten Plugins fragen. */
    private static volatile @Nullable Boolean activeForTests;

    private MavenHelper() {
    }

    /** Ist das Plugin installiert und nicht abgeschaltet? */
    static boolean isActive() {
        Boolean test = activeForTests;
        return test != null ? test : PluginManager.getInstance().findEnabledPlugin(PluginId.getId(PLUGIN_ID)) != null;
    }

    @TestOnly
    static void useForTests(boolean active, @NotNull Disposable parent) {
        activeForTests = active;
        Disposer.register(parent, () -> activeForTests = null);
    }
}
