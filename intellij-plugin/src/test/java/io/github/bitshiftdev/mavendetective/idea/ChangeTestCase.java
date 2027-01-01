package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.notification.Notification;
import com.intellij.notification.Notifications;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.util.ui.UIUtil;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.idea.DependencyViews.Kind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.text.BadLocationException;
import javax.swing.text.JTextComponent;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Ein Projekt für die Dialoge, die eine Dependency ändern: {@code app → a → x → lib} und {@code app → b → x}, dazu ein
 * Parent im Projekt.
 */
abstract class ChangeTestCase extends PomFixtureTestCase {

    static final String LIB = "org.lib:lib";

    final List<String> opened = new ArrayList<>();
    final List<String> notifications = new ArrayList<>();
    final JButton button = new JButton();
    Path app;
    /** Baum der Seite; {@code null}: {@link #tree()}. */
    @Nullable DepNode tree;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.GERMAN);
        repoPom("org.a", "a", "1", "org.x:x:1");
        repoPom("org.b", "b", "1", "org.x:x:1");
        repoPom("org.x", "x", "1", "org.lib:lib:1");
        repoPom("org.lib", "lib", "1");
        app = root.resolve("app").resolve("pom.xml");
        parent("");
        module(ModelProject.dep("org.a:a:1") + ModelProject.dep("org.b:b:1"));
        List<IdeMaven.ModuleRef> modules = List.of(new IdeMaven.ModuleRef(app, "org.example", "app", "app"),
                new IdeMaven.ModuleRef(root.resolve("pom.xml"), "org.example", "parent", "parent"));
        IdeMaven.useTreesForTests(new IdeMaven.TestTrees(modules, pom -> tree == null ? tree() : tree), getTestRootDisposable());
        getProject().getMessageBus().connect(getTestRootDisposable()).subscribe(Notifications.TOPIC, new Notifications() {
            @Override
            public void notify(@NotNull Notification notification) {
                notifications.add(notification.getContent());
            }
        });
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            MavenDetectiveBundle.useForTests(null);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    void parent(String dependencies) throws Exception {
        write(root.resolve("pom.xml"), """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>org.example</groupId>
                  <artifactId>parent</artifactId>
                  <version>1</version>
                  <packaging>pom</packaging>
                  <modules><module>app</module></modules>
                  <dependencies>
                %s  </dependencies>
                </project>
                """.formatted(dependencies));
    }

    void module(String dependencies) throws Exception {
        write(app, """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <parent>
                    <groupId>org.example</groupId>
                    <artifactId>parent</artifactId>
                    <version>1</version>
                  </parent>
                  <artifactId>app</artifactId>
                  <dependencies>
                %s  </dependencies>
                </project>
                """.formatted(dependencies));
    }

    /** Baum wie aus dem IDE-Modell. */
    static DepNode tree() {
        DepNode module = new DepNode("org.example", "app", "jar", null, "1", null);
        module.add(node("org.a", "a")).add(node("org.x", "x")).add(node("org.lib", "lib"));
        module.add(node("org.b", "b")).add(node("org.x", "x").setState(DepNode.State.DUPLICATE));
        return module;
    }

    static DepNode node(String groupId, String artifactId) {
        return new DepNode(groupId, artifactId, "jar", null, "1", "compile");
    }

    ChangePanel.Host host() {
        return new ChangePanel.Host() {
            @Override
            public void open(@NotNull String location) {
                opened.add(location);
            }

            @Override
            public void changed() {
            }

            @Override
            public @NotNull JComponent button() {
                return button;
            }
        };
    }

    <T extends ChangePanel<?>> T settled(T panel) {
        Disposer.register(getTestRootDisposable(), panel);
        settle(panel);
        return panel;
    }

    static void settle(ChangePanel<?> panel) {
        PlatformTestUtil.waitWithEventsDispatching("Dialog rechnet noch", () -> !panel.isRunning(), 20);
    }

    static String text(ChangePanel<?> panel) {
        StringBuilder out = new StringBuilder();
        for (JTextComponent c : UIUtil.findComponentsOfType(panel.component(), JTextComponent.class)) {
            try {
                out.append(c.getDocument().getText(0, c.getDocument().getLength())).append('\n');
            } catch (BadLocationException e) {
                throw new IllegalStateException(e);
            }
        }
        return out.toString().replaceAll("\\s+", " ");
    }

    static void contains(String text, String part) {
        assertTrue(part + " fehlt in: " + text, text.contains(part));
    }

    DependenciesPanel page() {
        DependenciesPanel page = new DependenciesPanel(getProject());
        Disposer.register(getTestRootDisposable(), page);
        settle(page);
        return page;
    }

    static void settle(DependenciesPanel page) {
        PlatformTestUtil.waitWithEventsDispatching("Seite rechnet noch", () -> !page.isRunning(), 20);
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
    }

    /** Beschriftung der Aktion, die mit {@code start} beginnt, und ob sie sich wählen lässt. */
    static String action(DependencyViews views, Kind kind, String start) {
        for (AnAction action : views.actions(kind)) {
            String text = action.getTemplatePresentation().getText();
            if (text != null && text.startsWith(start)) {
                AnActionEvent event = TestActionEvent.createTestEvent(action);
                action.update(event);
                return text + " " + event.getPresentation().isEnabled();
            }
        }
        return null;
    }

    static VirtualFile vf(Path file) {
        return com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file);
    }
}
