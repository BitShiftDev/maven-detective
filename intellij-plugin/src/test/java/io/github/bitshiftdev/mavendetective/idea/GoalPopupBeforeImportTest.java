package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.RunManager;
import com.intellij.testFramework.PlatformTestUtil;

import java.util.List;

/** Das Popup, solange die IDE das Maven-Projekt noch nicht geladen hat. */
public class GoalPopupBeforeImportTest extends GoalPopupTestCase {

    private static final String NOT_LOADED = "The Maven project is not loaded yet. Try again when the import has finished.";

    @Override
    boolean importsOnSetUp() {
        return false;
    }

    public void testNachDemImportGehtEsImSelbenPopupWeiter() throws Exception {
        openFor(editor(file("core/src/main/java/A.java")));
        type("verify");
        assertEquals("Target: not known yet", target());
        assertEquals(NOT_LOADED, reason());
        enter();
        tab();
        settled();
        assertFalse(popup.isDisposed());
        assertEquals(List.of(), lines);

        sync(7);
        PlatformTestUtil.waitWithEventsDispatching("Ziel", () -> target().equals("Target: core"), 30);
        assertNull(reason());
        assertEquals("verify", panel.search.getText());
        assertFalse(popup.isDisposed());
        enter();
        started("Run", "verify", "-pl", ":core");
    }

    public void testEineRunKonfigurationBrauchtKeinenImport() throws Exception {
        var settings = configuration("validate");
        settings.setName("Nachtlauf");
        RunManager.getInstance(getProject()).addConfiguration(settings);
        openFor(editor(file("core/src/main/java/A.java")));
        type("nacht");
        assertNull(reason());
        enter();
        assertEquals("Nachtlauf", nextRun().name());
    }

    public void testAktionenSindMitDenPomsSchonDa() {
        assertTrue(IdeMaven.isMavenProject(getProject()));
    }
}
