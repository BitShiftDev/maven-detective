# Changelog

<!-- Each version's section becomes the change notes on the JetBrains Marketplace
     and the text of the GitHub release (build.gradle.kts → changeNotes, task releaseNotes).
     Format: https://keepachangelog.com/ – one section "## [x.y.z] - YYYY-MM-DD" per release,
     with "### …" groups and "- " list items below. Allowed inline: **bold**, `code`, [text](URL). -->

## [Unreleased]

### Added

- *Run Goal…* opens a popup that finds a lifecycle phase, a plugin goal or a saved Maven run configuration with a few letters and starts it, without the mouse. Abbreviations work as everywhere in the IDE: `ptr` finds `process-test-resources`. Enter starts it with Run, Shift+Enter with Debug.
- The popup always says what is built, and Tab switches it: the module, the module with the modules it needs, the module with the modules that depend on it, or the whole build from the root. The module comes from the selection in the *Project* or *Maven* tool window, which can be several modules, otherwise from the open file. Run configurations start exactly as they are saved.
- If something cannot be started, for example because the project is still loading, the popup says why and stays open.
- The popup finds all goals of the plugins used by the selected modules, for example `versions:display-dependency-updates`. They also start for the root, for several modules and with required modules when only one module uses the plugin, where Maven on the command line says "No plugin found for prefix". If the modules use different versions of a plugin, each is listed with its version.
- If a plugin is missing in the local repository, the popup says so and downloads it when you press Enter or click on it. Esc cancels the download. Nothing is downloaded without that.
- `Ctrl+D` (`Cmd+D` on macOS) turns any entry of the popup into a favorite. Favorites come first, followed by the goals you started most recently. Both are remembered per project in your workspace, not in Git. A plugin goal is remembered without its version, so it stays valid after an update. If the selected module does not use the plugin, the entry is grey and says why.
- The popup also runs any Maven command you type or paste, for example `clean install -DskipTests` or `mvn versions:set -DnewVersion=2`. A leading `mvn` or `mvnw` and line breaks from a copied command are dropped. Plugin goals work with their prefix for every target if a selected module uses the plugin. `$class$` and the other placeholders use the open file. Options you type, such as `-T`, `-s` or `-Dname=value`, replace the ones from the Maven settings of the IDE. If Maven would reject the command, for example because an option lacks its value, the popup says so beforehand.
- While you type, the popup suggests phases, plugin goals, options with a short explanation and profiles, also after a comma and with `!` to switch a profile off. The right arrow key at the end of the text takes over the selected entry, so you can continue typing.
- Below the list the popup shows the complete command and its folder before anything starts. This is exactly what Enter starts, also for run configurations. Passwords and tokens are masked.
- Below the search field the popup shows whether tests run, whether Maven works offline and whether it updates snapshots, no matter if that comes from the command, the settings of the IDE or `.mvn/maven.config`. `Ctrl+T`, `Ctrl+O` and `Ctrl+U` (`Cmd` on macOS) or a click switch it for this run only.
- `Ctrl+P` (`Cmd+P` on macOS) opens all profiles the IDE knows. Each can be on, off or left to Maven, for this run only. If the command names a profile that the IDE does not know, or that no module of this run has, the popup says so and still starts it: Maven 4 stops in that case. It also says that only Maven 4 understands `-P?name`.
- Typed commands are remembered like every other entry, as recently used and as favorites, also in the menu *Maven*. A command that contains a password or token starts, but it is never stored, and the popup says so.
- Every entry of the popup says how it ended last time and how long it took, for example "last run green, 42 s". This belongs to the goal and its target: `verify` for one module and `verify` for the whole build have their own results, and Tab switches between them. For a run configuration every run counts, also those you start elsewhere in the IDE. A rebuild after a quick fix counts as well, a run you stop does not. The last 200 results are kept per project in your workspace, not in Git.
- *Repeat Last Goal* starts the last run from the popup or its menu entries again without opening the popup: the same command with the same modules, switches, profiles and placeholder values, with Run or Debug as before, no matter which file is open. The menu entry names what it starts. It also works after a restart of the IDE, except for a command that contains a password or token. If the module or the run configuration no longer exists, a message says so. The shortcut is `Ctrl+Alt+Shift+Q` on Windows and Linux. On macOS there is none, because `⌥⇧⌘Q` logs you out there.
- The menu *Maven* lists up to ten favorites. A click starts them with Run for the selected module.
- The shortcuts are `Ctrl+Alt+R` for the module and `Ctrl+Alt+Shift+R` for the root (*Run Goal in Root…*) on Windows and Linux. On macOS both actions have no default shortcut, because the IDE uses these keys itself. While the plugin Maven Helper is active, its popup keeps these keys, unless you assign your own shortcut to the actions. Both are also at the top of the menu *Maven* in the *Project* tool window and the editor, and in the context menu of the modules in the *Maven* tool window.
- New kind of failure 30, *Profile does not exist*: Maven 4 stops before the first module if a command names a profile that no module of this run has. The diagnosis names the profiles, says why Maven does not know them and what to do, in the IDE, in the Maven extension and on the command line. So far it said "Unknown error". Maven 3 only prints a warning and continues, as does Maven 4 with `-P?name`.

### Fixed

- *Download Missing POMs* in the upgrade simulator uses the `settings.xml` selected in the Maven settings of the IDE, with its mirrors and credentials. So far Maven used the one in `~/.m2`.
- With Maven 4, *Download Missing POMs* and `upgrade --fetch` no longer report an error after a successful download. The message only contained the path of a temporary folder.
- If downloading missing POMs fails, the message names the cause. So far it left out exactly this line and only showed advice such as "Re-run Maven using the -X switch".
- A second *Rebuild* quick fix in a row keeps the option of the first one. After *Rebuild with `-am`* and then *Rebuild with `-U`*, Maven gets both options, each as its own argument. Options and multi-module directory of the run configuration are kept as well.
- The command in the history of the *Build Doctor* is the one that was started. It now contains the selected modules (`--projects`) and a POM file with another name (`-f`). It no longer contains settings that the IDE did not pass to Maven, such as *Work offline* before IntelliJ IDEA 2026.3 or the failure behavior.
- The headline of an upgrade simulation lists the current versions in ascending order, as the status line does, no matter in which order the modules come. This also applies to the output of `upgrade` and to Markdown.
- *What has changed?* reports a switch to or from offline mode only if Maven was really started with or without `-o`. It no longer relies on *Work offline*, which the IDE does not always pass on, and it notices `-o` in the goals and in the settings of the run configuration.

## [0.2.0] - 2027-01-01

### Added

- *Why This Version?* shows the dependencies of a module in three views. **Conflicts** lists the version conflicts of the module with the version that applies and everyone who requests another one, the risky ones first. **List** is the previous view. **Tree** shows the complete dependency tree and says which entries are displaced, duplicate or set by `dependencyManagement`. Search, selection, *Jump to Source* and *Copy* work in all three, and the explanation of the selected version stays next to them.
- Conflicts are rated. *Risky* means that a higher version was displaced. *Set by the project* means that `dependencyManagement` replaced a requested version, with a warning if it pushes the version below the requested one, which the dependency tree does not show at first glance. *Harmless* means that only lower versions were displaced.
- The tree can be turned around with *Reversed*: below every artifact you see who brings it in, up to the module. This includes requests whose version was displaced and entries the normal tree only lists as duplicates. *Who Brings This In?* in the context menu of every view opens it at the selected artifact.
- The views can be limited to the scopes `compile`, `runtime`, `provided`, `test` and `system`. The filter only hides entries, it never changes the rating of a conflict or the version that applies. A line above the views names the active filter, and a jump to a hidden artifact offers to reset it.
- The views can hide the `groupId` and show the size of the JARs in *List* and *Tree*. Filter, display and direction of the tree are remembered per project.
- *Exclude…* in the context menu of every view removes a transitive dependency. The dialog lists all direct dependencies that bring the artifact in, also through entries the tree marks as duplicate or displaced, and you choose where to exclude it.
- *Remove…* in the same menu deletes a direct dependency from the POM that declares it. An entry in `dependencyManagement` stays.
- *Set Version…* in the same menu sets the version of an artifact. It offers the versions requested in the module together with who requests them, and accepts any other fixed version. The dialog says where the version is changed and why there, and warns if the chosen version is below a requested one.
- *Exclude…*, *Remove…* and *Set Version…* show the effect before anything is written: which version applies afterwards or that the artifact is gone, what else changes, new risky conflicts, and every affected module if the change belongs in a parent in the project. Everything is calculated from the local POMs without network; if POMs are missing, the dialog says so. Places in profiles or outside the project are named, not changed.
- The tab *Dependencies* next to the text of every `pom.xml` shows the same views, explanation and actions for the module of that file. It is only loaded when you look at it. IntelliJ IDEA opens a `pom.xml` in the tab you used last, *Text* or *Dependencies*.
- *Settings → Tools → Maven Detective* turns the tab *Dependencies* on or off. Until you choose, it is off while the plugin Maven Helper is active, because that adds a similar tab.
- The preview of a POM change names its effect above the diff if it was calculated. If the preview is turned off, the effect is part of the notification, and the preview still appears if the result is incomplete or a new risky conflict appears.
- CLI: `conflicts` lists the version conflicts per module, rated in the same way, with the place that sets the version (file and line). Works from the local POMs without network, or with `--tree` from the output of `mvn dependency:tree -Dverbose`; prints text or Markdown and names missing POMs. The exit code is 3 if there is a risky conflict.

### Changed

- The page *Conflicts*, which compares the modules of the project with each other, is now called *Conflict Matrix*.

### Fixed

- *Why This Version?* no longer lists an artifact with another type or classifier, such as a test JAR, as a displaced version.
- The upgrade simulator names a BOM or a parent of the module that is missing locally, so that it can be loaded, instead of only the versions that depend on it.
- If the same dependency is declared twice in a POM, quick fixes change the last one, which is the one Maven uses.
- Upgrade simulator and `upgrade` no longer report a conflict as new when the same dependency already asked for a higher version than the one in use. If the version in use rises without being high enough, or the dependency asks for a lower one, they say that the conflict remains, and the exit code is no longer 3 because of it. If the version in use drops or the dependency asks for a higher one, the warning says that an existing conflict gets worse.
- *Copy* in the context menu of *Why This Version?* and of the history in the *Build Doctor* takes the row you right-click. Until now it took the row selected before.
- The introductions of *Upgrade Simulator* and *Exclusions* show `<dependency>`, `<parent>` and `<exclusion>` again instead of fragments such as `lt;exclusiongt;`.
- The diagnosis of a runtime conflict, the descriptions of the two inspections and the help of the command line tool no longer contain internal names such as “module A”.
- The history of the *Build Doctor* marks only the selected run. Until now, all rows turned blue after the first selection.
- The list of modules in *Why This Version?* is sorted by name.
- The card of the *Build Doctor* opens at the top. Until now, a card with long texts could open scrolled down.
- The field *Artifact* in the *Upgrade Simulator* is only as high as its text needs. Until now it filled the whole row. It also keeps its border when the size of the tool window or the theme of the IDE changes.
- If the version comes from a profile, the *Upgrade Simulator* and its result tab link to the place in the POM instead of showing the full path of the file.
- If modules use different versions of an artifact, a parent or a BOM, the *Upgrade Simulator* shows them all as current, from three on the lowest and the highest, and suggests a newer version as soon as one module is below it. Until now it only knew the version of one module.
- Loading *Why This Version?* can be cancelled, like the other pages. The page then says what is missing and offers to load it again.

## [0.1.8] - 2026-12-26

### Added

- *Build Doctor* recognises Java programs that fail in `exec:java` (exec-maven-plugin): the card shows the exception of the program, or names the main class that is missing or not compiled.
- *JDK does not fit* covers a release the JDK no longer supports in the old form too (`Source option 1.5 is no longer supported`) and in German, Japanese and Chinese. The card advises to raise the release, not to switch to an older JDK.
- *JDK does not fit* recognises a JDK that is too old for the project (`invalid target release: 25`, `release version 25 not supported`) in German, Japanese and Chinese as well.
- *Access denied* recognises rejected credentials while publishing, in the wording of every Maven version since 3.3, of the Maven Central portal and of the Nexus staging plugin. It also names a missing `<server>` and credentials that are empty because an environment variable is not set.
- *Deploy rejected* covers the messages of older Maven versions, a rejected `maven-metadata.xml`, a server that cannot be reached, violated Nexus staging rules and deployments that Maven Central refuses.
- Test runs whose JVM aborts (`There was an error in the forked process`): the card names the reason, for example a missing class or a library that accesses JDK internals.
- *External program failed* recognises failed Git commands of the release plugin, `native-image`, and plugins that only report an exit code. *Java program failed* covers `spring-boot:run`.
- Plugins that cannot read the class files of a newer Java (`Unsupported class file major version`), Groovy compiler errors, and an encrypted GPG passphrase that cannot be decrypted.

### Changed

- CLI: `evaluate` counts wrong causes and "unknown" separately and prints the range the true hit rate most likely lies in. The new label `none` in `labels.properties` marks causes without a rule; they always count as missed.
- The error catalog is measured on a broader sample: 140 logs of failed builds on Windows, failed releases and mixed CI runs, instead of 30 builds that broke after a dependency update. As of 2026-12-25 it names the right cause for 85 of them (61 %), version 0.1.7 for 84 (60 %). The [report](https://github.com/BitShiftDev/maven-detective/blob/main/docs/catalog-measurement.md) lists the results per group and what is still missed.

### Fixed

- Logs copied from the Windows console: lines the console cut at the window width, even in the middle of a word, are joined again before the *Build Doctor* looks for the cause. Logs that are not wrapped are read as before.
- Logs pasted as a quote (`> [ERROR] …`) or copied from a Docker build (`#12 18.07 [ERROR] …`, or `18.07 [ERROR] …` in the summary): the *Build Doctor* finds the errors behind these prefixes. Until now it reported an unknown line format.
- Output of a Maven started by Maven (`[INFO] [ERROR] …`, for example in `release:perform`) and lines copied from the GitHub Actions web page (`Error: [ERROR] …`): the *Build Doctor* finds the errors in them.
- Wrong causes: a downloaded POM that is really a web page (login, rate limit) is no longer reported as an artifact that cannot be found, Checkstyle findings are no longer taken for compiler errors, and `Not authorized to …` and `cannot access a member of …` in the output of an application no longer count as a repository or compiler problem.

## [0.1.7] - 2026-12-25

### Added

- *Build Doctor* recognises 13 more kinds of failure: overloaded or broken repositories (429, 5xx), rejected deploys, ordinary compiler errors, Lombok versions that do not fit the JDK, Javadoc errors, failed quality checks (Checkstyle, Spotless, JaCoCo, PMD, SpotBugs, Apache RAT, license headers, dependency lock), a full disk, failed GPG signing, `-Dtest` patterns without a match, failed external programs (npm, protoc, Docker), Maven plugins that do not fit the environment, a missing `pom.xml` and a missing `.git` folder.
- Diagnosis as JSON or SARIF 2.1.0: `diagnose --format json|sarif` on the command line, `-DmavenDetective.jsonFile=…` and `-DmavenDetective.sarifFile=…` in the Maven extension. With SARIF, GitHub code scanning shows the diagnosis at the affected line of a pull request.
- More precise causes for known problems: mixed JUnit versions, `<release>1.8</release>`, a module missing from the module path, `Artifact has not been packaged yet`, and missing methods or variables, where the class exists but its version does not fit.
- POM model 4.1.0 (Maven 4): `<subprojects>`, an empty `<parent/>`, versions Maven takes from the reactor, and subprojects found by folder are understood by the preflight, the dependency views and the checks.
- Preflight: a POM that needs Maven 4 (model 4.1.0 or `<subprojects>`) is an error when the build runs with Maven 3 – Maven stops while reading it. If the Maven version is unknown, it is a warning.

### Changed

- The Maven extension officially supports Maven 4 from release candidate 4.0.0-rc-7 (Java 17 or newer). A failure with that version now fails the CI build; until now it was only measured.
- Profiles count: preflight, dependency views, upgrade simulator and the checks of the *Build Doctor* evaluate profile activation like Maven – `activeByDefault`, JDK, operating system, properties, files, packaging, `-P`/`-D` from the run and from `.mvn/maven.config`, `MAVEN_ARGS`, and `<activeProfiles>` from `settings.xml`. *Why This Version?* names the profile a version comes from. Values inside a profile are never changed automatically; the fix opens the place instead.
- Modules are found by following `<modules>` instead of searching folders. POMs that no module list mentions (samples, test data) no longer count as part of the project.
- Core library: the classes for POMs moved to the package `core.pom` and shared helpers to `core.base`; `RunArguments` moved from `core.snapshot` to `core.env`. Code that uses `maven-detective-core` as a library has to adjust its imports.

### Security

- Credentials no longer show up in the output. User names and tokens in repository URLs (`https://user:token@host`) and the values of properties such as `-Dgpg.passphrase` or `-Dnexus.token` are masked on the diagnosis card, in the Markdown report, in the GitHub Actions job summary, in the preflight, in the events file, in the history of the IDE and in logs saved as test cases.
- *Since the last green build* compares secret `-D` properties without storing them: snapshots keep only a short hash, and the card shows `***#…`. Values that older versions stored in plain text under `~/.maven-detective/snapshots` are replaced as soon as the snapshot is read.

### Fixed

- With Maven 4, a dependency without a version is now recognised as an invalid POM. Maven 4 words the message differently (`for groupId='…', artifactId='…'`), so the card showed "Unknown error".
- A repository that answers with 429 or 503 is no longer answered with "rebuild with `-U`", which only adds load; a rejected deploy no longer looks like a failed download.
- Compiler errors without a missing dependency no longer end as "unknown" with nothing but `COMPILATION ERROR :` on the card. The card names file, line and the first message.
- When Maven cannot download an imported BOM, the card names the BOM instead of the versions that are missing because of it.
- Projects with more than 500 modules were silently cut off, so a broken POM beyond that limit did not show up. The limit is now 10,000 POMs, and reaching it is always reported.
- Modules in folders named `build`, `out`, `src` or `target` were missing.
- Maven extension with the Maven Daemon (`mvnd`): errors, repository events and settings of an earlier build no longer appear on the card of the next one. Every build now starts from an empty state.
- Preflight: a dependency without a version is fine when an active profile provides the version, and only a warning when a profile that is not active could. Before, the light was red although Maven built the project.
- Preflight: a dependency with a classifier or type (`commons-lang3` with classifier `tests`) no longer counts as managed because the plain JAR is. Maven manages them separately and stops, so the light is red now.
- Quick fixes that write a file directly replace a `pom.xml`, `settings.xml` or `.mvn/jvm.config` only after the new content is completely written, so a crash or a full disk can no longer leave half a file. Permissions and symbolic links stay as they are.
- *Build Doctor*: "Fixed" and "Same cause" after a quick fix now belong to the rebuild that the fix started. Another Maven build running at the same time, or one started later because the rebuild never began, no longer gets the result.
- *Build Doctor*: the "build is running" banner disappears even when the analysis of a log ends with an internal error or is cancelled.

## [0.1.6] - 2026-12-24

### Added

- Conflict matrix: *Open in Editor Tab* shows the matrix in an editor tab, with the details next to it – room for large reactors with many versions. The tab and the tool window share one calculation; jumps from the `pom.xml` and the overview go to the tab while it is open.
- Conflict matrix filters for large reactors: *Only Deviating Modules* hides module columns that already use the suggested version everywhere, *Most Versions First* puts the most divergent artifacts on top. Column headers drop the name prefix all modules share (`shop-order` → `order`); the tooltip shows the full module.
- Pom, a pixel-art fox with a hat, is the mascot: waving in *Build Doctor* before the first run, happy on the card of a green build and in dependency pages without findings, sad when a failed run has no recognizable cause, surprised when a search matches nothing. *Settings | Tools | Maven Detective | Show Pom* hides the fox.

### Changed

- New tool window icon: a magnifying glass wearing a detective hat, drawn separately for each size in light and dark.

### Fixed

- IntelliJ plugin: file links and quick fixes whose path has leading or trailing whitespace now open the file outside WSL too.

## [0.1.5] - 2026-12-04

### Added

- *Build Doctor* history: every run now shows how long it took and the Maven command it ran with (goals, options, profiles, `-D` properties and the flags IntelliJ adds from the Maven settings, such as `-o`, `-U` or `-T`) in a second line, in its tooltip and in the header of the diagnosis card. Logs pasted from the clipboard show the duration from Maven's `Total time:` line.
- New category *File locked*: a file in `target/` that cannot be deleted or overwritten – kept open by another program on Windows (running application, Explorer, virus scanner; English and German system messages) or owned by another user on Linux and macOS, for example after a Docker run as root.
- *JDK does not fit* recognises Maven running on a JRE instead of a JDK (`No compiler is provided in this environment`, and `Unable to locate the Javac Compiler` on Java 8).
- Maven extension in GitHub Actions: the diagnosis card is also appended as Markdown to the job summary, so the cause shows up on the run page; `-DmavenDetective.summary=false` turns it off.

### Fixed

- The Windows message "The process cannot access the file …" in test output is no longer taken for a compiler error (*Compiler error caused by a dependency* with an empty class name).
- Projects in WSL with IntelliJ IDEA 2026.3: the home directory and environment of the WSL distribution were never read (the IDE reported an `IllegalStateException` after every successful Maven build), so `settings.xml` and the local repository inside WSL were missing for *IDE vs. command line*, the preflight and the dependency views.
- Preflight with network check: a repository whose root answers HTTP 404 (or another 4xx) no longer counts as reachable. Repository managers like Nexus 3 answer this way because their root is not browsable, but a wrong repository name gives the same answer. For Maven Central and mirrors in front of it, the preflight now asks for a metadata file that every Central proxy serves: found means reachable, missing means a warning to check the URL. Other repositories are shown as not confirmed.
- *Usage*: no more "Outdated stub in index" errors for generated sources that Maven deleted or rewrote during or right before the analysis; generated source roots are synced with the disk first, and files that are gone are skipped.

## [0.1.4] - 2026-12-01

### Changed

- *Duplicate classes* is several times faster on large multi-module projects (about 10 s → 1.3 s for 450 modules): each module now only looks at classes that occur in more than one JAR of the project instead of hashing every class of its classpath, and every JAR is checked once per run instead of once per module.
- *Check All*, *Conflicts*, *Exclusions* and *Usage* reuse the POMs read earlier in the session instead of parsing every POM (including large BOMs) again; the preflight checks each artifact in the local repository once instead of once per module; fewer file system calls overall (noticeable on Windows with a virus scanner).
- Analyses that take longer than a second write their steps with timings to `idea.log` (*Help | Show Log*), so slow projects can be measured without sharing their files.

### Fixed

- Projects in WSL with the IDE on Windows: Linux paths in the Maven log (`/home/…/pom.xml`) are translated to the `\\wsl.localhost\…` paths the IDE sees, so links on the card, *Open file*, the banner on the failing POM and the checks that read those files work; *IDE vs. command line* and the preflight use the home directory and login environment of the WSL distribution instead of the Windows ones; *Fetch missing POMs* in the upgrade simulator runs Maven inside WSL; JARs in WSL are read through the IDE's file system instead of the slower Windows share.

## [0.1.3] - 2026-11-30

### Changed

- The Maven extension is tested in CI against Maven 3.8, 3.9, 3.10 and the latest Maven 4 release candidate (3.6.3 is measured as well); the README names the Maven Central coordinates instead of a placeholder note.

### Fixed

- Maven extension: compiler errors are recognised on the card in the Maven log and from the events file; the extension only kept "Compilation failure", not the `javac` lines below it, so every compiler error showed "Unknown error" there (the IDE reads the text log and was not affected).
- Compiler errors from a `javac` running in German, Japanese or Chinese (`Package … ist nicht vorhanden`, `Symbol nicht gefunden`, …) are recognised; Maven compiles in its own JVM, so the messages follow its locale – before, the card showed "Unknown error".
- A plugin without `<version>` that is found in no plugin repository (`Error resolving version for plugin …`) is recognised as *Plugin missing or without version* instead of "Unknown error".
- CLI: `diagnose`, `evaluate`, `outline` and `--tree` read logs that are not UTF-8 – a Maven log written by a Windows console (code page, e.g. `»` in Surefire's summary) or redirected by PowerShell (UTF-16) – instead of stopping with "Input length = 1".

## [0.1.2] - 2026-11-19

### Fixed

- IDE: the tool window docked left or right (also floating or dragged narrow) switches to a narrow layout: lists, history and outline move above the content, toolbars, the diagnosis card's title and its buttons wrap instead of being cut off.
- IDE: the explanation on empty pages (Conflicts, Duplicate Classes, Exclusions, Usage, Upgrade Simulator) wraps to the visible width.
- IDE: the Preflight view scrolls as a whole, like the diagnosis card; in a low tool window the list of checks was squeezed to two rows.
- Maven 4: a missing child project (`Child subproject … does not exist`) and a malformed or non-parseable POM (`Unable to read model: …`) are recognised again – from the extension's events and from the text log – instead of showing "Unknown error".
- IDE: undoing a POM quick fix takes a single **Undo** again; before, the first one only moved the caret back from the changed line.
- A text log with a very long error line full of spaces no longer stalls the diagnosis; removing the trailing `-> [Help 1]` took minutes on such lines.
- POM quick fixes no longer fail on a POM that contains an empty `<exclusion/>`.
- Custom catalogs (`--catalog`): a folded block (`>`) turns a blank line into one line break, as YAML does, instead of two.
- Blocked http repository: a longer URL that only starts like the blocked one (`…/m2-old` for `…/m2`) is no longer taken for it; before, the card offered a quick fix that found nothing to replace.
- Compiler errors from Windows (`/C:/project/src/…/App.java:[12,9]`) open the right file; the drive letter was lost.
- A missing plugin version is found when the plugin's configuration contains other `<plugin>` entries (e.g. `reportPlugins`).
- Network errors: `Unknown host repo.example.com` at the end of a line names the host; the mirror from `settings.xml` is shown for repositories that only the extension's events name, and the cause names the first repository that failed, not the last.
- Line numbers, class file versions and `-Xmx` values too large for a number no longer end a check with an error ("Check '…' failed"), and doubling a huge `-Xmx` no longer gives a negative value.
- IDE: cancelling a diagnosis also stops reading the project's POMs and skips the remaining rules.
- Dependency analysis: coordinates written as expressions (`<groupId>${project.groupId}</groupId>`, also in `artifactId`, `type` and `classifier`) are resolved like in Maven; before, such sibling dependencies got no managed version and were missing from the tree. `${project.parent.artifactId}` and `${parent.groupId}` are resolved too.
- A dependency declared twice in the same POM counts with its last declaration, as in Maven (before: the first); duplicate `dependencyManagement` entries are merged the way Maven applies them.
- Dependency tree without Maven: a scope set by `dependencyManagement` is taken as is for transitive dependencies (e.g. `provided` below a `runtime` dependency stays `provided`), and a `system` dependency that wins keeps its scope – both as in Maven.
- A dependency on the `test-jar` of another module in the reactor points to its `target/test-classes`, not to its main classes.
- `dependency:tree` output whose module version contains `+` (`1.0.0+build.5`) is read; before, that module's tree was dropped.
- IDE: a `pom.xml` saved twice within the same second with the same length is no longer served from the cache in its old version (file systems with one- or two-second timestamps).
- Preflight: an unreadable version range such as `(1.0)` in an enforcer rule is ignored instead of reported as violated.
- Preflight and network check choose mirrors exactly as Maven does: a `mirrorOf` list with spaces (`central, snapshots`) does not mirror `snapshots` (Maven compares the entries untrimmed), an exact repository id ends the list, and `external:*` / `external:http:*` look at the host like Maven (`localhost.corp.example` is external, `HTTP://` and `dav:http://` count as http).
- Proxies from `settings.xml`: `nonProxyHosts` is split at `|` only, as in Maven – a comma does not separate hosts; `file:` repositories get no proxy; a repository URL with credentials (`https://user:token@host/…`) is matched by its real host.
- `settings.xml`: `${NAME}` without `env.` is resolved from the environment, as Maven does.
- Preflight: http repositories on `0.0.0.0` or on a host that merely starts with `localhost` are reported as blocked, like Maven blocks them; a relative `<localRepository>` in `settings.xml` is resolved against the project, not against the IDE's working directory; the own repository manager is matched to a `settings.xml` mirror with case-sensitive paths.
- IDE vs. command line: with several downloads of the same Maven version under `~/.m2/wrapper/dists`, the one for the project's current `distributionUrl` is used (and with it its `conf/settings.xml`); a Java version with absurdly long numbers no longer breaks the comparison.
- "What changed?": the most recent snapshot is chosen by time, not by text – across the switch from summer time and between runs in different time zones.
- Command line: an unknown option (`--markdwon`), an option without its value or a second file name is reported with exit code 2 instead of being ignored; options also work as `--option=value` (before, `--project=dir` was taken for the file name). `why` and `matrix --pin` reject coordinates with an empty part (`g:`, `:a`).
- Command line: a `pom.xml` that cannot be parsed is reported as unreadable, with the reason, instead of "No pom.xml"; `changes` shows both times in the same format.
- The console card no longer fails on a quick fix without file parameters, and the plain-ASCII card (consoles without UTF-8) writes accented letters without their accent (`é` → `e`) and an emoji as a single `?`.
- Counts in reports use singular and plural correctly ("1 module", "1 rule", "1 line").
- `upgrade --manage` no longer refers to a `--pin` option and says that a pinned version does not override a direct `<version>`.
- Extension: an exception from a plugin whose message cannot be read no longer costs the card, the other build errors and the snapshot; a repository event without a readable failure and a POM problem without a severity are kept as well.
- Extension: a read-only or full snapshot folder (e.g. a restored CI cache) no longer hides "Since the last green build" on the card.
- IDE: the quick fix **Rebuild without offline mode** now rebuilds without `-o`/`--offline` and without the IDE's *Work offline* setting; before, it restarted the same offline run (or, for a log from the clipboard, did nothing).
- IDE, Duplicate Classes: the button counts the exclusions it inserts; the same exclusion recommended by two findings counted twice.
- IDE, Upgrade Simulator: a version with spaces, `=` or `:` is rejected with a message instead of being simulated and written into the POM.

## [0.1.1] - 2026-11-17

### Fixed

- **What changed?** in the IDE no longer reports "No change" when the green and the red run differ only in their profiles or `-D` arguments (e.g. `verify -Pgreen` vs. `verify`). Profiles and properties are now read from the run configuration's goals and command-line options too, the card lists the switched profile and the versions the POMs declare directly under it (e.g. `jackson-databind 2.18.2 → 2.15.4 (gateway)`), and it says when transitive effects could not be compared because the IDE reads dependencies from its Maven import.
- Maven extension: a failing Surefire/Failsafe test (`NoSuchMethodError`, `NoClassDefFoundError` …) is now diagnosed from the test reports instead of showing "Unknown error"; only reports written by the current run are read.
- Maven extension: the reference of a green `verify` run kept only the dependencies of the last plugin (runtime scope), so the next red run listed test dependencies such as JUnit as "new".
- Upgrade simulator: no more "version changed from X to X" steps for modules that already have the target version.
- Upgrade simulator: when POMs are missing locally, an unknown version is no longer shown as a downgrade ("→ null"); lower versions, removals and new conflicts of such a module only appear once the POMs are there.
- POM quick fixes find dependencies written with entities or CDATA (`<groupId>org&#46;acme</groupId>`), keep a comment next to the value (`<version>1.0<!-- LTS --></version>`) and escape what they write: a property value like `a&b` no longer produces invalid XML, and an invalid property name is rejected.
- Loading missing POMs for the upgrade simulator ignores commented-out `<repositories>` and coordinates whose version contains XML characters.
- IDE: the quick fix "Remove exclusion" (when an exclusion removes the class a `NoClassDefFoundError` is looking for) is now offered on the diagnosis card and runs with diff preview and undo; before, the button was missing.
- Paths with spaces (`C:\Users\Jane Doe\…`, `OneDrive - Company`) are kept whole: the compiler error opens the right file, a corrupt JAR is offered for deletion, a missing child module is named.
- An exception that the application logs without `[ERROR]` (e.g. from a passing test) no longer produces a diagnosis for a successful build and no longer outranks a real Maven error.
- Dependency analysis: exclusions from the `dependencyManagement` of a dependency's own POM apply; a path back to the module itself is a cycle; transitive `system` dependencies are kept like in Maven. Duplicate classes without a resolved tree use the same resolution as the other analyses.
- Exclusion hygiene: an exclusion in a parent POM only counts as stale when no inheriting module still needs it.
- A property that references itself (`<x>${x}${x}</x>` or `a → b → a`) is reported as unresolved instead of filling the memory; a POM with a UTF-8 BOM works in the upgrade simulator.
- Unused dependencies (command line): text blocks with `\"""`, Groovy `'''` strings and classes named inside `${…}` in Kotlin/Groovy strings are read correctly.
- Preflight: proxies and mirrors are chosen like Maven across user and global `settings.xml`; `requireJavaVersion 8` accepts Java `1.8`; Homebrew Maven and a relative `-Dmaven.repo.local` are found.
- Cancelling "Download missing POMs" also stops Maven on Windows.
- **What changed?**: plugins that set properties during the build (jacoco `argLine`, build numbers) no longer make every run look like a changed effective POM; the same project opened via different spellings or symlinks shares one reference; credentials in mirror URLs are masked.
- IDE: "Show cause" in a console opens the diagnosis of that run, not the newest one.
- IDE: an analysis that was running while Maven re-imported is marked as outdated; a quick fix re-imports only the changed modules (and those inheriting from them) instead of the whole project; read-only POMs are checked before anything is written.
- IDE: "Fix all" for undeclared dependencies declares each dependency once; Apply in the upgrade simulator is off while the result is outdated or a new simulation runs; the preflight can be stopped; Ctrl+C works in the preflight and setup views; column widths in the conflict matrix survive a search; opening a page no longer saves half-edited POMs.

### Performance

- Editor hints and the stale-exclusion inspection are recomputed only when a `pom.xml` is saved or Maven re-imports, not on every file change; reactor POMs are read once.
- One shared cache for JARs and POMs in the IDE, cleared when memory is low or a project closes; older runs in the Build Doctor history no longer keep their console and full log.
- The log navigator reads large logs in the background; logs pasted from the clipboard are capped like logs of runs.
- "What changed?" with thousands of changes across hundreds of modules, the diagnosis card's log tail and the conflict matrix's cells are faster.

## [0.1.0] - 2026-11-14

First public release: IntelliJ plugin, Maven core extension and command line share one analysis core.

### Build Doctor

- Explains a failed Maven build as a card with cause, evidence, confidence (`certain`/`likely`) and a quick fix – in the IDE, in the Maven log (extension) and on the command line.
- Error catalog v1 with 14 rules: cached failed downloads (`.lastUpdated`), missing credentials, blocked http repositories, corrupt JARs, invalid or unresolvable POMs, reactor problems, wrong JDK, missing plugins, enforcer rules, out of memory, runtime class conflicts, missing compile dependencies, EAR/WAR/EJB packaging and failed tests.
- Class origin for `NoSuchMethodError`, `NoClassDefFoundError` and `package … does not exist`: which JAR the JVM loads, whether it has the member, which version lost or which exclusion removed the class.
- **What changed?** Every green run becomes the reference; a later red run lists JDK, Maven, profile, parent, plugin and dependency changes since then.
- **IDE vs. command line:** compares Maven, JDK, `settings.xml`, profiles and `.mvn/` configuration.
- **Preflight:** traffic light for `settings.xml`, JDK, Maven, project, local repository and (on request) remote repositories before the build runs. Remote repositories can be checked through your own repository manager (**Custom Nexus**, CLI `--nexus URL`); the preflight can be switched off in the settings.
- **Log navigator:** modules, plugin steps, the failed module and the first real error; download noise folded, also in the console.
- Quick fixes: rebuild with `-U`/`-am`, runner JDK, plugin version, delete `.lastUpdated` files, JVM option; fix-and-check loop rebuilds and reports "Fixed ✓" or the new diagnosis.

### Dependency analysis

- **Why this version?** Decision chain for every dependency – declaration, dependencyManagement, imported BOM, property, nearest-wins path – each step links to its POM line.
- **Conflict matrix:** artifact by module for the whole reactor; pins a deviating version in the common parent.
- **Duplicate classes:** classes in more than one JAR of a module, also under different coordinates, with the exclusion that removes the redundant JAR.
- **Exclusion hygiene:** inspection and page for exclusions that no longer exclude anything.
- **Unused and undeclared dependencies:** based on the classes your sources name, with declare, remove and change-scope fixes; live inspection on imports.
- **Upgrade simulator:** shows what goes up, down, appears or disappears in every module's tree before a version, BOM, parent or property changes; applies exactly the simulated change.

### IntelliJ plugin

- Tool window with Overview, Build Doctor and Dependencies; badge on red builds; results marked stale after each Maven import.
- Hints in `pom.xml`: managed version inlay, "3 modules · 2 versions" code vision, gutter icons, banner on the file the last build failed on.
- Every quick fix that edits a `pom.xml` shows a diff first (can be switched off).
- Settings under *Tools | Maven Detective*; user interface and diagnoses in English or German.
- Supports IntelliJ IDEA 2025.3 and later.

### Command line and Maven extension

- CLI `java -jar maven-detective-cli-<version>.jar` with `diagnose`, `changes`, `why`, `matrix`, `exclusions`, `duplicates`, `analyze`, `upgrade`, `preflight`, `outline`, `evaluate` and `validate-catalog`.
- Maven core extension (`-Dmaven.ext.class.path=…`) prints the diagnosis card into the Maven log and can write structured events; runs on Maven 3.9 with Java 8 and later and never changes the build.
- Release workflow prepared for Maven Central (`io.github.bitshiftdev.mavendetective:maven-detective-core` and `io.github.bitshiftdev.mavendetective:maven-detective-extension`); the artifacts are not on Central yet, so `.mvn/extensions.xml` does not work until then – use the JAR from the GitHub release.

[Unreleased]: https://github.com/BitShiftDev/maven-detective/compare/v0.2.0...HEAD
[0.2.0]: https://github.com/BitShiftDev/maven-detective/compare/v0.1.8...v0.2.0
[0.1.8]: https://github.com/BitShiftDev/maven-detective/compare/v0.1.7...v0.1.8
[0.1.7]: https://github.com/BitShiftDev/maven-detective/compare/v0.1.6...v0.1.7
[0.1.6]: https://github.com/BitShiftDev/maven-detective/compare/v0.1.5...v0.1.6
[0.1.5]: https://github.com/BitShiftDev/maven-detective/compare/v0.1.4...v0.1.5
[0.1.4]: https://github.com/BitShiftDev/maven-detective/compare/v0.1.3...v0.1.4
[0.1.3]: https://github.com/BitShiftDev/maven-detective/compare/v0.1.2...v0.1.3
[0.1.2]: https://github.com/BitShiftDev/maven-detective/compare/v0.1.1...v0.1.2
[0.1.1]: https://github.com/BitShiftDev/maven-detective/compare/v0.1.0...v0.1.1
[0.1.0]: https://github.com/BitShiftDev/maven-detective/releases/tag/v0.1.0
