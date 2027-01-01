package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.util.xmlb.XmlSerializer;
import io.github.bitshiftdev.mavendetective.core.snapshot.SnapshotStore;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Logik der Einstellungen und Erste Schritte ohne laufende IDE. */
class DetectiveSettingsTest {

    @Test
    void schnappschuesseAbgeschaltetHeisstKeineAblage() {
        assertNull(DetectiveSettings.snapshotStore(false, ""));
        assertNull(DetectiveSettings.snapshotStore(false, "/tmp/x"));
    }

    @Test
    void ohneEigenenOrdnerWieDieExtension() {
        SnapshotStore store = DetectiveSettings.snapshotStore(true, "");
        assertNotNull(store);
        assertEquals(SnapshotStore.defaultStore().getRoot(), store.getRoot());
    }

    @Test
    void eigenerOrdnerIstBasisWieMavenDetectiveHome() {
        Path base = Paths.get(System.getProperty("java.io.tmpdir"), "md-home").toAbsolutePath();
        SnapshotStore store = DetectiveSettings.snapshotStore(true, base.toString());
        assertNotNull(store);
        assertEquals(base.resolve("snapshots"), store.getRoot());
    }

    @Test
    void preflightStandardmaessigAnOhneEigenenNexus() {
        DetectiveSettings.State state = new DetectiveSettings.State();
        assertTrue(state.preflight);
        assertEquals("", state.preflightNexus);
        DetectiveSettings s = new DetectiveSettings();
        s.loadState(state);
        s.setPreflightNexus("  https://nexus.corp.example/maven  ");
        assertEquals("https://nexus.corp.example/maven", s.getPreflightNexus());
        state.preflightNexus = null;   // alte XML ohne Feld
        assertEquals("", s.getPreflightNexus());
    }

    /** Ohne eigene Wahl steht nichts in der Datei, sonst entschiede nach einem Neustart nicht mehr Maven Helper. */
    @Test
    void tabDependenciesStehtNurMitEigenerWahlInDerDatei() {
        DetectiveSettings.State state = new DetectiveSettings.State();
        assertNull(reloaded(state).dependenciesTab);
        state.dependenciesTab = false;
        assertEquals(Boolean.FALSE, reloaded(state).dependenciesTab);
        state.dependenciesTab = true;
        assertEquals(Boolean.TRUE, reloaded(state).dependenciesTab);
    }

    private static DetectiveSettings.State reloaded(DetectiveSettings.State state) {
        return XmlSerializer.deserialize(XmlSerializer.serialize(state), DetectiveSettings.State.class);
    }

    @Test
    void ordnerMussAbsolutSein() {
        assertNull(DetectiveSettings.parseDir(""));
        assertNull(DetectiveSettings.parseDir("   "));
        assertNull(DetectiveSettings.parseDir("relativ/ordner"));
        assertEquals(Paths.get(System.getProperty("user.home"), "md"), DetectiveSettings.parseDir("~/md"));
        assertEquals(Paths.get(System.getProperty("user.home")), DetectiveSettings.parseDir("~"));
    }

    @Test
    void hinweisInDerPomZeigtAufDieErsteDependency() {
        String pom = """
                <project>
                  <dependencyManagement><dependencies><dependency>x</dependency></dependencies></dependencyManagement>
                  <dependencies>
                    <dependency>y</dependency>
                  </dependencies>
                </project>""";
        // dependencyManagement zählt nicht: Alt+Enter hilft an den Projekt-Dependencies
        assertEquals(pom.indexOf("<dependency>y"), FirstSteps.firstDependency(pom));
        assertEquals(-1, FirstSteps.firstDependency("<project><modules/></project>"));
        assertEquals(-1, FirstSteps.firstDependency("<project><dependencies></dependencies><build><plugins><plugin>"
                + "<dependencies><dependency>z</dependency></dependencies></plugin></plugins></build></project>"));
    }
}
