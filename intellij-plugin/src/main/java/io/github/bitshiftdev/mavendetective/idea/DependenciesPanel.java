package io.github.bitshiftdev.mavendetective.idea;

import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.pom.Navigatable;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.ComponentWithEmptyText;
import com.intellij.util.ui.JBUI;
import io.github.bitshiftdev.mavendetective.core.Cancellation;
import io.github.bitshiftdev.mavendetective.core.deps.DepNode;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleClasspath;
import io.github.bitshiftdev.mavendetective.core.deps.ModuleConflicts;
import io.github.bitshiftdev.mavendetective.core.deps.VersionExplainer;
import io.github.bitshiftdev.mavendetective.core.deps.VersionExplanation;
import io.github.bitshiftdev.mavendetective.core.env.Environment;
import io.github.bitshiftdev.mavendetective.core.env.RunArguments;
import io.github.bitshiftdev.mavendetective.core.pom.PomCache;
import io.github.bitshiftdev.mavendetective.core.pom.PomFile;
import io.github.bitshiftdev.mavendetective.core.pom.PomLocator;
import io.github.bitshiftdev.mavendetective.core.pom.ProfileContext;
import io.github.bitshiftdev.mavendetective.core.pom.ProjectPoms;
import io.github.bitshiftdev.mavendetective.idea.ui.DetectivePanel;
import io.github.bitshiftdev.mavendetective.idea.ui.Locations;
import io.github.bitshiftdev.mavendetective.idea.ui.Mascot;
import io.github.bitshiftdev.mavendetective.idea.ui.Responsive;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import java.awt.event.ActionEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.KeyEvent;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Seite „Warum diese Version?“ im Tab „Dependencies“ (Modul A1): links die Dependencies eines Moduls als Konflikte, Liste
 * oder Baum ({@link DependencyViews}), rechts die Antwort als Zeitleiste ({@link VersionTimeline}) mit klickbaren
 * Stationen bis in Parent-POMs und BOMs und dem Pfad im Baum als Breadcrumb.
 * <p>
 * Dieselbe Seite steht auch im Editor-Tab {@link DependenciesEditor} einer POM, fest auf deren Modul. Dort lädt sie erst,
 * wenn sie zu sehen ist, auch nach einem Import.
 */
public final class DependenciesPanel extends DetectivePanel {

    /** Wovon die Erklärung handelt; {@code node} fehlt, wenn der Baum die Dependency nicht enthält. */
    private record Topic(@NotNull String groupId, @NotNull String artifactId, @Nullable DepNode node) {
    }

    /** Ziel von F4: woher die Version von {@code node} kommt oder, bei {@code request}, wo genau diese Stelle sie verlangt. */
    private record Target(@NotNull DepNode node, boolean request) {
    }

    /** Wo die Seite steht; im Editor gehört sie zu einer POM und hat keine Auswahlliste der Module. */
    enum Place { TOOL_WINDOW, EDITOR }

    private static final String SPLIT_KEY = "MavenDetective.Dependencies.split";
    private static final String EDITOR_SPLIT_KEY = "MavenDetective.Dependencies.editor.split";
    /** Anteil der Ansichten neben bzw. über der Erklärung, solange der Nutzer nichts verschoben hat. */
    private static final float SPLIT_WIDE = 0.45f;
    private static final float SPLIT_NARROW = 0.45f;

    private final Place place;
    /** POM, neben deren Text die Seite steht; {@code null} im Tool-Window. */
    private final @Nullable VirtualFile file;
    /** Nur im Tool-Window gefüllt und zu sehen. */
    private final ComboBox<IdeMaven.ModuleRef> modules = new ComboBox<>();
    private final SearchTextField search;
    private final DependencyViews views;
    private final VersionTimeline details;
    /** Breit: Ansichten links, Erklärung rechts; schmal übereinander. */
    private final JBSplitter splitter;
    private final Background trees = background(MavenDetectiveBundle.message("loading.tree"));
    private final Background explanations = background(null);
    private final Background places = background(null);
    private final Background sizes = background(null);
    /** Sprung, dessen Modul noch lädt; ein Import dazwischen darf ihn nicht verschlucken. */
    private @Nullable Topic jump;
    private @Nullable Topic topic;
    private @Nullable VersionExplanation shown;
    /** Rechts steht, dass die Erklärung ermittelt wird. */
    private boolean explaining;
    /** Modul, dessen Stand die Ansichten zeigen oder gerade laden. */
    private @Nullable Path shownPom;
    /** Wohin F4 führen soll, und das Ergebnis, sobald es feststeht. */
    private @Nullable Target target;
    private @Nullable String targetPlace;
    /** Der Nutzer will schon dorthin; der Sprung folgt, sobald das Ziel feststeht. */
    private boolean jumpWhenFound;
    /** In der Statuszeile steht, dass es für die Auswahl kein Ziel gibt. */
    private boolean noPlaceSaid;
    /** Der Grund für den Abbruch steht schon in der Statuszeile und soll dort bleiben. */
    private boolean aborting;
    /** Der Nutzer bricht gerade ab; sonst endet eine Rechnung mit einem Fehler. */
    private boolean cancelling;
    /** Die Auswahlliste der Module wird gerade befüllt. */
    private boolean filling;
    /** Nur im Editor: Der Tab dieser Seite ist gewählt. */
    private boolean selected;
    /** Nur im Editor: Was die Seite zeigt, ist überholt; sie lädt beim nächsten Ansehen. */
    private boolean outdated;

    public DependenciesPanel(@NotNull Project project) {
        this(project, Place.TOOL_WINDOW, null);
    }

    /** Seite im Editor-Tab von {@code pom}; lädt erst, wenn sie zu sehen ist. */
    DependenciesPanel(@NotNull Project project, @NotNull VirtualFile pom) {
        this(project, Place.EDITOR, pom);
    }

    private DependenciesPanel(@NotNull Project project, @NotNull Place place, @Nullable VirtualFile file) {
        super(project);
        this.place = place;
        this.file = file;
        splitter = new JBSplitter(false, splitKey(), SPLIT_WIDE);
        views = new DependencyViews(project, new ViewsPage());
        search = searchField(MavenDetectiveBundle.message("search.dependencies"), this::applySearch);
        search.getTextEditor().getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), "md.results");
        search.getTextEditor().getActionMap().put("md.results", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                views.focus();
            }
        });
        modules.setToolTipText(MavenDetectiveBundle.message("dependencies.module.tooltip"));
        modules.addActionListener(e -> {
            if (!filling) {
                jump = null;
                load();
            }
        });
        DefaultActionGroup actions = new DefaultActionGroup();
        actions.add(registered("MavenDetective.Refresh"));
        actions.add(registered("MavenDetective.Stop"));
        actions.add(registered("MavenDetective.CopyMarkdown"));
        actions.addSeparator();
        actions.addAll(views.settings());
        installToolbar(place == Place.EDITOR ? null : modules, actions, search);

        details = new VersionTimeline(project);
        details.showMessage(MavenDetectiveBundle.message("why.start"));
        JBScrollPane detailScroll = new JBScrollPane(details);
        detailScroll.setBorder(JBUI.Borders.empty());

        splitter.setFirstComponent(views.component());
        splitter.setSecondComponent(detailScroll);
        setBody(splitter);

        AnalysisResults.getInstance(project).addListener(new AnalysisResults.Listener() {
            @Override
            public void changed(@NotNull AnalysisResults.Analysis analysis, @NotNull AnalysisResults.Summary summary) {
            }

            /** Günstig: Baum und gezeigte Erklärung nach jedem Import neu, damit keine alte Version stehen bleibt. */
            @Override
            public void mavenImported() {
                outdate();
            }

            /** Was fehlte, fehlt jetzt aus einem anderen Grund: nicht mehr „noch nicht geladen“, sondern gescheitert. */
            @Override
            public void mavenLoadingEnded() {
                if (place == Place.EDITOR && !trees.isRunning() && isUnresolved(views.data().state())) {
                    outdate();
                }
            }
        }, this);
        if (place == Place.EDITOR) {
            outdated = true;
            addHierarchyListener(e -> {
                if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) {
                    catchUp();
                }
            });
        } else {
            refresh();
        }
    }

    private static boolean isUnresolved(ModuleDependencies.State state) {
        return state != ModuleDependencies.State.LOADED && state != ModuleDependencies.State.EMPTY;
    }

    boolean isInEditor() {
        return place == Place.EDITOR;
    }

    /** Der Editor-Tab dieser Seite ist gewählt oder nicht mehr. Im geteilten Editor bleibt die Seite auch dann zu sehen. */
    void setSelected(boolean selected) {
        this.selected = selected;
        catchUp();
    }

    boolean isSelected() {
        return selected;
    }

    /** Alles neu laden: im Editor erst, wenn die Seite zu sehen ist. */
    void outdate() {
        if (place == Place.TOOL_WINDOW) {
            refresh();
            return;
        }
        outdated = true;
        trees.cancel();   // läse womöglich noch den alten Stand
        catchUp();
    }

    private void catchUp() {
        if (outdated && (selected || isShowing())) {
            refresh();
        }
    }

    /** Was die Ansichten von dieser Seite brauchen. */
    private final class ViewsPage implements DependencyViews.Page {
        @Override
        public void selected(@NotNull DepNode node) {
            explain(new Topic(node.getGroupId(), node.getArtifactId(), node));
        }

        @Override
        public void deselected() {
            clearExplanation();
        }

        @Override
        public void locate(@Nullable DepNode node) {
            findPlace(node == null ? null : new Target(node, false));
        }

        @Override
        public void locateRequest(@NotNull DepNode occurrence) {
            findPlace(new Target(occurrence, true));
        }

        @Override
        public @Nullable String location() {
            return targetPlace;
        }

        @Override
        public void clearSearch() {
            search.setText("");
        }

        @Override
        public @NotNull JComponent rows(@NotNull JComponent view, @NotNull Supplier<List<AnAction>> extra,
                                        @NotNull Supplier<@Nullable String> location, @NotNull Supplier<@Nullable String> text) {
            JBScrollPane scroll = new JBScrollPane(view);
            scroll.setBorder(JBUI.Borders.empty());
            return DependenciesPanel.this.rows(scroll, List.of(view), extra, location, text);
        }

        @Override
        public <C extends JComponent & ComponentWithEmptyText> void empty(@NotNull C owner, @NotNull Mascot pose,
                                                                          @Nls @NotNull String text, @Nullable DependencyViews.Link link) {
            intro(owner, pose, text, link == null ? null : link.text(), link == null ? null : link.action());
        }

        @Override
        public void exclude(@NotNull DepNode node, @Nullable DepNode place) {
            Path pom = shownPom;
            if (pom != null) {
                ChangeDialog.exclude(project, new ChangePanel.Target(pom, node.ga()),
                        place == null ? null : place.path().get(0), then());
            }
        }

        @Override
        public void remove(@NotNull DepNode dependency) {
            Path pom = shownPom;
            if (pom != null) {
                ChangeDialog.remove(project, new ChangePanel.Target(pom, dependency.ga()), dependency, then());
            }
        }

        @Override
        public void setVersion(@NotNull DepNode node) {
            Path pom = shownPom;
            if (pom != null) {
                ChangeDialog.setVersion(project, new ChangePanel.Target(pom, node.ga()), then());
            }
        }

        @Override
        public void reload() {
            IdeMaven.reimport(project);
        }

        @Override
        public void refresh() {
            DependenciesPanel.this.refresh();
        }

        @Override
        public void measure(@NotNull ModuleDependencies data, @NotNull Consumer<@Nullable JarSizes> done) {
            Path pom = shownPom;
            if (pom != null) {
                sizes.run(c -> readSizes(project, pom, data, c), done);
            }
        }

        @Override
        public void stopMeasuring() {
            sizes.cancel();
        }

        @Override
        public boolean isMeasuring() {
            return sizes.isRunning();
        }

        @Override
        public void status(@Nls @Nullable String text) {
            if (!aborting) {
                setStatus(text);
            }
        }
    }

    /** Nach einer Änderung aus dem Editor-Tab bleibt er stehen; aus dem Tool-Window zeigt der Editor die Stelle. */
    private FixRunner.Then then() {
        return place == Place.EDITOR ? FixRunner.Then.STAY : FixRunner.Then.SHOW_CHANGE;
    }

    private String splitKey() {
        return place == Place.EDITOR ? EDITOR_SPLIT_KEY : SPLIT_KEY;
    }

    @Override
    protected void layoutFor(@NotNull Responsive.Mode mode) {
        Responsive.splitter(splitter, splitKey(), SPLIT_WIDE, SPLIT_NARROW, mode);
    }

    @Override
    public boolean supportsRefresh() {
        return true;
    }

    @Override
    public void refresh() {
        if (place == Place.TOOL_WINDOW) {
            fillModules(null);
        }
        load();
    }

    @Override
    public boolean canCopyMarkdown() {
        return shown != null;
    }

    @Override
    public @Nullable String markdown() {
        return shown == null ? null : shown.markdown();
    }

    /** Wer den Fokus bekommt, wenn der Editor-Tab nach vorn kommt. */
    @NotNull JComponent focusTarget() {
        return views.view(views.current()).view();
    }

    @NotNull DependencyViews views() {
        return views;
    }

    /** Einstieg aus Editor, Maven-Tool-Window und Konflikt-Matrix: Modul wählen und die Erklärung zeigen. */
    void show(@NotNull Path pom, @NotNull String groupId, @NotNull String artifactId) {
        jump = new Topic(groupId, artifactId, null);
        fillModules(pom);
        load();
    }

    /**
     * Module neu lesen, sortiert nach dem angezeigten Namen; gewählt bleibt {@code select}, ohne Angabe das bisherige
     * und ohne bisheriges das erste der IDE, meist die Wurzel.
     */
    private void fillModules(@Nullable Path select) {
        IdeMaven.ModuleRef before = (IdeMaven.ModuleRef) modules.getSelectedItem();
        Path wanted = select != null ? select : before == null ? null : before.pom();
        filling = true;
        try {
            modules.removeAllItems();
            List<IdeMaven.ModuleRef> all = new ArrayList<>(IdeMaven.modules(project));
            IdeMaven.ModuleRef chosen = all.isEmpty() ? null : all.get(0);
            all.sort((a, b) -> StringUtil.naturalCompare(a.displayName(), b.displayName()));
            for (IdeMaven.ModuleRef m : all) {
                modules.addItem(m);
                if (m.pom().equals(wanted)) {
                    chosen = m;
                }
            }
            modules.setSelectedItem(chosen);
        } finally {
            filling = false;
        }
    }

    /** POM des Moduls, um das es geht; {@code null}, wenn die IDE keines kennt. */
    private @Nullable Path module() {
        if (file == null) {
            IdeMaven.ModuleRef chosen = (IdeMaven.ModuleRef) modules.getSelectedItem();
            return chosen == null ? null : chosen.pom();
        }
        return IdeMaven.isModule(project, file) ? file.toNioPath() : null;
    }

    /** Warum es kein Modul gibt. */
    private ModuleDependencies.State withoutModule() {
        if (place == Place.TOOL_WINDOW) {
            return ModuleDependencies.State.NO_PROJECT;
        }
        AnalysisResults results = AnalysisResults.getInstance(project);
        if (results.isMavenLoading()) {
            return ModuleDependencies.State.NOT_IMPORTED;
        }
        if (!IdeMaven.modules(project).isEmpty()) {
            return ModuleDependencies.State.NO_MODULE;
        }
        return results.hasMavenLoaded() ? ModuleDependencies.State.IMPORT_FAILED : ModuleDependencies.State.NOT_IMPORTED;
    }

    /** Stand des gewählten Moduls laden; danach den offenen Sprung oder die bisherige Auswahl erklären. */
    private void load() {
        outdated = false;
        if (file != null && !file.isValid()) {
            return;   // gelöscht; gleich schließt sich auch der Editor
        }
        Path module = module();
        if (module == null) {
            trees.cancel();
            shownPom = null;
            jump = null;
            clearExplanation();
            views.show(ModuleDependencies.without(withoutModule()));
            return;
        }
        boolean sameModule = module.equals(shownPom);
        if (!sameModule) {
            // Nichts vom vorigen Modul stehen lassen, auch wenn das Laden abgebrochen wird
            shownPom = module;
            clearExplanation();
            views.show(ModuleDependencies.without(ModuleDependencies.State.LOADING));
        }
        // Nicht ModalityState.any(): explain() speichert Dokumente, und das verlangt einen
        // write-safe Kontext (TransactionGuard), den any() nie bietet – Background nutzt defaultModalityState()
        trees.cancel();   // sonst stünde die Ladeanzeige, bis auch die verworfene Rechnung endet
        trees.run(c -> ModuleDependencies.load(project, module, c), this::loaded);
    }

    private void loaded(@NotNull ModuleDependencies read) {
        boolean early = read.state() == ModuleDependencies.State.NOT_LOADED && place == Place.EDITOR
                && AnalysisResults.getInstance(project).isMavenLoading();
        ModuleDependencies data = early ? ModuleDependencies.without(ModuleDependencies.State.NOT_IMPORTED) : read;
        Topic before = topic;
        views.show(data);
        Topic wanted = jump;
        jump = null;
        if (wanted != null) {
            DepNode node = data.find(wanted.groupId(), wanted.artifactId());
            views.select(node);
            explain(new Topic(wanted.groupId(), wanted.artifactId(), node));
            return;
        }
        DepNode node = views.selection();
        if (node != null) {
            // anderes Modul oder neu geladen: dieselbe Dependency dort erklären, falls es sie gibt
            explain(new Topic(node.getGroupId(), node.getArtifactId(), node));
        } else if (before != null && before.node() == null) {
            // Sprung zu etwas, das nicht im Baum steht, etwa einem Eintrag in dependencyManagement
            explain(before);
        } else {
            // keine alte Erklärung stehen lassen – auch nicht im Markdown
            clearExplanation();
        }
    }

    private void clearExplanation() {
        explanations.cancel();
        places.cancel();
        topic = null;
        shown = null;
        explaining = false;
        target = null;
        targetPlace = null;
        jumpWhenFound = false;
        details.showMessage(MavenDetectiveBundle.message("why.start"));
    }

    /** Sagt an jeder Stelle, an der jetzt etwas fehlt, warum, und bietet an, es neu zu laden. */
    @Override
    public void cancelRunning() {
        boolean tree = trees.isRunning();
        boolean measuring = sizes.isRunning();
        Topic unexplained = explanations.isRunning() ? topic : null;
        cancelling = true;
        try {
            super.cancelRunning();
        } finally {
            cancelling = false;
        }
        if (unexplained != null) {
            topic = unexplained;   // auch „Aktualisieren“ erklärt es dann wieder
            String artifact = unexplained.groupId() + ":" + unexplained.artifactId();
            details.showMessage(MavenDetectiveBundle.message("why.cancelled", artifact),
                    MavenDetectiveBundle.message("empty.cancelled.reload"), () -> explainAgain(unexplained));
        }
        if (tree && !isUnresolved(views.data().state())) {
            views.showCancelled(MavenDetectiveBundle.message("empty.cancelled.stale"));
        } else if (measuring) {
            views.showCancelled(MavenDetectiveBundle.message("empty.cancelled.sizes"));
        }
    }

    private void explainAgain(@NotNull Topic cancelled) {
        views.select(views.selection());   // sucht auch das Ziel von F4 wieder
        views.updateStatus();
        explain(cancelled);
    }

    /** Abbruch oder Fehler: nichts als „lädt“ stehen lassen, was nicht mehr lädt. */
    @Override
    protected void aborted() {
        if (views.data().state() == ModuleDependencies.State.LOADING && !trees.isRunning()) {
            aborting = true;
            try {
                views.show(ModuleDependencies.without(cancelling ? ModuleDependencies.State.CANCELLED
                        : ModuleDependencies.State.NOT_LOADED));
            } finally {
                aborting = false;
            }
        }
        if (explaining && !explanations.isRunning()) {
            clearExplanation();
        }
        if (targetPlace == null && !places.isRunning()) {
            jumpWhenFound = false;
            target = null;   // die nächste Auswahl sucht den Ort neu, auch für dieselbe Zeile
        }
    }

    private void applySearch() {
        views.search(search.getText());
    }

    private void explain(@NotNull Topic next) {
        Path pom = shownPom;
        if (pom == null) {
            return;
        }
        topic = next;
        shown = null;
        explaining = true;
        // Ungespeicherte Änderungen an POMs sollen in die Erklärung eingehen
        saveUnsavedPoms();
        DepNode tree = views.data().tree();
        details.showMessage(MavenDetectiveBundle.message("why.loading", next.groupId() + ":" + next.artifactId()));
        explanations.run(c -> explainNow(project, pom, next.groupId(), next.artifactId(), tree), x -> {
            shown = x;
            explaining = false;
            if (x == null) {
                details.showMessage(MavenDetectiveBundle.message("popup.why.unreadable"));
                return;
            }
            details.show(x, tree, n -> {
                views.select(n);
                explain(new Topic(n.getGroupId(), n.getArtifactId(), n));
            });
            DepNode node = next.node();
            if (node != null && !ModuleConflicts.label(node).equals(node.ga())) {
                details.addNote(MavenDetectiveBundle.message("why.note.variant", node.ga(), ModuleConflicts.label(node)));
            }
        });
    }

    /**
     * Ort für F4 zur Auswahl: woher die geltende Version eines Konflikts stammt, sonst wo die Dependency verlangt wird.
     * Im Hintergrund, weil er POMs aus dem lokalen Repository liest.
     */
    private void findPlace(@Nullable Target next) {
        if (Objects.equals(next, target)) {
            return;
        }
        target = next;
        targetPlace = null;
        jumpWhenFound = false;
        places.cancel();
        if (noPlaceSaid) {
            noPlaceSaid = false;
            views.updateStatus();
        }
        Path pom = shownPom;
        if (next == null || pom == null) {
            return;
        }
        DepNode node = next.node();
        ModuleDependencies data = views.data();
        places.run(c -> {
            ModuleConflicts.Origin origin = next.request() ? null : data.conflictOrigin(node);
            if (origin == null) {
                PomLocator locator = locator(project, IdeMaven.reactorRoot(project), IdeCaches.POMS, c);
                PomFile module = locator.load(pom);
                origin = module == null ? null : ModuleConflicts.requestedAt(locator, module, node);
            }
            if (origin == null || origin.getFile() == null) {
                return null;
            }
            // F4 findet nur Dateien, die die IDE kennt; POMs im lokalen Repository kennt sie oft noch nicht
            LocalFileSystem.getInstance().refreshAndFindFileByNioFile(origin.getFile());
            return Locations.of(origin.getFile(), origin.getLine());
        }, found -> {
            targetPlace = found;
            if (jumpWhenFound) {
                jumpWhenFound = false;
                jumpTo(next);
            }
        });
    }

    @Override
    protected @Nullable Navigatable pendingTarget() {
        Target wanted = target;
        if (wanted == null || targetPlace != null || !places.isRunning()) {
            return null;
        }
        return new Navigatable() {
            @Override
            public void navigate(boolean requestFocus) {
                jumpTo(wanted);
            }

            @Override
            public boolean canNavigate() {
                return true;
            }

            @Override
            public boolean canNavigateToSource() {
                return true;
            }
        };
    }

    /** Öffnet das Ziel der Auswahl, auch wenn es noch gesucht wird; gilt sie nicht mehr, passiert nichts. */
    private void jumpTo(@NotNull Target wanted) {
        if (!wanted.equals(target)) {
            return;
        }
        if (targetPlace != null) {
            Locations.open(project, targetPlace);
        } else if (places.isRunning()) {
            jumpWhenFound = true;
        } else {
            noPlaceSaid = true;
            setStatus(MavenDetectiveBundle.message("dependencies.no.place", ModuleConflicts.label(wanted.node())));
        }
    }

    /**
     * Nur ungespeicherte {@code pom.xml} speichern, nicht alle Dokumente: {@code saveAllDocuments()}
     * löste bei jedem Klick „Actions on Save“ (Reformat, Optimize Imports, Build) und File-Watcher aus.
     * Braucht einen write-safe Kontext (EDT, nicht {@code ModalityState.any()}).
     */
    static void saveUnsavedPoms() {
        FileDocumentManager fdm = FileDocumentManager.getInstance();
        for (Document d : fdm.getUnsavedDocuments()) {
            VirtualFile f = fdm.getFile(d);
            if (f != null && "pom.xml".equals(f.getName())) {
                fdm.saveDocument(d);
            }
        }
    }

    /** Erklärung berechnen (Hintergrund-Thread; liest nur Dateien). */
    static @Nullable VersionExplanation explainNow(Project project, Path pom, String groupId, String artifactId, @Nullable DepNode tree) {
        Path root = IdeMaven.reactorRoot(project);
        PomLocator locator = locator(project, root);
        PomFile module = locator.load(pom);
        if (module == null) {
            return null;
        }
        return new VersionExplainer(locator, root).explain(module, groupId, artifactId, tree);
    }

    /** JAR-Größen des Moduls (Hintergrund-Thread; liest nur Dateien); {@code null}, wenn seine POM nicht lesbar ist. */
    private static @Nullable JarSizes readSizes(Project project, Path pom, ModuleDependencies data, Cancellation cancellation) {
        PomLocator locator = locator(project, IdeMaven.reactorRoot(project), IdeCaches.POMS, cancellation);
        PomFile module = locator.load(pom);
        return module == null ? null
                : JarSizes.read(ModuleClasspath.of(locator, module, data.tree(), reactor(project, locator)), cancellation);
    }

    /** Module des Projekts je {@code groupId:artifactId}; ihre Klassen liegen in {@code target}, nicht im Repository. */
    static @NotNull Map<String, PomFile> reactor(@NotNull Project project, @NotNull PomLocator locator) {
        Map<String, PomFile> out = new HashMap<>();
        for (IdeMaven.ModuleRef ref : IdeMaven.modules(project)) {
            PomFile p = locator.load(ref.pom());
            if (p != null) {
                out.put(p.getGroupId() + ":" + p.getArtifactId(), p);
            }
        }
        return out;
    }

    /**
     * POM-Zugriff für den Reactor; lokales Repository aus dem IDE-Modell, sonst wie Maven es fände. Profile gelten wie im
     * Maven-Tool-Window angehakt; solche mit Bedingung bleiben offen, wenn sie dort weder an- noch abgeschaltet sind.
     */
    static PomLocator locator(Project project, @Nullable Path root) {
        return locator(project, root, null, Cancellation.NONE);
    }

    /**
     * Wie oben, mit langlebigem POM-Cache und Abbruchpunkt (Inspection: {@code ProgressManager::checkCanceled},
     * damit sie beim nächsten Tastendruck abbricht statt die Read-Action festzuhalten).
     */
    static PomLocator locator(Project project, @Nullable Path root, @Nullable PomCache cache, Cancellation cancellation) {
        Path repo = IdeMaven.localRepository(project);
        if (repo == null) {
            repo = Environment.builder().projectDirectory(root).host(IdeWsl.host(project)).build().getLocalRepository();
        }
        RunArguments imported = IdeMaven.runArguments(project, null);
        ProfileContext profiles = ProfileContext.builder()
                .explicit(imported.getActiveProfiles(), imported.getInactiveProfiles()).build();
        return new PomLocator(new ProjectPoms(root, cancellation, cache), repo, profiles);
    }
}
