[module A core/deps]
NEVER network except PomFetcher on explicit request
tests build project + local repo in @TempDir (pattern: VersionExplainerTest)

[ProjectPoms]
the ONE reactor search (Build Doctor, preflight, module A, CLI, plugin); NEVER walk folders for POMs elsewhere
all() = follows <modules>/<subprojects> of ALL profiles (= belongs to project); reactor(ProfileContext) = what Maven builds; folder scan only without readable root POM or below broken POM
model 4.1.0 with packaging pom and no list ⇒ direct subfolders with pom.xml (Maven 4 does so even if a profile has a list)
MAX_POMS 10000 ⇒ isTruncated(): every consumer must show it (Texts pom.truncated)
model() completes <parent/> without groupId/artifactId/version from parent file

[PomFile]
raw POM via SAX with line numbers (properties, dependencies, dependencyManagement, parent, profiles as own PomSection); immutable: withParent/withProfiles/withInferredDependencies return copies, equals by file
needsMaven4() = Maven 3 cannot read it (modelVersion 4.1.0, or <subprojects>); getMaven4Line()
Dep.getProfile/Property.getProfile ≠ null ⇒ came from active profile; PomEditor NEVER edits profiles ⇒ fix OPEN_FILE or problem text
Dep: getExclusionEntries (with line; matches with *), isOptional

[ProfileContext]
select(pom, module) → active + undecided (condition needs unknown value, e.g. maven.version); semantics = Maven: per POM of chain, activeByDefault only if no other profile of same POM active, conditions ANDed, basedir/packaging = module being built, BOMs and repo POMs without -P
sources of a run: env/BuildProfiles (setup, settings activeProfiles, .mvn, MAVEN_ARGS ≥ 3.9, env); UNKNOWN = nothing known about the run
undecided profile ⇒ NEVER certain finding (preflight WARNING, ExclusionAudit UNKNOWN)
ProfileDifferentialTest compares with Maven's model builder; new condition ⇒ add there

[PomLocator]
reactorPoms() for project POMs; (ProjectPoms, repo, ProfileContext) shares search with preflight/checks
parent via relativePath → reactor → local repo; never network; missing POMs in getMissing()
withOverrides(Map<Path,String>) = in-memory POM texts for simulation (PomFile.parse(path, xml), own cache)
plugin: static PomCache (mtime+size) via ProjectPoms(root, cancellation, cache)

[EffectiveModel]
Maven order: inject active profiles per POM → inherit (child wins) → interpolate in child's context → BOM imports (first wins; BOM interpolated in own context); every value keeps file+line

[A1 VersionExplainer]
→ VersionExplanation: steps (Kind, file, line, level), Source DIRECT|MANAGED|BOM|TRANSITIVE|UNKNOWN
tree optional: DepNode from IdeMaven.dependencyTree or DependencyTreeParser (dependency:tree -Dverbose)

[A2 ConflictMatrix]
cell per module from tree (INCLUDED, BFS); no tree ⇒ direct deps only (isPartial)
divergent row ⇒ Pin in nearest common parent inside project, version = MavenVersion.max; Blocker = direct <version> or management closer to module (BOM imports never block)
columns without cells for packaging pom dropped

[A2 ModuleConflicts + ConflictReport]
per module over whole DepNode tree; key g:a:extension:classifier (test-jar = jar:tests; Maven's tree text says test-jar:tests), NEVER DepNode.findAll (g:a only)
requested = premanagedVersion or version; conflict = displaced (version != applying) or replaced by management; DUPLICATE + cycles + paths back to module never
RISKY = displaced occurrence requests higher; MANAGED = management replaced one (isBelowRequested ⇒ hint, invisible in UpgradeSimulator.risks); else HARMLESS
of(tree) and resolve(POMs) must agree: ModuleConflictsDifferentialTest (scenarios + seeds vs MavenReference); own missing parent/BOM added to getMissing (DependencyResolver reports only those of dependencies)
Origin file null ⇒ declaration does not fit tree; ConflictReport: "Keine Versionskonflikte." only if isComplete (missing POMs, truncated, tree without -Dverbose, reactor cut)
core/src/test/resources/trees/conflicts-verbose.txt = real mvn output for CliProjects.State.CONFLICTS (project changed ⇒ record again)

[PomEditor]
own tag scanner, NEVER DOM round trip (keeps indentation + line endings); only paths directly under project (profiles untouched); returns Edit (offset/length/text/line): plugin applies to Document (undo), FixExecutor to file
pinManagedVersion: existing entry ⇒ change version, or the ${prop} if defined in same POM
removeExclusion(xml, g, a, "eg:ea", managed): last exclusion takes <exclusions> along; removes whole lines; duplicates ⇒ first
addExclusion: only project/dependencies; prefers entries without classifier; duplicate ⇒ IllegalArgumentException
setVersion(xml, section parent|dependencies|dependencyManagement, g, a, v): prefers entry without classifier
setProperty: missing ⇒ into <properties>, or new <properties> before dependencyManagement/dependencies/build

[A4 ExclusionAudit]
per <exclusion> written in POM (dependencies + dependencyManagement): rebuild dependency's transitive tree from local POMs twice: without exclusions, with remaining ones
Closure: compile/runtime, no optional, deeper exclusions apply, first hit per GA wins, management of checking module beats value in dependency's POM
status USED|REDUNDANT|STALE|UNKNOWN; missing POM ⇒ UNKNOWN, NEVER STALE

[A3 duplicate classes]
ModuleClasspath.of: with tree INCLUDED nodes pre-order (= Maven 3 classpath order); directDependenciesBringing(ga) also counts CONFLICT/DUPLICATE paths; without tree ExclusionAudit.Closure per direct dep, nearest wins, tie ⇒ first declaration, order estimated
managed scope/exclusions merged in; includes target/classes of module (isSelf) + reactor modules
JAR path by repo layout: test-jar ⇒ -tests, ejb-client ⇒ -client, timestamped snapshot ⇒ -SNAPSHOT folder
JarIndex: thread-safe, cache by mtime+size (plugin keeps static instance; IdeUsages.JARS shared by A3/A5); class names + CRC32 from central directory; skips inner classes, module-info, package-info, META-INF/
DuplicateClasses.build → ModuleResult (clashes, unreadable) → Clash per JAR group (differing; isMain = ≥2 non-test JARs)
recommendation: table KNOWN (drop/keep GAs) > fully contained (several: transitive before direct, else today's loser); else drop = null
fixesFor(entry): add-exclusion per direct dependency, in POM declaring it; declared directly ⇒ open-file

[A5 usage]
basis = classes sources name (ClassUsages: main/test, first location, wildcards resolved via simple names in file)
CLI SourceScanner: text without comments/strings; src/{main,test}/{java,kotlin,groovy} + target/generated(-test)-sources
IDE IdeUsages.collect: PSI visitor resolves refs, per file ReadAction.nonBlocking().inSmartMode().executeSynchronously() + ClassUsages.addAll; Kotlin/Groovy via scanner
DependencyUsage.build: name → entry (strip inner classes/members; main: first compile/provided/system else runtime; test: first)
UNDECLARED: not direct, not declared; isViaBundle (via starter without own classes) ⇒ CLI only with --all, IDE via option usageViaStarters
UNUSED: no name; starter counts used if something it brings is named; runtime scope + table RUNTIME_ONLY never; JarIndex.Contents.getServices() ⇒ isCertain=false; no sources ⇒ no UNUSED
TEST_ONLY: compile/provided, named only in tests
inherited declaration ⇒ only open-file; reactor modules without target/classes ⇒ class names from source file names
undeclared(cp, entry, class, test, file, line, index) feeds live UndeclaredDependencyInspection

[A6 upgrade]
DependencyResolver.resolve → Tree like dependency:tree -Dverbose (getMissing: incl. parents + BOMs of the module itself and parents of BOMs): BFS, nearest wins/first declaration; module's management sets version/scope/exclusions of transitives (premanaged* set); test/provided/system/optional not transitive; scope like JavaScopeDeriver, winner takes widest (JavaScopeSelector); losers CONFLICT/DUPLICATE/CYCLE not expanded
UpgradeSimulator Planner lever: parent (Target.PARENT) → BOM import in model (BOM) → artifact: direct <version> / management in project / ${p} (defined in project ⇒ there; outside ⇒ override in topmost project POM) / BOM with same version number ⇒ raise BOM / else pin-version in topmost project POM of chain
Request.pinned() (--manage) forces pin; Request.property = name=value
steps = FixActions set-version/pin-version (param current), applied in memory via PomEditor.forFix → PomLocator.withOverrides
before + after trees both via DependencyResolver, NEVER mix real tree into simulation (real tree only for deviation)
PomSimulation = before trees (once) + apply(List<FixAction>) in memory (PomEditor.forFix, PomLocator.withOverrides), re-resolves only modules whose touched POMs changed; UpgradeSimulator uses it, NEVER second simulation; PomSimulationDifferentialTest writes the texts and compares with MavenReference (add scenario for every new kind of change)
ChangeEffect.of(result, module, ga) = sentences per module (RESULT/CHANGE/RISK/GAP; PLACE = step + line + reason, general), own module first; management pushes g:a below requested version ⇒ RISK (no CONFLICT in tree); isIncomplete (also POMs missing before), isRisky
DependencyWays: every direct dep that can bring in g:a, without version choice (duplicates + displaced versions have no children in tree); Way.overruled = only effective if another version wins; cyclic graphs: may name a way too many, never too few
ExclusionPlanner.plan → Way: getFix (ADD_EXCLUSION with type + classifier) or getBlocked (profile, POM outside project, PomEditor refuses) + getOpen
PomSimulation.setVersion(module, Request) plans with UpgradePlanner only for that module, simulates all; version does not arrive (raised BOM manages another one) ⇒ replans pinned(); POM newly missing ⇒ stays, effect.open; still not arriving ⇒ RISK effect.not.arriving; requestedVersions(module, g, a) = version → requesters; plain JARs only (planner + management ignore classifier/type)
DeclaredPlace = place of a direct dependency (blocked/open rules shared with ExclusionPlanner); removal() = one REMOVE_DEPENDENCY per identical declaration
same <dependency> twice in a POM ⇒ Maven uses the last; PomEditor changes the last
ModuleResult: Delta ADDED|REMOVED|UPGRADED|DOWNGRADED|SCOPE over INCLUDED per g:a:type:classifier; new Risk = CONFLICT loser requests higher version; note = target stays old (text from VersionExplainer); deviation = simulated-before vs real tree; missing = only newly missing
localVersions(repo, g, a) for suggestions; risks public (Risk.getDirect) for editor
PomFetcher: temp POM with missing GAVs as type=pom + project <repositories>, maven-dependency-plugin:3.8.1:collect (POMs only), -Dmaven.repo.local; executable ./mvnw > <mavenHome>/bin/mvn > mvn; ≤4 rounds, stops without progress
