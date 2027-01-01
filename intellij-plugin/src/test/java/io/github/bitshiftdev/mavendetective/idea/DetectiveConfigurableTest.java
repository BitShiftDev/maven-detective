package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.UIUtil;
import com.intellij.util.xmlb.XmlSerializerUtil;

import javax.swing.JComponent;
import java.util.List;

/**
 * Einstellungsseite <i>Tools | Maven Detective</i>: zeigt den gespeicherten Stand, merkt Änderungen, schreibt sie
 * mit „Apply“ und verweigert ungültige Ordner und Adressen, ohne etwas zu speichern.
 */
public class DetectiveConfigurableTest extends BasePlatformTestCase {

    private DetectiveSettings.State before;
    private DetectiveConfigurable page;
    private JComponent panel;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        before = XmlSerializerUtil.createCopy(DetectiveSettings.getInstance().getState());
        page = new DetectiveConfigurable();
        panel = page.createComponent();
        page.reset();
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            page.disposeUIResources();
            DetectiveSettings.getInstance().loadState(before);
            MavenDetectiveBundle.reload();
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    private JBCheckBox box(String key) {
        String text = MavenDetectiveBundle.message(key);
        for (JBCheckBox b : UIUtil.findComponentsOfType(panel, JBCheckBox.class)) {
            if (text.equals(b.getText())) {
                return b;
            }
        }
        throw new AssertionError("Schalter fehlt: " + key);
    }

    private JBTextField nexus() {
        List<JBTextField> fields = UIUtil.findComponentsOfType(panel, JBTextField.class);
        for (JBTextField f : fields) {
            if (MavenDetectiveBundle.message("settings.preflight.nexus").equals(f.getAccessibleContext().getAccessibleName())) {
                return f;
            }
        }
        throw new AssertionError("Feld für den Nexus fehlt");
    }

    private TextFieldWithBrowseButton snapshotDir() {
        return UIUtil.findComponentOfType(panel, TextFieldWithBrowseButton.class);
    }

    @SuppressWarnings("unchecked")
    private ComboBox<MavenDetectiveBundle.Language> language() {
        return UIUtil.findComponentOfType(panel, ComboBox.class);
    }

    public void testZeigtDenGespeichertenStandUndIstUnveraendert() {
        DetectiveSettings s = DetectiveSettings.getInstance();
        s.setNotifyRedBuild(false);
        s.setPreflightNexus("https://nexus.example.com/repository/public");
        page.reset();

        assertFalse(box("settings.notify").isSelected());
        assertEquals(s.isRebuildAfterFix(), box("settings.rebuild").isSelected());
        assertEquals(s.isPreviewPomFixes(), box("settings.preview").isSelected());
        assertEquals("https://nexus.example.com/repository/public", nexus().getText());
        assertEquals(s.getLanguage(), language().getItem());
        assertFalse(page.isModified());
    }

    /** Jeder Schalter: umlegen → geändert, „Apply“ → gespeichert, danach nicht mehr geändert. */
    public void testJederSchalterWirdGespeichert() throws Exception {
        record Toggle(String key, java.util.function.Function<DetectiveSettings, Boolean> value) {
        }
        List<Toggle> toggles = List.of(
                new Toggle("settings.mascot", DetectiveSettings::isShowMascot),
                new Toggle("settings.notify", DetectiveSettings::isNotifyRedBuild),
                new Toggle("settings.rebuild", DetectiveSettings::isRebuildAfterFix),
                new Toggle("settings.preview", DetectiveSettings::isPreviewPomFixes),
                new Toggle("settings.fold.downloads", DetectiveSettings::isFoldDownloads),
                new Toggle("settings.snapshots", DetectiveSettings::isSnapshots),
                new Toggle("settings.dependencies.tab", DetectiveSettings::isDependenciesTab),
                new Toggle("settings.starters", DetectiveSettings::isUsageViaStarters),
                new Toggle("settings.preflight", DetectiveSettings::isPreflight));
        DetectiveSettings s = DetectiveSettings.getInstance();
        for (Toggle t : toggles) {
            boolean old = t.value().apply(s);
            JBCheckBox b = box(t.key());
            assertEquals(t.key(), old, b.isSelected());

            b.setSelected(!old);
            assertTrue(t.key(), page.isModified());
            page.apply();

            assertEquals(t.key(), !old, (boolean) t.value().apply(s));
            assertFalse(t.key(), page.isModified());
        }
    }

    private boolean saysMavenHelperHidesTheTab() {
        for (JBLabel l : UIUtil.findComponentsOfType(panel, JBLabel.class)) {
            if (MavenDetectiveBundle.message("settings.dependencies.tab.maven.helper").equals(l.getText())) {
                return l.isVisible();
            }
        }
        throw new AssertionError("Hinweis auf Maven Helper fehlt");
    }

    private void showPage(DetectiveSettings.State state, boolean mavenHelper) {
        DetectiveSettings.getInstance().loadState(state);
        MavenHelperFake.setActive(mavenHelper, getTestRootDisposable());
        page.reset();
    }

    /** Mit und ohne Maven Helper, mit und ohne eigene Wahl. */
    public void testTabDependenciesFolgtMavenHelperNurOhneEigeneWahl() {
        showPage(new DetectiveSettings.State(), false);
        assertTrue(box("settings.dependencies.tab").isSelected());
        assertFalse(saysMavenHelperHidesTheTab());

        showPage(new DetectiveSettings.State(), true);
        assertFalse(box("settings.dependencies.tab").isSelected());
        assertTrue(saysMavenHelperHidesTheTab());

        for (boolean own : new boolean[] {true, false}) {
            for (boolean mavenHelper : new boolean[] {true, false}) {
                DetectiveSettings.State state = new DetectiveSettings.State();
                state.dependenciesTab = own;
                showPage(state, mavenHelper);
                assertEquals(own, box("settings.dependencies.tab").isSelected());
                assertFalse(saysMavenHelperHidesTheTab());
            }
        }
    }

    /** Auch wer andere Einstellungen speichert, während Maven Helper verschwindet, hat damit nichts gewählt. */
    public void testTabDependenciesWirdNurGespeichertWennDerNutzerIhnUmlegt() throws Exception {
        showPage(new DetectiveSettings.State(), true);
        MavenHelperFake.setActive(false, getTestRootDisposable());
        assertFalse(page.isModified());
        box("settings.notify").doClick();
        page.apply();
        assertNull(DetectiveSettings.getInstance().getState().dependenciesTab);
        assertTrue("ohne Maven Helper erscheint der Tab von selbst", DetectiveSettings.getInstance().isDependenciesTab());

        showPage(new DetectiveSettings.State(), true);
        box("settings.dependencies.tab").doClick();
        page.apply();
        assertEquals(Boolean.TRUE, DetectiveSettings.getInstance().getState().dependenciesTab);
        assertFalse("nicht mehr aus wegen Maven Helper", saysMavenHelperHidesTheTab());
    }

    public void testOrdnerUndNexusWerdenGetrimmtGespeichert() throws Exception {
        String dir = FileUtil.createTempDirectory("ablage", null, true).getPath();
        snapshotDir().setText("  " + dir + "  ");
        nexus().setText(" https://nexus.example.com/repository/public ");
        assertTrue(page.isModified());

        page.apply();

        assertEquals(dir, DetectiveSettings.getInstance().getSnapshotDir());
        assertEquals("https://nexus.example.com/repository/public", DetectiveSettings.getInstance().getPreflightNexus());
        assertFalse("getrimmt verglichen", page.isModified());
    }

    public void testRelativerOrdnerWirdVerweigertUndNichtsGespeichert() {
        boolean notify = DetectiveSettings.getInstance().isNotifyRedBuild();
        box("settings.notify").setSelected(!notify);
        snapshotDir().setText("relativ/ordner");

        assertThrows(ConfigurationException.class, () -> page.apply());

        assertEquals("", DetectiveSettings.getInstance().getSnapshotDir());
        assertEquals("auch die übrigen Änderungen nicht", notify, DetectiveSettings.getInstance().isNotifyRedBuild());
        assertTrue(page.isModified());
    }

    public void testUngueltigeNexusAdresseWirdVerweigert() {
        nexus().setText("nexus ohne schema");
        try {
            page.apply();
            fail("ungültige Adresse gespeichert");
        } catch (ConfigurationException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("nexus ohne schema"));
        }
        assertEquals("", DetectiveSettings.getInstance().getPreflightNexus());
    }

    /** Ohne Schnappschüsse kein Ordner, ohne Preflight kein Nexus. */
    public void testAbhaengigeFelderFolgenIhremSchalter() {
        box("settings.snapshots").setSelected(true);
        assertTrue(snapshotDir().isEnabled());
        box("settings.snapshots").setSelected(false);
        assertFalse(snapshotDir().isEnabled());

        box("settings.preflight").setSelected(true);
        assertTrue(nexus().isEnabled());
        box("settings.preflight").setSelected(false);
        assertFalse(nexus().isEnabled());
    }

    public void testSpracheWirktNachApplySofortAufDieTexte() throws Exception {
        language().setItem(MavenDetectiveBundle.Language.GERMAN);
        assertTrue(page.isModified());
        page.apply();
        assertEquals(MavenDetectiveBundle.Language.GERMAN, DetectiveSettings.getInstance().getLanguage());
        assertEquals("Diagnose anzeigen", MavenDetectiveBundle.message("notification.show.diagnosis"));

        language().setItem(MavenDetectiveBundle.Language.ENGLISH);
        page.apply();
        assertEquals("Show Diagnosis", MavenDetectiveBundle.message("notification.show.diagnosis"));
    }

    public void testIdUndTitelAusDemBundle() {
        assertEquals(DetectiveConfigurable.ID, page.getId());
        assertEquals(MavenDetectiveBundle.message("settings.title"), page.getDisplayName());
    }
}
