package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.wm.RegisterToolWindowTask;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentManager;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectivePanel;

import java.util.ArrayList;
import java.util.List;

/**
 * Tool-Window „Maven Detective“: die Factory legt die drei Tabs an, {@link Navigator} findet jede Seite über ihre
 * Klasse (auch die Seiten im Tab „Dependencies“) und schaltet beim Sprung auf den richtigen Tab.
 */
public class ToolWindowNavigatorTest extends BasePlatformTestCase {

    private ToolWindow window;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        window = ToolWindowManager.getInstance(getProject())
                .registerToolWindow(RegisterToolWindowTask.notClosable(BuildDoctorService.TOOL_WINDOW_ID));
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            window.getContentManager().removeAllContents(true);
            ToolWindowManager.getInstance(getProject()).unregisterToolWindow(BuildDoctorService.TOOL_WINDOW_ID);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    private void createContent() {
        new BuildDoctorToolWindowFactory().createToolWindowContent(getProject(), window);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
    }

    public void testFactoryLegtDreiTabsInFesterReihenfolgeAn() {
        createContent();
        ContentManager cm = window.getContentManager();
        assertEquals(3, cm.getContentCount());
        assertInstanceOf(cm.getContent(0).getComponent(), OverviewPanel.class);
        assertInstanceOf(cm.getContent(1).getComponent(), BuildDoctorPanel.class);
        assertInstanceOf(cm.getContent(2).getComponent(), DependencyAnalysisView.class);
        for (Content c : cm.getContents()) {
            assertFalse("Tab ohne Namen", c.getDisplayName() == null || c.getDisplayName().isBlank());
        }
    }

    public void testNavigatorFindetJedeSeiteUeberIhreKlasse() {
        createContent();
        List<Class<? extends DetectivePanel>> pages = List.of(OverviewPanel.class, BuildDoctorPanel.class, DependenciesPanel.class,
                ConflictMatrixPanel.class, ExclusionsPanel.class, DuplicateClassesPanel.class, DependencyUsagePanel.class,
                UpgradeSimulatorPanel.class);
        for (Class<? extends DetectivePanel> type : pages) {
            DetectivePanel page = Navigator.find(getProject(), type);
            assertNotNull(type.getSimpleName(), page);
            assertInstanceOf(page, type);
        }
        assertSame(Navigator.find(getProject(), ConflictMatrixPanel.class), Navigator.find(getProject(), ConflictMatrixPanel.class));
    }

    public void testOhneInhaltFindetDerNavigatorNichts() {
        assertNull("Inhalt entsteht erst beim ersten Öffnen", Navigator.find(getProject(), BuildDoctorPanel.class));
        assertSame(window, Navigator.window(getProject()));
    }

    public void testSprungSchaltetAufDenTabDerSeite() {
        createContent();
        ContentManager cm = window.getContentManager();
        cm.setSelectedContent(cm.getContent(0));

        List<DetectivePanel> reached = new ArrayList<>();
        Navigator.open(getProject(), ConflictMatrixPanel.class, reached::add);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        assertEquals(1, reached.size());
        assertInstanceOf(reached.get(0), ConflictMatrixPanel.class);
        assertSame("Tab „Dependencies“", cm.getContent(2), cm.getSelectedContent());

        reached.clear();
        Navigator.buildDoctor(getProject(), reached::add);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        assertEquals(1, reached.size());
        assertSame(cm.getContent(1), cm.getSelectedContent());
    }
}
