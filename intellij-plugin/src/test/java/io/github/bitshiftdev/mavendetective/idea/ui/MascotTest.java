package io.github.bitshiftdev.mavendetective.idea.ui;

import com.intellij.openapi.util.IconLoader;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.SimpleColoredComponent;
import com.intellij.ui.components.JBPanelWithEmptyText;
import com.intellij.util.ui.JBUI;
import io.github.bitshiftdev.mavendetective.idea.DetectiveSettings;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import javax.swing.JComponent;

/** Pom steht über dem Text leerer Bereiche, wenn Platz ist und die Einstellung ihn zeigt. */
public class MascotTest extends BasePlatformTestCase {

    private static final String TEXT = "Not checked yet.";

    private final JBPanelWithEmptyText owner = new JBPanelWithEmptyText();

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
            DetectiveSettings.getInstance().setShowMascot(true);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    private void show(Mascot pose, int height) {
        owner.setSize(JBUI.scale(400), JBUI.scale(height));
        IntroText.show(owner, pose, TEXT, null, null, null);
    }

    private @Nullable Icon shownIcon() {
        for (JComponent c : owner.getEmptyText().getWrappedFragmentsIterable()) {
            if (c instanceof SimpleColoredComponent line && line.getIcon() != null) {
                return line.getIcon();
            }
        }
        return null;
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

    public void testStehtUeberDemTextUndDerTextBleibtLesbar() {
        show(Mascot.LOOKING, Mascot.MIN_HEIGHT);
        assertSame(Mascot.LOOKING.icon(), shownIcon());
        assertEquals(TEXT, owner.getEmptyText().getText());
    }

    public void testImFlachenBereichNurDerText() {
        show(Mascot.LOOKING, Mascot.MIN_HEIGHT - 1);
        assertNull(shownIcon());
        assertEquals(TEXT, owner.getEmptyText().getText());
    }

    public void testWinktBeiGenugPlatzGross() {
        show(Mascot.WAVING, Mascot.MIN_HEIGHT_LARGE);
        assertSame(Mascot.WAVING.largeIcon(), shownIcon());
    }

    public void testAusblendenWirktAufOffeneSeitenUndZurueck() {
        show(Mascot.HAPPY, Mascot.MIN_HEIGHT);
        DetectiveSettings.getInstance().setShowMascot(false);
        IntroText.refresh(owner);
        assertNull(shownIcon());
        assertEquals(TEXT, owner.getEmptyText().getText());

        DetectiveSettings.getInstance().setShowMascot(true);
        IntroText.refresh(owner);
        assertNotNull(shownIcon());
    }

    public void testFremderTextBleibtBeimAuffrischenStehen() {
        show(Mascot.HAPPY, Mascot.MIN_HEIGHT);
        owner.getEmptyText().setText("Loading …");
        IntroText.refresh(owner);
        assertEquals("Loading …", owner.getEmptyText().getText());
        assertNull(shownIcon());
    }
}
