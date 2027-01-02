package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.openapi.actionSystem.ActionUiKind;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.PlatformDataKeys;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.ui.UiInterceptors;
import com.intellij.util.ui.UIUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Öffnet das Popup „Goal ausführen“ und drückt Tasten. Sie gehen an das echte Suchfeld im Inhalt des echten Popups; nur
 * auf den Bildschirm kommt es nicht.
 */
abstract class GoalPopupTestCase extends ImportedMavenTestCase {

    @Nullable JBPopup popup;
    GoalPanel panel;

    @Override
    protected void tearDown() throws Exception {
        try {
            if (popup != null && !popup.isDisposed()) {
                Disposer.dispose(popup);
            }
            for (RunnerAndConfigurationSettings s : RunManager.getInstance(getProject()).getAllSettings()) {
                RunManager.getInstance(getProject()).removeConfiguration(s);
            }
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    void open(RunGoalAction action, DataContext context) {
        UiInterceptors.register(new UiInterceptors.UiInterceptor<>(JBPopup.class) {
            @Override
            protected void doIntercept(@NotNull JBPopup component) {
                popup = component;
                panel = UIUtil.findComponentOfType(component.getContent(), GoalPanel.class);
            }
        });
        action.actionPerformed(AnActionEvent.createEvent(action, context, null, "test", ActionUiKind.NONE, null));
        assertNotNull(panel);
    }

    void openFor(DataContext context) {
        open(new RunGoalAction(), context);
        ready();
    }

    void ready() {
        PlatformTestUtil.waitWithEventsDispatching("Module", panel::isLoaded, 30);
    }

    String target() {
        return panel.targetLink.getText();
    }

    @Nullable String reason() {
        return panel.notice.isVisible() ? panel.reason.getText() : null;
    }

    /** Ohne die Zeile, die den Text selbst startet. */
    List<String> names() {
        List<String> out = new ArrayList<>();
        for (GoalEntries.Hit hit : panel.hits.getItems()) {
            if (hit.mark() != GoalEntries.Mark.TYPED) {
                out.add(hit.entry().name());
            }
        }
        return out;
    }

    /** Befehl, den das Popup unter der Liste zeigt; {@code null}: keinen. */
    @Nullable String shownCommand() {
        String text = panel.preview.command.getText();
        return !panel.preview.isVisible() || text.isBlank() ? null : text.substring("Command: ".length());
    }

    /** Ordner daneben. */
    String shownFolder() {
        return panel.preview.folder.getText().substring("Folder: ".length());
    }

    /** Was ein Screenreader erfährt. */
    String spoken() {
        return panel.search.getAccessibleContext().getAccessibleDescription();
    }

    /** Die gewählte Zeile, wie sie ein Screenreader vorliest. */
    String chosen() {
        GoalEntries.Hit hit = panel.list.getSelectedValue();
        return GoalRenderer.spoken(hit, panel.lastResult(hit.entry()));
    }

    /** Drücken, Zeichen und Loslassen, wie sie das Betriebssystem meldet. */
    void press(KeyStroke key, char typed) {
        send(KeyEvent.KEY_PRESSED, key.getModifiers(), key.getKeyCode(), typed);
        if (!popup.isDisposed()) {
            if (typed != KeyEvent.CHAR_UNDEFINED) {
                send(KeyEvent.KEY_TYPED, key.getModifiers(), KeyEvent.VK_UNDEFINED, typed);
            }
            send(KeyEvent.KEY_RELEASED, key.getModifiers(), key.getKeyCode(), typed);
        }
    }

    void send(int id, int modifiers, int code, char typed) {
        SwingUtilities.processKeyBindings(new KeyEvent(panel.search, id, System.currentTimeMillis(), modifiers, code, typed));
    }

    void type(String text) {
        for (char c : text.toCharArray()) {
            press(KeyStroke.getKeyStroke(KeyEvent.getExtendedKeyCodeForChar(c), 0), c);
        }
    }

    void enter() {
        press(GoalPanel.RUN, '\n');
    }

    void tab() {
        press(GoalPanel.NEXT_TARGET, '\t');
    }

    void down() {
        press(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), KeyEvent.CHAR_UNDEFINED);
    }

    /** Lässt alles laufen, was ein Tastendruck ausgelöst haben könnte. */
    void settled() throws Exception {
        for (int i = 0; i < 10; i++) {
            Thread.sleep(30);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
        }
    }

    static ToolWindow toolWindow(String id) {
        return (ToolWindow) Proxy.newProxyInstance(ToolWindow.class.getClassLoader(), new Class<?>[] {ToolWindow.class},
                (proxy, method, args) -> method.getName().equals("getId") ? id : null);
    }

    /** Fokus im Editor dieser Datei. */
    DataContext editor(VirtualFile file) {
        myFixture.openFileInEditor(file);
        return SimpleDataContext.builder().add(CommonDataKeys.PROJECT, getProject()).add(CommonDataKeys.VIRTUAL_FILE, file)
                .add(CommonDataKeys.EDITOR, myFixture.getEditor()).build();
    }

    DataContext selected(String toolWindow, VirtualFile... files) {
        return SimpleDataContext.builder().add(CommonDataKeys.PROJECT, getProject())
                .add(PlatformDataKeys.TOOL_WINDOW, toolWindow(toolWindow)).add(CommonDataKeys.VIRTUAL_FILE, files[0])
                .add(CommonDataKeys.VIRTUAL_FILE_ARRAY, files).build();
    }

    VirtualFile file(String path) throws IOException {
        return write(root.resolve(path), "");
    }

    VirtualFile outsideOfEveryModule() throws IOException {
        return write(root.getParent().resolve(root.getFileName() + "-elsewhere/notes.txt"), "");
    }

    VirtualFile pomFile(String directory) throws IOException {
        return write(pom(directory), Files.readString(pom(directory)));
    }

    void started(String executor, String... expected) throws Exception {
        nextRun();
        assertEquals(executor, executors.get(executors.size() - 1));
        List<String> arguments = arguments();
        int from = arguments.indexOf(expected[0]);
        assertEquals(List.of(expected), arguments.subList(from, arguments.size()));
        assertEquals(root.toString(), directory());
    }
}
