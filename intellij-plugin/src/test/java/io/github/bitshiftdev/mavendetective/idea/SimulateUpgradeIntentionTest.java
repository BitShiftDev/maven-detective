package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.codeInsight.intention.IntentionAction;

import java.util.List;

/** Alt+Enter „Upgrade simulieren…“: auf einer {@code <dependency>} oder dem {@code <parent>} einer Projekt-POM, sonst nicht. */
public class SimulateUpgradeIntentionTest extends PomFixtureTestCase {

    private static final String POM = """
            <project>
              <modelVersion>4.0.0</modelVersion>
              <parent>
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-starter-parent</artifactId>
                <version>3.4.0</version>
              </parent>
              <artifactId>app</artifactId>
              <properties>
                <java.version>17</java.version>
              </properties>
              <dependencies>
                <dependency>
                  <groupId>org.example</groupId>
                  <artifactId>direct</artifactId>
                  <version>1.0</version>
                </dependency>
              </dependencies>
            </project>
            """;

    private String text;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        text = MavenDetectiveBundle.message("action.MavenDetective.SimulateUpgrade.text");
        myFixture.configureFromExistingVirtualFile(writePom(POM));
    }

    private List<IntentionAction> at(String marker) {
        int offset = myFixture.getEditor().getDocument().getText().indexOf(marker);
        assertTrue(marker, offset >= 0);
        myFixture.getEditor().getCaretModel().moveToOffset(offset + 1);
        settle();
        return myFixture.filterAvailableIntentions(text);
    }

    public void testAufEinerDependencyVerfuegbar() {
        assertEquals(1, at("<artifactId>direct").size());
    }

    public void testAufDemParentVerfuegbar() {
        assertEquals(1, at("3.4.0").size());
    }

    public void testAusserhalbNichtVerfuegbar() {
        assertEmpty(at("<java.version>"));
        assertEmpty(at("<artifactId>app"));
    }

    public void testNichtInAnderenXmlDateien() throws Exception {
        myFixture.configureFromExistingVirtualFile(write(root.resolve("other.xml"), POM));
        assertEmpty(at("<artifactId>direct"));
    }

    /** Öffnet ein Ergebnis-Tab, statt die Datei zu ändern – deshalb ohne Schreibaktion und ohne Vorschau. */
    public void testOhneSchreibaktionUndOhneVorschau() {
        SimulateUpgradeIntention intention = new SimulateUpgradeIntention();
        assertFalse(intention.startInWriteAction());
        assertSame(com.intellij.codeInsight.intention.preview.IntentionPreviewInfo.EMPTY,
                intention.generatePreview(getProject(), myFixture.getEditor(), myFixture.getFile()));
        assertEquals(MavenDetectiveBundle.message("intention.family"), intention.getFamilyName());
    }
}
