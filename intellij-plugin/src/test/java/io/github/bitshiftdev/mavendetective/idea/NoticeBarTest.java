package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.ActionLink;
import com.intellij.util.ui.UIUtil;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.Component;

/** Die Zeile über den Ansichten zeigt ihren Text auch in einem schmalen Tab ganz. */
public class NoticeBarTest extends BasePlatformTestCase {

    private static final String TEXT = "Die POM ist gerade nicht lesbar. Zu sehen ist der Stand der letzten lesbaren Fassung.";

    private final JPanel parent = new JPanel(new BorderLayout());

    public void testBreitStehtDerLinkHinterDemText() {
        NoticeBar bar = shown(1600);

        Component text = bar.getComponent(0);
        Component link = UIUtil.findComponentOfType(bar, ActionLink.class);
        assertTrue(link.getX() > text.getX() + text.getWidth() - 1);
        assertTrue("dieselbe Zeile", link.getY() < text.getY() + text.getHeight());
        assertTrue("direkt dahinter", link.getX() < text.getX() + text.getWidth() + 40);
    }

    public void testSchmalBrichtDerTextUm() {
        NoticeBar bar = shown(1600);
        int line = bar.getHeight();

        narrow(260);

        JTextComponent text = UIUtil.findComponentOfType(bar, JTextComponent.class);
        assertNotNull("ein Text, der umbricht", text);
        assertTrue("passt in die Breite", text.getX() + text.getWidth() <= 260);
        assertTrue("mehrere Zeilen", bar.getHeight() > 2 * line);
        assertEquals("nichts abgeschnitten", text.getPreferredSize().height, text.getHeight());
        ActionLink link = UIUtil.findComponentOfType(bar, ActionLink.class);
        assertTrue("Link unter dem Text und sichtbar", link.getY() >= text.getY() + text.getHeight()
                && link.getY() + link.getHeight() <= bar.getHeight());
    }

    private NoticeBar shown(int width) {
        NoticeBar bar = new NoticeBar(JBColor.YELLOW, "Maven-Projekte neu laden", () -> { });
        bar.show(TEXT);
        parent.add(bar, BorderLayout.NORTH);
        parent.add(new JPanel(), BorderLayout.CENTER);
        narrow(width);
        return bar;
    }

    /** Wie in der IDE: nach der neuen Breite legt Swing noch einmal aus, bis nichts mehr ungültig ist. */
    private void narrow(int width) {
        parent.setSize(width, 600);
        for (int i = 0; i < 3; i++) {
            layout(parent);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        }
    }

    private static void layout(JComponent c) {
        UIUtil.layoutRecursively(c);
    }
}
