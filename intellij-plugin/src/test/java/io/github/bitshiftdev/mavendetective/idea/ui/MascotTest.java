package io.github.bitshiftdev.mavendetective.idea.ui;

import com.intellij.openapi.util.IconLoader;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.JBUI;

import javax.swing.Icon;

/** Jede Pose von Pom liegt klein und groß im Plugin, in der Größe, in der er erscheinen soll. */
public class MascotTest extends BasePlatformTestCase {

    /** In Tests liefert die Plattform sonst nur Platzhalter von 1 × 1 Pixel. */
    @Override
    protected void setUp() throws Exception {
        super.setUp();
        IconLoader.activate();
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            IconLoader.deactivate();
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    private static void assertSize(String pose, int width, int height, Icon icon) {
        assertEquals(pose, JBUI.scale(width), icon.getIconWidth());
        assertEquals(pose, JBUI.scale(height), icon.getIconHeight());
    }

    public void testJedePoseLiegtKleinUndGrossBereit() {
        for (Mascot pose : Mascot.values()) {
            assertSize(pose.name(), 48, 46, pose.icon());
            assertSize(pose.name(), 96, 102, pose.largeIcon());
        }
    }
}
