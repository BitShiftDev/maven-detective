[Check]
core/check/Check: id(), run(CheckContext) → CheckResult notApplicable|info|confirmed, chained .cause(template) .evidence .fix(FixAction) .var
put by topic as static final class into ResolutionChecks|RepositoryChecks|PomChecks|RuntimeChecks|ClasspathChecks; register in their all() or Checks.defaults() (duplicate id throws)
test in topic class (PomChecksTest, ResolutionChecksTest, …): call run directly via testkit/CheckBench (home, local repo, project in @TempDir) + testkit/Diagnoses (assertConfirmed/Info/NotApplicable, assertFirstFix(list, type, key, value…), assertEvidence(list, file, line))
one test per status the check can produce; compare variables, fix type + params, file + line, NEVER texts
end-to-end through catalog: ChecksTest; extend README list "Available checks"
ChecksContractTest runs every registered check: no file change in project/home/repo, no network (throwing ProxySelector), garbage vars (`:`, `a:`, 99999999999, UNC, \0 …) throw nothing; check reads new variable ⇒ add name to its VARS
numbers from log text: bound regex (\d{1,9} for int) or base/Text.number(s) / Text.javaForClassVersion(String) (−1 if not a number or too large); NEVER bare Integer.parseInt on a log group
split g:a ⇒ split(":", -1) + check length + empty parts
BuildDoctor checks Cancellation per rule, passes it to ProjectPoms; check looping over many files/JARs calls ctx.cancellation().check() outside any catch

[FixAction]
types = constants in core/diagnosis/FixAction, parameters in its Javadoc table: rebuild, delete-files, open-file, replace-in-file, switch-jdk, set-jvm-option, insert-plugin-version, show-dependency, pin-version, remove-exclusion, add-exclusion, add-dependency, remove-dependency, set-scope, set-version, manual
core/fix/FixExecutor runs only file-based ones (delete-files, replace-in-file, set-jvm-option + POM types); rest only in plugin FixRunner
POM types central via PomEditor.forFix/isPomFix (core FixExecutor; plugin FixRunner.editPoms = one undo step + reimport)
new type ⇒ FixAction constant + Javadoc + catalog header comment + RuleCatalog.FIX_TYPES + execution (POM type: PomEditor.forFix/isPomFix + FixRunner.isSupported/run)

[class origin: Build Doctor asks module A]
checks class-origin (rule 10 runtime-class-conflict) + class-location (rule 9 compile-missing-dependency, after ee-namespace, source-location) in check/ClasspathChecks; static JARS = shared JarIndex
Project.of(ctx): PomLocator from ctx.projectPoms() + env.getLocalRepository(); module = source file (nearest project pom.xml) > ErrorRecord.getProject() (log: artifactId, events: g:a:v) / "on project X" > only non-pom module; else notApplicable
deps/ClassOrigin.find: no tree ⇒ DependencyResolver; Where CLASSPATH (classpath order; package search ignores isSelf) → DISPLACED (CONFLICT node, premanagedVersion ≠ version, JAR of requested version local) → EXCLUDED (ExclusionAudit per project POM of chain, only USED + declared in model; only if class not on classpath, or package)
searchRepository: longest repo dir for package, ≥2 levels, >600 JARs ⇒ give up; highest version per g:a
JarIndex knows no inner classes ⇒ Target.indexName()
deps/ClassFile: mini parser (constant pool, fields, methods); Member from messages: JDK 11+ `'Ret owner.name(Type, …)'` ⇒ descriptor, JDK 8 `owner.name(desc)ret`, fields only JDK 17+ (`does not have member field 'type NAME'`); Hit.getHasMember = this copy has member with exactly this descriptor
≥2 on classpath ⇒ DuplicateClasses.analyze + Clash.fixesFor(loaded) if loaded copy lacks member, else recommendation
1 ⇒ displaced version with member ⇒ Project.raise = UpgradeSimulator.simulate over project POMs of chain; only exactly one step, no note, targetAfter matches
0 ⇒ exclusion (remove-exclusion) > displaced (higher ⇒ raise, lower ⇒ note "no longer exists") > local repo (add-dependency; cause as INFO so fix comes first)
compiler: hit with scope test/runtime ⇒ set-scope compile (inherited ⇒ open-file, transitive ⇒ add-dependency); visible hit ⇒ note only (reactor module ⇒ rebuild with -am)
"Could not initialize class" ⇒ own cause (static initializer), not classpath
tests: ClasspathChecksTest compiles real classes via javax.tools (--release 8) into JARs of @TempDir repo; ClasspathChecksTestAccess.compile for other packages (ClassFileTest); end-to-end: fixture 12-no-such-method (real mvn + Surefire, rule 10 displaced ⇒ raise)

[preflight core/preflight]
Preflight.run → Report: Item per finding (Topic, Status, Evidence, FixActions like card), light GREEN|YELLOW|RED; every check yields ≥1 row
PreflightContext: user settings.xml from setup.getUserSettings() else ~/.m2; global from BuildSetup.getMavenHome()/conf; SAX line from cause; POMs via ProjectPoms.reactor(profiles()) + PomLocator (missingPoms builds all models first)
model 4.1.0/<subprojects> under Maven 3 ⇒ ERROR, Maven version unknown ⇒ WARNING; truncated search ⇒ WARNING
release = max over modules of maven.compiler.release/target/source (interpolated; location = property holding literal) + <release>; maven-toolchains-plugin ⇒ only INFO + toolchains.xml check
enforcer ranges via VersionRange (like enforcer: unreadable = satisfied)
dependency without version reported only if parent chain + BOM imports complete; profile not active but managing it ⇒ WARNING
NEVER report maven-default-http-blocker as user's own http mirror
network only with Options.network(true) (RemoteRepositories + RepositoryProbe.HTTP: HEAD, proxy from settings.xml incl. nonProxyHosts, NEVER send credentials); tests inject Options.probe(...)
missing parent/BOM "in no repository" only if all repos answered (401/error ⇒ no verdict)
BuildSetup.getMavenHome: CLI = MAVEN_HOME/PATH or unpacked wrapper dist (~/.m2/wrapper/dists/…); IDE sets IdeMaven.mavenHome; MavenSettings.getProxies()/activeProxy(protocol)

[LogOutline core/io]
LogOutline.of(lines): lines 0-based; modules (`---< g:a >---` + Building …), plugin steps (`--- mojo (exec) @ x ---`), reactor summary, BUILD SUCCESS/FAILURE; getFirstError skips NOT_A_CAUSE (`COMPILATION ERROR :`, `Tests run:` …); download runs ≥ MIN_FOLD ⇒ Fold
isDownloadNoise(line) = also basis of console folding (fast exit, tolerates ANSI/\r/\n)
