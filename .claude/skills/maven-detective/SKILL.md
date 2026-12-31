---
name: maven-detective
description: Maven Detective repo (io.github.bitshiftdev.mavendetective): Java 8 core + Maven extension + IntelliJ plugin diagnosing failed Maven builds. Use for any work here: catalog, checks, module A, plugin UI, fixtures, CI, release.
---
[project]
explains failed Maven builds: diagnosis card (Diagnose-Karte) = cause, evidence, confidence certain|likely, quick fixes
Build Doctor = module B (catalog + checks); module A = dependency analysis: A1 why this version, A2 conflict matrix, A3 duplicate classes, A4 exclusions, A5 unused/undeclared, A6 upgrade simulator
core: model, MavenLogParser, events, MiniYaml, rule engine, checks, FixExecutor, CLI, snapshot/, env/ (IDE vs CLI), deps/ (module A), preflight/; Java 8 bytecode (release 8), tests Java 17
maven-extension: DetectiveEventSpy writes events JSONL + prints card into Maven log; embeds core in its JAR
intellij-plugin: tool window "Maven Detective", MavenRunListener, FixRunner, inspections; toolchain 21, IntelliJ 2025.3 (sinceBuild 253), needs Maven + Java plugins
fixtures/: one project per error category, triggers it on purpose
language: code comments, commit messages, catalog base texts German; every Markdown published on GitHub (README, CHANGELOG, CONTRIBUTING, RELEASING, docs/) English
local only, gitignored, never commit: `Maven Detective – *.md` (Plugin-Konzept = roadmap + gates, UI-Plan, Plan 0.1.3, Plan Maven-Versionen, Testplan, Abnahme 0.1.3), STATUS.local.md (state + Nächste Schritte; read before larger features)
Gate 1: 2026-12-24 28 of 30 right (dependency updates only); 2026-12-25 85 of 140 (windows, release, mixed; catalog 9c54c641) (docs/catalog-measurement.md)
open: plugin never clicked through in runIde (A1–A6, preflight, log navigator, U1–U6); English texts not proofread by native speaker; Gate 2 = verifyPlugin (network ⇒ CI only)

[rules]
NEVER add runtime dependency to core (runs in Maven class loader; Json + MiniYaml hand-written)
core + maven-extension: Java 8 API only (CI extension-on-java8 runs fixtures on Java 8): no var, records, List.of, String.isBlank, text blocks; house style explicit type args `new ArrayList<String>()`
checks only read files/settings: NEVER write, NEVER network
extension NEVER changes build, swallows every internal error ⇒ API missing in older Maven fails silently (no card); hence compileAgainstMaven
IntelliJ Maven API only via adapter IdeMaven
IDE NEVER attaches extension (IntelliJ sets -Dmaven.ext.class.path for own listener; second value overrides it) ⇒ IDE diagnoses from text log + own Maven model
secrets: core/Secrets.mask(text) (URL user info, -Dname=value with secret name); Evidence/Diagnosis/FixAction label/Preflight.Item/Change mask in constructor, FixAction params stay raw ⇒ mask when shown; new output of raw text (log, URL, command) ⇒ Secrets.mask
extension: state of one run ONLY in DetectiveEventSpy.Run (mvnd keeps the instance, calls init() per build)
NEVER user-facing text in code: core Texts.t, plugin MavenDetectiveBundle.message (refs/plugin.md); new key ⇒ both language files
NEVER bump org.slf4j:slf4j-api major (extension compileOnly vs slf4j 1.7.x shipped by Maven 3.9; Dependabot ignores it)
new user-visible behaviour/fix ⇒ English line under `## [Unreleased]` in CHANGELOG.md; new category/check/command ⇒ README

[Texts core]
core/Texts.t("key", args…); texts.properties = English/default, texts_de.properties German
placeholders hand-made: {0} verbatim (no thousands separators); {0|one|more} by number, words may contain {0}; named {artifact|…} left alone (catalog templates)
language: Texts.setSource (plugin) > -DmavenDetective.language (CLI also --lang) > MAVEN_DETECTIVE_LANGUAGE > JVM locale (de ⇒ German, else English)
core tests run with de (Gradle systemProperty); run-fixtures.sh exports de (its greps match German card texts)
enum texts: prefix + name() (confidence.*, change.area.*, usage.kind.*)
stay German, not in Texts: catalog validation, YAML/JSON parser, POM tag scanner messages
TextsTest: keys + placeholders equal in both files, catalog has _en everywhere

[build]
JDK 21; gradle.properties: version, mavenVersion=3.9.11 (extension compiles against this API; = reference in fixtures/maven-versions.txt), platformVersion=2025.3
./gradlew :core:test (incl. LogCatalogTest) | :maven-extension:jar (build/libs/maven-detective-extension-<v>.jar) | :maven-extension:fixtureTest (needs mvn on PATH) | :maven-extension:compileAgainstMaven | :intellij-plugin:buildPlugin | :intellij-plugin:verifyPlugin (downloads IDEs) | :intellij-plugin:runIde
sandbox (~/.gradle + /tmp read-only, no X11): `~/.gradle/wrapper/dists/gradle-*/…/bin/gradle --offline` with GRADLE_USER_HOME=$TMPDIR/gh GRADLE_RO_DEP_CACHE=~/.gradle/caches JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$TMPDIR/jtmp -Djava.awt.headless=true" DISPLAY= ; buildPlugin -x buildSearchableOptions
outside sandbox only: full ./gradlew (release check, network) with JAVA_HOME=/usr/lib/jvm/java-21-openjdk (shell's sdkman current = Java 8 ⇒ "Gradle requires JVM 17"); Plugin Verifier; install-maven.sh
gh outside sandbox only (sandbox gh not logged in, shared IP hits anonymous rate limit); keyring login BitShiftDev
job logs while run still going: `gh api --allow-escape-sequences repos/BitShiftDev/maven-detective/actions/jobs/<id>/logs`
plugin tests incl. BasePlatformTestCase (JUnit 3 style testXxx) run offline in sandbox: `:intellij-plugin:test --tests '*Name*'` ~20 s, all 254 a few min; JUnit 5 model tests (PanelModelsTest) without IDE
platform tests on pooled-thread work: dispatchAllInvocationEventsInIdeEventQueue() not enough ⇒ PlatformTestUtil.waitWithEventsDispatching(msg, () -> done, s)

[CLI]
java -jar core/build/libs/maven-detective-core-*.jar <cmd>; shared opts --project DIR, --markdown, --tree tree.txt|- (dependency:tree -Dverbose output), --all
diagnose build.log|events.jsonl|- [--catalog extra.yaml] [--id] [--format text|markdown|json|sarif] (json/sarif: always one valid document, report/MachineReports)
evaluate logs/ [--catalog] = Gate 1; optional labels.properties (file.log=rule-id; none = no rule for cause, always a miss; unknown = log hides cause, hit if diagnosed unknown); prints right/wrong/unknown + 95 % Wilson range (cli/HitRate)
validate-catalog extra.yaml | changes (snapshot diff) | outline build.log|- [--strip] [--context N] | preflight [--network] (exit 3 = red)
why g:a [--module DIR] [--local-repo DIR] (A1) | conflicts [--module DIR] [--local-repo DIR] (A2; exit 3 = higher version displaced) | matrix [--pin g:a[:version]] (A2)
exclusions [--remove] (A4; exit 3 = stale) | duplicates [--exclude] (A3; exit 3 = differing copies at runtime) | analyze [--declare] [--remove] (A5; exit 3 = certain findings)
upgrade g:a:version|property=value [--manage] [--fetch] [--apply] (A6; exit 3 = downgrade/new conflict, 1 = no place found)

[git]
account BitShiftDev, repo public; commit messages German, style like git log
NEVER Claude attribution in commits/PRs (no Co-Authored-By, no "Generated with Claude")

[refs]
refs/catalog.md: diagnosis flow, build-doctor-v1.yaml, regex/MiniYaml limits, _en texts, javac locales, test logs (logs/, logs-negative/, logs-multi/), new-rule steps
refs/checks.md: Check API, CheckBench/Diagnoses tests, ChecksContractTest VARS, log numbers, cancellation, quick-fix types + adding one, class origin (rules 9/10), preflight, LogOutline
refs/module-a.md: pom/ (ProjectPoms, PomFile, ProfileContext, PomLocator, EffectiveModel), deps/ A1–A6 (ConflictMatrix, ExclusionAudit, ModuleClasspath, JarIndex, DuplicateClasses, DependencyUsage, DependencyResolver, UpgradeSimulator, PomFetcher), PomEditor
refs/plugin.md: DetectivePanel, Navigator, AnalysisResults, card/history/fix loop, preflight + log views, editor insights, dependency views, POM preview, settings, bundle/MessageFormat, colours/icons, IntelliJ API pitfalls
refs/extension-ci.md: extension properties + events, snapshots, fixtures + fixtures.txt, Maven version matrix, install-maven.sh, compileAgainstMaven, CI jobs, acceptance project
refs/release.md: CHANGELOG → release notes, tag + workflows, Maven Central publish, CI flake
