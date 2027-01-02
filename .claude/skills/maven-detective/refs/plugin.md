[structure]
three tabs: OverviewPanel (tiles ui/Tile), BuildDoctorPanel, DependencyAnalysisView (nav left, pages A1–A6 right)
every page extends idea/ui/DetectivePanel (SimpleToolWindowPanel): installToolbar(leading, ActionGroup, trailing), setBody, setStatus, background(text).run(c → …, result → …) (generation, Cancellation, loading indicator, errors ⇒ failed), rows(table, location, text) (context menu MavenDetective.RowPopup, F4 via path:line, Ctrl+C), toggle/filterGroup/searchField; hooks supportsRefresh/refresh/refreshText/refreshIcon, canCopyMarkdown/markdown
work owned by a shared project service (not background()): sharedLoading(text | null) for the overlay, override isRunning/cancelRunning to ask/cancel the service (Stop action + OverviewPanel use them)
jumps only via Navigator.open(project, PanelClass.class, p → …) / buildDoctor / find (no switch); NEVER via tab names; matrix jumps via ConflictMatrixEditor.show (open tab, else tool window)
AnalysisResults per analysis (running/set/aborted, Summary.done(n, text)); finished + Maven import ⇒ STALE (listener mavenImported): cheap pages recompute, expensive ones setStale(true) (bar "Check again" → refresh())
new page ⇒ add to DependencyAnalysisView.pages, report state, override aborted()
NEVER JButtons in FlowLayout bars: commands = AnAction registered in plugin.xml (text action.<id>.text); main action for selection = FixBar.primary(button)
detail HTML via HtmlView + Html.esc/fileLink/pomLink
empty states: page overrides about() (two lines, \n); intro(owner, Mascot pose, …) instead of emptyText for not checked/nothing found/no project; noMatch(…) for search/filter without hits
Pom = ui/Mascot (docs/mascot/README.md): decoration only, text must work without; UI takes visibleIcon()/iconFor(height) (null = DetectiveSettings.showMascot off or below MIN_HEIGHT), NEVER icon() directly; images only via tools/mascot/draw.py; tests need IconLoader.activate() (else 1×1 icons)

[Build Doctor UI]
BuildDoctorPanel: history left (BuildDoctorService.getHistory, Run(green, at, result, name, check), 20 in memory) + right DiagnosisCard (Swing components, ui/Badge, ui/Section, ui/TrackingPanel for wrapping text) or SetupComparisonView; views card/setup/preflight/log via showView
last run/badge: BuildDoctorService.getLastRun, Listener.runFinished
fix-and-check loop: FixRunner.rebuild(…, fixLabel) calls service.expectCheck before every restart; MavenRunListener reports runStarted/runAborted; next finished run carries FixCheck
rebuild options go one by one into goals, NEVER cmdOptions: IntelliJ passes cmdOptions as ONE argument, MavenRunnerParameters.clone() drops cmdOptions + multimoduleDir ⇒ IdeMaven.copy
command in history = IdeMaven.command(…, process): IDE settings only if StartLine finds them in the process command line (mvn script passes Work offline only since 263, never failure behavior/checksums; registry maven.use.scripts off passes all)
snapshot offline = -o/--offline seen on the started process (IdeMaven.started → StartedRun), NEVER general settings; line unreadable ⇒ only goals count, else null (no change reported)
tests with a real start: FakeMavenTestCase: MavenStartTest, MavenLauncherTest (fake bin/mvn writes its arguments)

[starting goals]
popup: RunGoalAction (+ InRoot) → GoalPanel; GoalEntries/GoalEntry/NameMatch (search) + GoalTarget/GoalTargets (target) = pure, no Swing, no IDE API; GoalPanel loads in background, reloads after each sync
plugin goals: IdeMaven.goalPlugins (MavenProject.getPlugins; getPluginInfos is @Experimental; MavenArtifactUtil.readPluginInfo = platform cache per JAR path, null not cached); started as g:a:v:goal (prefix fails with -am / several modules / root), LaunchRequest.title keeps the short run name; POM without version ⇒ model says RELEASE
missing plugin = GoalEntry.MissingPlugin → PluginDownload → PomFetcher.fetchPlugin (dependency:get, -U) ONLY on Enter/click; Esc cancels first (popup cancel key off, panel decides)
favourites/recent: GoalMemory (pure) in ProjectGoals (workspace.xml, kind/value/name; unknown kind is skipped); run configuration ID contains its name ⇒ RunManagerListener renames; shared ones are only hidden when gone (branch switch); menu = FavouriteGoals
GoalEntries = ordered entries + search, rebuilt on load/target/favourite; list has fixed cell size (else every key measures all rows)
typed command: TypedCommand (split like a shell, drops mvn/mvnw, text() raw vs shown() masked) → GoalSearch (order of rows, "run as typed") + CommandCompletion (last word) + MavenOption (own table: which options take a value; IDE's MavenCommandLineOptions does not say) → GoalPlugins.translate (prefix → g:a:v) → LaunchPlanner; all pure
preview line = the plan that starts (never re-plan on Enter); saved run configuration: compared on Enter, changed ⇒ shown anew, second Enter
command with secret (TypedCommand.hasSecret) ⇒ GoalEntry.saved() null ⇒ never in workspace.xml
-ep/-emp take a password as next word, `-D name=a,b` is two words ⇒ MavenOption.withoutSecret, Secrets.mask alone does not see (all of) it
-T, -s twice ⇒ Maven takes first, IDE puts its own before the goals; -D twice ⇒ last ⇒ typed one: drop IDE's in LaunchPlanner (-T, -D) and IdeMaven.start (-s; setUserSettingsFile(null) ignored, "" clears)
choice in popup (switches, profiles) > command > IDE setting > .mvn/maven.config: EffectiveCommand = single place, used by LaunchPlanner (start) and GoalSelection.state (display, LaunchState); ChoiceEditor = what user changed, lives as long as popup, second press = no choice
.mvn/maven.config is always read by Maven: -D on command line wins, -o/-U/-nsu cannot be taken back (LaunchState.fixed ⇒ hint); -P from it is not shown
measured 3.9.11 + 4.0.0-rc-7: -oB = -o -B, -offline, -P=ci accepted; -U with -nsu ⇒ no update; unknown profile: 3 warns, 4 aborts (also with !), -P?x may be missing
Maven 4 aborts on -Pid unless a BUILT module (or its parents, settings.xml) has it; aggregator alone does not count; Maven 3 warns. BuiltModules = modules of a ready plan (superset; null = uncertain ⇒ no hint), KnownProfiles = profiles + needs per module
MavenProject.getProfilesIds (253): inherited + settings.xml included; external parent missing after first import, parents missing when IDE cannot run Maven (no error reported!) ⇒ KnownProfiles adds them from POM files
-am/-amd edges: also from inactive profiles (PomReferences reads raw POM); import BOM + pluginManagement give no edge (measured)
popup over popup (ProfileChooser, target chooser): click outside closes it AND reaches list below ⇒ GoalPanel swallows that click
paste action of IDE turns line breaks into spaces before DocumentFilter of one-line field sees text ⇒ GoalPanel asks CopyPasteManager for original
last result: GoalResults (pure, max 200) keyed by GoalRun = SavedGoal + Scope(target, relative POMs; ROOT always = root POM); run carries it as copyable user data GOAL (IdeMaven.goalRun; saved configuration wins) ⇒ rebuild after fix counts; recorded in MavenRunListener.finish, not in BuildDoctorService
repeat: RepeatGoalAction → MavenLauncher.repeat; LastLaunch keeps the whole LaunchPlan.Ready (never re-planned ⇒ same arguments even if IDE settings changed); LaunchPlanner.whyNotAgain checks Ready.modules (POM → name in -pl); secret in arguments or runner -D ⇒ not stored (LaunchPlan.Ready.hasSecret)
workspace beans StoredResult/StoredLaunch, paths via ProjectPaths (relative)
⌥⇧⌘Q logs out on macOS ⇒ shortcut removed in both macOS base keymaps, GoalShortcutsTest reads every bundled macOS keymap
light test project never writes its services on save ⇒ load the state into a second real project (GoalFavouriteTest.savedWorkspace)
tests with plugins: GoalPluginTestCase (offline, own local repository, import with BundledMaven3, start with the fake)
popup = modal context for the IDE: only actions with setEnabledInModalContext work inside (RunGoalAction does, but is off in real dialogs)
popup keys = InputMap/ActionMap of the search field (never type a character, testable via SwingUtilities.processKeyBindings); start only after closing, invokeLater nonModal
shortcuts: $default is inherited by macOS keymaps with Ctrl↔Meta swapped ⇒ plugin.xml removes meta alt R; Maven Helper first: GoalShortcuts via ActionPromoter
IdeMaven.pomOf: findContainingProject needs the imported IDE module and misses excluded folders ⇒ falls back to parent folders
MavenLauncher.plan(project, LaunchRequest, Caret) off EDT → LaunchPlan.Ready | Blocked(reason, open placeholders); MavenLauncher.start(project, Ready, executor Run|Debug)
LaunchPlanner + LaunchPlaceholders + ReactorModule/ModuleSelectors/MavenArguments: pure, no IDE API; IdeMaven.launchContext/start = Maven API, EditorClasses = PSI via UAST (Java + Kotlin, no Kotlin dependency)
start dir = root aggregator, ALWAYS list submodules in -pl (Maven 3 builds only the aggregator for -pl :group, Maven 4 its modules too); -N + -pl fails in Maven 3 ⇒ module dir or reason; own -pl/-f in the command ⇒ nothing added
-DskipTests/-o/-U/failure/checksums go into goals, copies of general + runner settings have them off ⇒ same on every start way, never twice (--fail-fast beats -fn in any order)
shown = started: plan and history both use RunCommand.of
temporary run configuration via createRunnerAndConfigurationSettings (not saved), OWN_NAME user data keeps the name on rebuild; runConfiguration() knows neither name nor Debug, its trust question must be asked by hand
real import in tests: manager.addManagedFilesOrUnignoreNoUpdate + scheduleUpdateAllMavenProjects, wait for syncFinished; modules from profiles need BundledMaven3 as home; Debug needs a project SDK
console: BuildFailureConsoleFilter (consoleFilterProvider, link on BUILD FAILURE; inlay only hint, console inlays not clickable); DownloadConsoleFolding (console.folding, setting foldDownloads)
"Wrong diagnosis?" = MisdiagnosisDialog → FixRunner.reportMisdiagnosis(…, rule, note)
PreflightView: fixes via FixRunner.run with synthetic Result (session repo = preflight repo, param args removed ⇒ no rebuild); BuildDoctorService.preflight(network, cancel) off EDT + preflightDone → Listener.preflightChanged (tile in OverviewPanel)
LogNavigatorView: Disposable, EditorFactory.createViewer; clean() strips ANSI/\r (documents only know \n)
actions MavenDetective.Preflight (also in Maven.NavigatorActionsToolbar), MavenDetective.ShowLog

[editor]
PomInsights (project service) supplies Facts per pom.xml (managed/conflicts/risks/clashes; CachedValue on VFS + own tracker; matrix in background or from ConflictMatrixService; duplicate classes only from DuplicateClassesPanel; discarded after import); NEVER compute anything expensive in daemon itself
consumers: ManagedVersionInlayProvider (declarative inlay, $OpenLocation = inlayActionHandler), ConflictCodeVisionProvider (+$Settings), PomFindingsLineMarkerProvider (on XML_NAME leaf of opening <dependency>), LastBuildNotificationProvider (reads getLastRun, not EDT history; BuildDoctorService.remember triggers EditorNotifications)
map findings to PSI by structure (PomTags), NEVER by line
WhyThisVersionPopup + intentions (intentionDescriptions/<Class>/); actions also in Maven.DependencyMenu/ProjectViewPopupMenu via IdeMaven.selectedDependency; WhyThisVersionAction (pom.xml only) + SimulateUpgradeAction (<dependency> or <parent>) in EditorPopupMenu
core helpers: PomHints.managedVersions, UpgradeSimulator.risks
StaleExclusionInspection: localInspection XML (<depends>com.intellij.modules.xml</depends>, description inspectionDescriptions/MavenDetectiveStaleExclusion.html); reads saved file; fix deletes PSI tag
UndeclaredDependencyInspection: Java imports; classpath cached on ProjectRootManager + POM; ModuleClasspath.find(Path | g, a)
plugin depends on com.intellij.java (PSI usages)

[dependency views]
A1 DependenciesPanel (loading, explanation, jumps) + DependencyViews (tabs Conflicts/List/Tree, shared search + selection; knows only its Page interface, reusable outside the tool window) + VersionTimeline (timeline, breadcrumb)
A1 data = ModuleDependencies (Swing-free, immutable, built in background; State NO_PROJECT/LOADING/NOT_LOADED/EMPTY/LOADED; empty tree + POM with dependencies ⇒ NOT_LOADED, never "no conflicts"); rating only from core ModuleConflicts, texts from ConflictReport; identity = ModuleConflicts.key (type + classifier), list only g:a
A1 VisibleDependencies = ModuleDependencies + DependencyViewOptions (record, per project in PropertiesComponent: scopes, groupIds, sizes): scope filter only hides (parents of shown entries stay, a conflict stays whole), names with/without groupId (ambiguous artifactId keeps it), hides(kind, node) → NoticeBar text + reset; views get this, never raw data; copy + search always full coordinates
A1 reversed tree = ReverseDependencies (lazy; parents of ALL occurrences(key), because DUPLICATE/CONFLICT nodes have no children; stops at module or repeated key; filter applies to top + first level, way up stays complete) + ReverseTreeView, Kind.REVERSE shares the tab with TREE; open branches of both = OpenBranches (path keys, separate set while searching)
A1 JarSizes via ModuleClasspath in background (Page.measure), only while shown; null = no own JAR (displaced, duplicate, class directory, types without classes such as pom/zip), missing file has its own text
A1 trees = ui/LazyTreeModel (children asked on expand; new data ⇒ new model, NEVER DefaultMutableTreeNode for whole trees); search = DependencyTreeSearch (MAX_OPENED hits expanded, status line says so)
tests: IdeMaven.useTreesForTests(modules, trees) + useForTests(root, repo)
A1 editor tab: DependenciesEditor (fileEditorProvider, PLACE_AFTER_DEFAULT_EDITOR; accept = any local pom.xml + imported modules with other names, never reads) holds DependenciesPanel(project, file) = Place.EDITOR: fixed module, no combo, loads only while selected or showing (outdate() → catchUp(); selectNotify + SHOWING_CHANGED), extra States NOT_IMPORTED/IMPORT_FAILED/NO_MODULE from AnalysisResults.isMavenLoading/hasMavenLoaded (IdeMaven.onLoading = MavenSyncListener, ends also after failure); changes with FixRunner.Then.STAY
A1 tab setting: DetectiveSettings.dependenciesTab Boolean, null = no own choice ⇒ on unless MavenHelper.isActive(); MavenHelper = marker extension from optional depends MavenRunHelper (maven-helper.xml), because PluginManager lookups are internal since 262 ⇒ NEVER ask PluginManager for other plugins; DetectiveConfigurable stores it only if the user flips the box
A2 ConflictMatrixPanel: row-header JBTable + DetectiveColors.versionBackground; cell context menu via DetectivePanel.rows(scroll, popupOn, extraActions, …); double-click → DependenciesPanel.show; after pin IdeMaven.reimport
A2 state = ConflictMatrixService (project service, EDT): owns compute(project, cancel) + matrix + AnalysisResults/PomInsights updates; one run per open/click/import (import only if a view listens); views = Listener (loading/matrixChanged/failed), ensureLoaded() on create; filters/selection per view
A2 editor tab: ConflictMatrixEditor (fileEditorProvider, MatrixFile extends LightVirtualFile, max one per project found via FileEditorManager.getOpenFiles) holds own ConflictMatrixPanel(project, Place.EDITOR) ⇒ details beside matrix via Responsive.splitter (key MavenDetective.Matrix.editor.split); action MavenDetective.OpenMatrixInEditor (only in tool window, carries selected g:a)
A2 filter logic Swing-free in ConflictMatrixModel: visible, deviates/suggested (pin version else max), deviatingModules (columns), mostVersionsFirst (stable), shortNames (common prefix up to - . _; header tooltip g:a via JBTableHeader)
A3 DuplicateClassesPanel (checks only on click); A4 ExclusionsPanel (Analysis.EXCLUSIONS, recomputes after import itself; overview only check(ExclusionsPanel.class)); A5 DependencyUsagePanel (multi-select)
A3/A4/A5 ui/FindingTree<T> (CheckboxTree group → finding, checkable = has fix)
A6 UpgradeSimulatorPanel (suggestions from trees/parents/BOM imports, versions from local repo; "Download Missing POMs" = Task.Backgroundable with IDE JAVA_HOME + IdeMaven.mavenHome) → UpgradeResultEditor (fileEditorProvider; ResultFile extends LightVirtualFile holds page; page reports via addResultListener); UpgradeLabels markers ↑↓+−~

[POM changes]
every POM change with preview: FixRunner.editPoms → PomChanges.plan (in memory, per file) → PomChangePreviewDialog (PomDiffView) → writes only if re-planning yields same texts; one undo step + reimport; diff already shown (editor tab) ⇒ editPoms(…, shown)
effect already simulated (SimulatedChange) ⇒ editPoms(project, change, command): effect above the diff; preview off ⇒ effect in notification, but incomplete/risky shows preview anyway; texts differ from simulated ones ⇒ nothing written
Exclude… (context menu of all views, DependencyView.place() = exact occurrence or null for whole artifact; reverse tree: null if artifact of row comes in via > 1 direct dep), Remove…, Set Version…: ChangeDialog (DialogWrapper, static exclude/remove/setVersion) around ChangePanel subclass (ExcludePanel, RemovePanel, VersionPanel; testable without dialog) + PomSession (no Swing) + DialogBackground (one task at a time, newest wins, ModalityState.any)
DetectivePanel.Background reports with defaultModalityState ⇒ never arrives while a modal dialog is open; dialogs use DialogBackground
one-shot Swing Timer: isRunning() is false before its action ran ⇒ own flag
real editors in tests: FileEditorManagerTestCase (DependenciesEditorTest); closing on file deletion is not wired there; UIUtil.isShowing(c) is always true headless ⇒ c.isShowing()
dialogs in tests: UiInterceptors.register(new UiInterceptor<>(ChangeDialog.class) {…})
headless tests: DialogWrapper.show() closes with OK, showAndGet() throws; getTemplatePresentation().setEnabled logs an error ⇒ set in update()
NEVER change POMs directly via doc.replaceString; switch = DetectiveSettings.previewPomFixes (action MavenDetective.PreviewPomFixes)

[settings]
DetectiveSettings (app service, mavenDetective.xml) + DetectiveConfigurable (Tools | Maven Detective, FormBuilder): language, notifyRedBuild, rebuildAfterFix (FixRunner.rebuild asks, restart doesn't; fix type rebuild always starts), previewPomFixes, snapshots/snapshotDir (like -DmavenDetective.home; snapshotStore() null = off; BuildDoctorService fetches store on every call), usageViaStarters
settings owned by IDE (inlays, code vision, inspections) only linked (Settings.KEY → select(find(id)))
FirstSteps: GotItTooltip, ids io.github.bitshiftdev.mavendetective.first*, reset() deletes got.it.tooltip.<id>; card sets client property DiagnosisCard.CAUSE; PomOpened = FileEditorManagerListener; FirstSteps.whenShown (UiNotifyConnector.doWhenFirstShown obsolete)
colours only via DetectiveColors.named(…) (ends up in palette()); DetectiveColorsTest checks WCAG contrast (text 4.5, glyphs 3); secondary text on tinted cells = TINTED_SECONDARY
new UI icons in icons/expui/ (16×16 + @20x20) via iconMapper MavenDetectiveIconMappings.json (platform doesn't look for @20x20 itself)

[MavenDetectiveBundle]
NEVER text in code, incl. HTML details, column headers, undo names command.*
MavenDetectiveBundle.properties = English default, _de German; new key ⇒ both
language DetectiveSettings.getLanguage AUTO|ENGLISH|GERMAN; bundle loads itself (getNoFallbackControl), NEVER DynamicBundle (no German IDE language pack exists); reload() after change
registered actions call MavenDetectiveBundle.localize(this, presentation) at start of update
plugin.xml texts (inspection key, inlay nameKey, description HTML) read by platform in IDE language ⇒ English
MessageFormat: with params no ' (use ’); without params {…} stays literal; no leading spaces in value (properties strips them); NEVER nest {n,number,#} inside choice (pass second string param)
NEVER assemble keys (MavenDetectiveBundleTest searches literals) ⇒ switch on enum
text-comparing tests: MavenDetectiveBundle.useForTests(GERMAN) + reset in @AfterEach
MavenDetectiveBundleTest: keys from code/plugin.xml in both files, same keys + placeholders, valid MessageFormats
core language follows setting: connectCore → Texts.setSource (on class load + via CoreLanguage = AppLifecycleListener)
plugin reads core text only via templates: VersionTimeline.displacedVersion via VersionExplainer.DISPLACED, report via Reports.footer()

[IntelliJ API pitfalls]
ActionLink(String, lambda) ambiguous ⇒ cast to (ActionListener); HideableDecorator deprecated ⇒ ui/Section
Kotlin APIs from Java: lambdas return Unit.INSTANCE
deprecated: DaemonCodeAnalyzer.restart() ⇒ restart(Object); InlayActionHandler.handleClick(Editor, …) ⇒ (EditorMouseEvent, …)
