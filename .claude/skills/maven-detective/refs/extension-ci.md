[extension]
activation: .mvn/extensions.xml (Maven Central io.github.bitshiftdev.mavendetective:maven-detective-extension), -Dmaven.ext.class.path=<jar>, or $MAVEN_HOME/lib/ext/
properties: mavenDetective.eventsFile, mavenDetective.report=false (no card), mavenDetective.snapshots=false, mavenDetective.home, mavenDetective.jsonFile, mavenDetective.sarifFile (also written on green builds, then without results)
supported: Maven 3.8+ on Java 8+ (Maven 4 needs Java 17); Maven 4 officially from 4.0.0-rc-7, full promise only with 4.0.0 final
putLongMessage: compiler plugin's getMessage = only "Compilation failure"; javac lines only in AbstractMojoExecutionException.getLongMessage ⇒ event field text (first mojo exception in chain; ≤ MAX_LONG_MESSAGE 32 KiB; omitted if equal to message); without it every compiler error was "unknown" via events (IDE unaffected: reads text log)

[snapshots]
~/.maven-detective/snapshots/<project>-<hash>/ (green-*.json, latest-*.json); relocate -DmavenDetective.home / MAVEN_DETECTIVE_HOME; off -DmavenDetective.snapshots=false
green run = new reference; short green runs (validate, -pl) must not thin out reference
IDE vs extension snapshots: compare only what both measure same way

[fixtures]
fixtures/NN-name/ + line in fixtures/fixtures.txt: `<dir> | <rule-id> | <mvn-args> [| <min Maven version>]`; 4th column ⇒ skipped on older Maven (http blocker exists only since 3.8.1); POM model 4.1.0 ⇒ `4`, NEVER `4.0.0` (sort -V puts it after 4.0.0-rc-7 ⇒ skipped)
optional setup.sh gets local repo as $1; each fixture own local repo; online ones (no -o) seeded with downloads of earlier fixtures (run-fixtures.sh seed_repo/keep_downloads)
FIXTURE_CACHE=<dir> keeps downloads + Maven distributions between runs; CI: ~/.m2/repository via setup-java `cache: maven`, key .fixture-cache-key (one per Maven version) ⇒ avoids HTTP 429 of Maven Central
missing artifact on purpose ⇒ `-s ../empty-repository.xml` in fixtures.txt (empty file:// mirror): a lookup of a missing artifact is never cached, Central may answer 429 ⇒ rule repository-unavailable instead of the expected one
optional expect-card.txt: one ERE per line, must match card in Maven log besides rule id (Windows transliterates ä → ae, → → ->); use when rule id alone would pass with a broken check
12-no-such-method: setup.sh compiles text-util 1.0/2.0 + greeter (needs 2.0) with javac -source 8 into local repo; Surefire 3.5.4 + JUnit 4 from Central (network); text log via CLI lacks -Dmaven.repo.local ⇒ class-origin finds no JARs there (rule id still matches)
run-fixtures.sh: per fixture events path AND log fallback AND card in log; plus 09-changed-since-green (green → change version → red, snapshot diff) and extensions.xml from Central
logs of every run ⇒ build/fixture-logs/<maven-version>/ (FIXTURE_LOGS overrides) = raw source for test logs
other Maven locally: `export PATH="$(bash fixtures/install-maven.sh <version|latest-4> "$TMPDIR/maven"):$PATH"` (downloads ⇒ outside sandbox)

[fixtures/maven-versions.txt]
single source for build.yml, install-maven.sh, compileAgainstMaven, README: `<version> | <role> [| <sha512>]`
reference = core-and-extension on 3 OS; must equal mavenVersion in gradle.properties (Gradle config fails otherwise)
blocking = fixtures-matrix job, failure reds run; measured = runs with continue-on-error (3.6.3, below the promised 3.8)
sha512 column only for versions < 3.9 (Central has no .sha512 there; archive.apache.org throttles GitHub runners with HTTP 429)
now: 3.6.3 measured, 3.8.9 blocking, 3.9.11 reference, 3.10.2 blocking, 4.0.0-rc-7 blocking

[compileAgainstMaven]
compiles extension sources against maven-core of each listed version, output discarded; why: method only in newer Maven ⇒ NoSuchMethodError swallowed at runtime ⇒ card silently missing
in check: reference + blocking; single versions, also measured, via -PmavenApi=3.6.3[,4.0.0-rc-7]
Maven 4 compiled with --release 17 (its classes are Java 17), 3.x with 8

[CI build.yml]
token read-only (permissions: contents: read)
core-and-extension (ubuntu/windows/macos): reference Maven via install-maven.sh, NEVER runner's preinstalled mvn (version per image, changes unnoticed)
maven-versions → fixtures-matrix (every non-reference entry: compileAgainstMaven -PmavenApi + fixtureTest, uploads fixture-logs-<v>)
fixtures-maven4: install-maven.sh latest-4 = early warning for newer RCs, non-blocking; green on a new RC ⇒ raise version in maven-versions.txt + README
extension-on-java8; plugin (also runs releaseNotes); plugin-verifier (network)
setup-gradle always gradle-home-cache-strict-match: true (else restores newest cache of any job incl. multi-GB IDEs ⇒ disk full)
actions pinned by commit SHA + `# vX.Y.Z` comment

[acceptance project]
fixtures/acceptance/create-project.sh [dest] (default ~/Projekte/md-abnahme/spring-shop; aborts if dest exists): Spring Boot multi-module for runIde acceptance; checklist `Maven Detective – Abnahme 0.1.3.md`
main = green with findings A1–A6; branches kaputt/{fehlender-parent, plugin-ohne-version, no-such-method, test-scope, offline} = one Build Doctor case each
after creating: once `mvn -q test-compile` on main, then open in runIde
NEVER build kaputt/offline online (downloads commons-csv ⇒ case gone)
