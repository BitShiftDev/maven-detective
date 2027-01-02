package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionUiKind;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.KeyboardShortcut;
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys;
import com.intellij.openapi.actionSystem.Presentation;
import com.intellij.openapi.actionSystem.Separator;
import com.intellij.openapi.actionSystem.Shortcut;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.keymap.Keymap;
import com.intellij.openapi.keymap.KeymapManager;
import com.intellij.openapi.keymap.ex.KeymapManagerEx;
import com.intellij.openapi.keymap.impl.KeymapImpl;
import com.intellij.openapi.keymap.impl.KeymapImplKt;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.JDOMUtil;
import com.intellij.openapi.vfs.VirtualFile;
import org.jdom.Element;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.idea.maven.project.MavenProjectsManager;

import javax.swing.KeyStroke;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Kürzel in den Keymaps aller Betriebssysteme, neben Maven Helper, und die Einträge in den Menüs. */
public class GoalShortcutsTest extends PomFixtureTestCase {

    private static final String MODULE = "MavenDetective.RunGoal";
    private static final String ROOT = "MavenDetective.RunGoalInRoot";
    private static final String REPEAT = "MavenDetective.RepeatGoal";
    private static final String HELPER_MODULE = "MavenHelper.QuickRunMavenGoal";
    private static final String HELPER_ROOT = "MavenHelper.QuickRunRootMavenGoal";

    private static final Shortcut CTRL_ALT_R = shortcut("control alt R");
    private static final Shortcut CTRL_ALT_SHIFT_R = shortcut("control alt shift R");
    private static final Shortcut CTRL_ALT_SHIFT_Q = shortcut("control alt shift Q");

    private Keymap before;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        before = KeymapManager.getInstance().getActiveKeymap();
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            KeymapManagerEx.getInstanceEx().setActiveKeymap(before);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    private static Shortcut shortcut(String keystroke) {
        return new KeyboardShortcut(KeyStroke.getKeyStroke(keystroke), null);
    }

    private static Keymap keymap(String name) {
        Keymap keymap = KeymapManagerEx.getInstanceEx().getKeymap(name);
        assertNotNull(name, keymap);
        return keymap;
    }

    // --- Vorgaben ---

    public void testWindowsUndLinux() {
        for (String name : List.of("$default", "Default for XWin", "Default for GNOME", "Default for KDE")) {
            assertEquals(name, List.of(CTRL_ALT_R), List.of(keymap(name).getShortcuts(MODULE)));
            assertEquals(name, List.of(CTRL_ALT_SHIFT_R), List.of(keymap(name).getShortcuts(ROOT)));
            assertEquals(name, List.of(CTRL_ALT_SHIFT_Q), List.of(keymap(name).getShortcuts(REPEAT)));
            assertEquals(name, List.of(REPEAT), List.of(keymap(name).getActionIds(KeyStroke.getKeyStroke("control alt shift Q"))));
        }
    }

    public void testKeineVorgabeAufMac() throws Exception {
        List<Keymap> keymaps = new ArrayList<>(List.of(keymap("Mac OS X"), keymap("Mac OS X 10.5+")));
        // Abgeleitete lädt nur ein Mac von selbst
        ClassLoader platform = KeymapManager.class.getClassLoader();
        keymaps.add(bundled(platform, "macOS System Shortcuts"));
        keymaps.add(bundled(platform, "Sublime Text (Mac OS X)"));
        keymaps.add(bundled(plugin("keymap-eclipse"), "Eclipse (Mac OS X)"));
        keymaps.add(bundled(plugin("keymap-visualStudio"), "Visual Studio OSX"));
        for (Keymap keymap : List.copyOf(keymaps)) {
            keymaps.add(keymap.deriveKeymap("Meine"));
        }
        for (Keymap keymap : keymaps) {
            assertEquals(keymap.getName(), List.of(), List.of(keymap.getShortcuts(MODULE)));
            assertEquals(keymap.getName(), List.of(), List.of(keymap.getShortcuts(ROOT)));
            assertEquals(keymap.getName(), List.of(), List.of(keymap.getShortcuts(REPEAT)));
        }
    }

    /** Keymaps anderer Programme bringt die IDE als Plugins mit; im Test sind sie nicht geladen. */
    private static ClassLoader plugin(String id) throws Exception {
        Path jar = Path.of(PathManager.getPreInstalledPluginsPath(), id, "lib", id + ".jar");
        assertTrue(jar.toString(), Files.exists(jar));
        return new URLClassLoader(new URL[] {jar.toUri().toURL()}, null);
    }

    private static Keymap bundled(ClassLoader from, String name) throws Exception {
        Element file = JDOMUtil.load(from.getResourceAsStream("keymaps/" + name + ".xml"));
        KeymapImpl out = KeymapImplKt.KeymapImpl(name, () -> file);
        assertTrue(name, out.getOwnActionIds().length > 0);   // liest die Datei
        assertEquals(name, "Mac OS X 10.5+", out.getParent().getName());
        return out;
    }

    /** Die Tasten, die wir auf macOS sonst überdeckten, behalten ihre Aktion. */
    public void testMacTastenGehoerenDerPlattform() {
        Keymap mac = keymap("Mac OS X 10.5+");
        assertTrue(List.of(mac.getShortcuts("Resume")).contains(shortcut("meta alt R")));
        assertTrue(List.of(mac.getShortcuts("ChooseRunConfiguration")).contains(shortcut("control alt R")));
        for (String key : List.of("meta alt R", "control alt R", "meta alt shift R", "control alt shift R")) {
            List<String> ids = List.of(mac.getActionIds(KeyStroke.getKeyStroke(key)));
            assertFalse(key + ids, ids.contains(MODULE) || ids.contains(ROOT));
        }
        for (String key : List.of("meta alt shift Q", "control alt shift Q")) {
            assertEquals(key, List.of(), List.of(mac.getActionIds(KeyStroke.getKeyStroke(key))));
        }
    }

    // --- Mit Maven Helper ---

    /** Registriert Aktionen mit den IDs und Kürzeln von Maven Helper. */
    private void installMavenHelper() {
        MavenHelperFake.setActive(true, getTestRootDisposable());
        register(HELPER_MODULE, CTRL_ALT_R);
        register(HELPER_ROOT, CTRL_ALT_SHIFT_R);
    }

    private void register(String id, Shortcut shortcut) {
        ActionManager actions = ActionManager.getInstance();
        Keymap standard = keymap("$default");
        actions.registerAction(id, new DumbAwareAction(id) {
            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
            }
        });
        standard.addShortcut(id, shortcut);
        Disposer.register(getTestRootDisposable(), () -> {
            standard.removeShortcut(id, shortcut);
            actions.unregisterAction(id);
        });
    }

    /** Eigene Keymap des Nutzers, abgeleitet von der mitgelieferten. */
    private Keymap userKeymap(String parent) {
        Keymap own = keymap(parent).deriveKeymap("Meine");
        KeymapManagerEx.getInstanceEx().setActiveKeymap(own);
        return own;
    }

    private void mavenProject() throws Exception {
        VirtualFile pom = writePom("<project/>");
        MavenProjectsManager manager = MavenProjectsManager.getInstance(getProject());
        manager.initForTests();
        manager.addManagedFilesOrUnignoreNoUpdate(List.of(pom));
    }

    private List<String> press(String keystroke) {
        return IdeKeys.press(keystroke, SimpleDataContext.getProjectContext(getProject()), false, false);
    }

    public void testOhneMavenHelperOeffnetUnserPopup() throws Exception {
        mavenProject();
        KeymapManagerEx.getInstanceEx().setActiveKeymap(keymap("$default"));
        assertEquals(List.of(MODULE), press("control alt R"));
        assertEquals(List.of(ROOT), press("control alt shift R"));
    }

    public void testUnveraenderteKuerzelOeffnenMavenHelper() throws Exception {
        mavenProject();
        installMavenHelper();
        KeymapManagerEx.getInstanceEx().setActiveKeymap(keymap("$default"));
        assertEquals(List.of(HELPER_MODULE), press("control alt R"));
        assertEquals(List.of(HELPER_ROOT), press("control alt shift R"));
        // Eine eigene Keymap, in der etwas anderes geändert ist, ändert daran nichts
        userKeymap("$default").addShortcut("Refresh", shortcut("control alt F9"));
        assertEquals(List.of(HELPER_MODULE), press("control alt R"));
    }

    public void testEigenesKuerzelGiltImmer() throws Exception {
        mavenProject();
        installMavenHelper();
        Keymap own = userKeymap("$default");
        own.addShortcut(MODULE, shortcut("control alt F9"));
        assertEquals(List.of(MODULE), press("control alt F9"));
        assertEquals(List.of(HELPER_MODULE), press("control alt R"));
        // Auch auf einer Taste, die Maven Helper schon hat
        own.addShortcut(MODULE, CTRL_ALT_SHIFT_R);
        assertEquals(List.of(MODULE), press("control alt shift R"));
    }

    public void testKuerzelVonMavenHelperEntfernt() throws Exception {
        mavenProject();
        installMavenHelper();
        userKeymap("$default").removeShortcut(HELPER_MODULE, CTRL_ALT_R);
        assertEquals(List.of(MODULE), press("control alt R"));
    }

    public void testEigenesKuerzelAufMac() throws Exception {
        mavenProject();
        installMavenHelper();
        userKeymap("Mac OS X 10.5+").addShortcut(MODULE, shortcut("meta alt R"));
        assertEquals(List.of(MODULE), press("meta alt R"));
    }

    /** In einem Dialog öffnet sich kein Popup, auch wenn die Aktionen im eigenen Popup gelten. */
    @SuppressWarnings("removal")
    public void testNichtInEinemDialog() throws Exception {
        mavenProject();
        // Den modalen Kontext leitet die IDE sonst aus dem Fenster ab, das es im Test nicht gibt
        DataContext dialog = id -> CommonDataKeys.PROJECT.is(id) ? getProject() : PlatformCoreDataKeys.IS_MODAL_CONTEXT.is(id) ? true : null;
        assertEquals(List.of(false, false), List.of(visible(MODULE, dialog), visible(ROOT, dialog)));
        ProjectGoals.launched(getProject(), LastLaunch.configuration(SavedGoal.configuration("Maven.Nightly", "Nightly"), "Run"));
        KeymapManagerEx.getInstanceEx().setActiveKeymap(keymap("$default"));
        DataContext context = SimpleDataContext.getProjectContext(getProject());
        assertEquals(List.of(REPEAT), IdeKeys.press("control alt shift Q", context, false, false));
        assertEquals("auch nicht im offenen Popup", List.of(), IdeKeys.press("control alt shift Q", context, true, false));
    }

    // --- Menüs ---

    public void testGanzObenInBeidenMenues() {
        for (String id : List.of("Maven.GlobalProjectMenu", "Maven.NavigatorProjectMenu")) {
            DefaultActionGroup menu = (DefaultActionGroup) ActionManager.getInstance().getAction(id);
            ActionGroup first = assertInstanceOf(menu.getChildren(ActionManager.getInstance())[0], ActionGroup.class);
            AnAction[] entries = ((DefaultActionGroup) first).getChildren(ActionManager.getInstance());
            assertEquals(id, List.of(MODULE, ROOT), List.of(ActionManager.getInstance().getId(entries[0]),
                    ActionManager.getInstance().getId(entries[1])));
            assertEquals(REPEAT, ActionManager.getInstance().getId(entries[2]));
            assertInstanceOf(entries[3], FavouriteGoals.class);
            assertInstanceOf(entries[4], Separator.class);
        }
    }

    public void testNurInEinemMavenProjektZuSehen() throws Exception {
        assertEquals(List.of(false, false), List.of(visible(MODULE), visible(ROOT)));
        mavenProject();
        assertEquals(List.of(true, true), List.of(visible(MODULE), visible(ROOT)));
    }

    private boolean visible(String id) throws Exception {
        return visible(id, SimpleDataContext.getProjectContext(getProject()));
    }

    private boolean visible(String id, DataContext context) throws Exception {
        AnAction action = ActionManager.getInstance().getAction(id);
        Presentation shown = new Presentation();
        AnActionEvent event = AnActionEvent.createEvent(action, context, null, "test", ActionUiKind.NONE, null);
        ApplicationManager.getApplication().executeOnPooledThread(() -> ApplicationManager.getApplication().runReadAction(
                () -> action.update(event))).get(30, TimeUnit.SECONDS);
        shown.copyFrom(event.getPresentation());
        return shown.isEnabledAndVisible();
    }

    public void testNamenInBeidenSprachen() {
        try {
            MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.GERMAN);
            assertEquals("Goal ausführen…", MavenDetectiveBundle.messageOrNull("action." + MODULE + ".text"));
            MavenDetectiveBundle.useForTests(MavenDetectiveBundle.Language.ENGLISH);
            assertEquals("Run Goal…", MavenDetectiveBundle.messageOrNull("action." + MODULE + ".text"));
        } finally {
            MavenDetectiveBundle.useForTests(null);
        }
    }
}
