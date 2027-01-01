package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.panels.VerticalLayout;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.UIUtil;

import javax.swing.JPanel;

/** Karten und Dialoge aus umbrechenden Texten öffnen oben, auch wenn sie höher sind als der Platz. */
public class TextScrollTest extends BasePlatformTestCase {

    public void testLangerInhaltOeffnetOben() {
        JPanel content = new JPanel(new VerticalLayout(0));
        for (int i = 0; i < 10; i++) {
            content.add(DiagnosisCard.text("Ein Satz, der in dieser Breite mehrere Zeilen braucht. ".repeat(4), JBFont.label()));
        }
        JBScrollPane scroll = new JBScrollPane(content);
        scroll.setSize(300, 200);
        UIUtil.layoutRecursively(scroll);
        UIUtil.layoutRecursively(scroll);   // erst mit der Breite steht die Höhe der Texte fest

        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();

        assertTrue("höher als der Platz", content.getHeight() > 200);
        assertEquals(0, scroll.getViewport().getViewPosition().y);
    }
}
