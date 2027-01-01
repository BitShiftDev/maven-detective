package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.IconLoader;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;
import com.intellij.util.xmlb.XmlSerializerUtil;
import io.github.bitshiftdev.mavendetective.idea.ui.Mascot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

/** Pom auf der Karte im Build Doctor: grüner Lauf und Lauf ohne erkannte Ursache; ausblendbar ohne Neuöffnen. */
public class MascotCardTest extends BasePlatformTestCase {

    private DetectiveSettings.State settingsBefore;
    private BuildDoctorPanel panel;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        IconLoader.activate();
        settingsBefore = XmlSerializerUtil.createCopy(DetectiveSettings.getInstance().getState());
        DetectiveSettings.getInstance().setSnapshots(false);   // keine Schnappschüsse im echten Home
        panel = new BuildDoctorPanel(getProject());
        Disposer.register(getTestRootDisposable(), panel);
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            IconLoader.deactivate();
            DetectiveSettings.getInstance().loadState(settingsBefore);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    private void greenRun() {
        BuildDoctorService.getInstance(getProject()).recordGreen(null, new IdeMaven.StartedRun("mvn verify", null), 1_000);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
    }

    private static void showMascot(boolean show) {
        DetectiveSettings.getInstance().setShowMascot(show);
        DetectiveSettings.fireChanged();
    }

    private static boolean shows(@NotNull JComponent component, @NotNull Mascot pose) {
        for (JLabel label : UIUtil.findComponentsOfType(component, JLabel.class)) {
            if (label.getIcon() == pose.icon()) {
                return true;
            }
        }
        return false;
    }

    /** Die Karte des grünen Laufs, {@code null}: nicht zu sehen. */
    private @Nullable JPanel greenCard() {
        String title = MavenDetectiveBundle.message("card.green.title");
        for (JPanel p : UIUtil.findComponentsOfType(panel, JPanel.class)) {
            if (title.equals(p.getAccessibleContext().getAccessibleName())) {
                return p;
            }
        }
        return null;
    }

    public void testFreutSichAufDerKarteEinesGruenenLaufs() {
        greenRun();
        assertNotNull(greenCard());
        assertTrue(shows(panel, Mascot.HAPPY));
    }

    public void testTraurigWennDieUrsacheNichtZuErkennenIst() {
        BuildDoctorService.Run run = new BuildDoctorService.Run(false, 0, null, "app [verify]", null);
        JComponent card = new DiagnosisCard(getProject(), panel).red(run, 0, i -> { });
        assertTrue(shows(card, Mascot.SAD));
    }

    public void testAusblendenWirktAufDieOffeneKarteUndZurueck() {
        greenRun();
        showMascot(false);
        assertNotNull("Karte bleibt", greenCard());
        assertFalse(shows(panel, Mascot.HAPPY));
        showMascot(true);
        assertTrue(shows(panel, Mascot.HAPPY));
    }

    /** Ein Neuaufbau klappte Abschnitte zu und scrollte nach oben – nur beim Umschalten von Pom nötig. */
    public void testAndereEinstellungenLassenDieKarteStehen() {
        greenRun();
        JPanel before = greenCard();
        assertNotNull(before);
        DetectiveSettings.getInstance().setNotifyRedBuild(!DetectiveSettings.getInstance().isNotifyRedBuild());
        DetectiveSettings.fireChanged();
        assertSame(before, greenCard());
    }
}
