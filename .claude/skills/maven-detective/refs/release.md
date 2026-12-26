[release]
process + secrets: RELEASING.md
CHANGELOG.md English, Keep a Changelog; `## [x.y.z]` ⇒ Marketplace change notes (HTML, Changelog object in intellij-plugin/build.gradle.kts) + GitHub release text (:intellij-plugin:releaseNotes); allowed markup only `### `, `- `, `**…**`, `` `…` ``, `*…*`, `[t](u)`
releaseNotes reads `## [<version>]`, for -SNAPSHOT `## [Unreleased]`; release version fails if section missing/empty; SNAPSHOT may have empty [Unreleased] (normal right after release; build.yml plugin job runs releaseNotes on main)
.github/neues.yml: newest first, one sentence per version, de + en in double quotes; bitshiftdev.de reads it at the tag ⇒ entry before tagging, release.yml fails without (pre-releases exempt)
tag.yml (workflow_dispatch on main, phone): checks version/CHANGELOG/neues.yml/green build, creates tag via API, dispatches release.yml with the tag as ref (tag created with GITHUB_TOKEN does not trigger on: push)
tag v<version> ⇒ release.yml: draft with maven-detective-<v>.zip, maven-detective-cli-<v>.jar, extension JAR, SHA256SUMS; jobs test (foreign code) + build (signs, uploads artifact `release`) read-only, only draft has contents: write and runs no Gradle/Maven
publishing draft ⇒ publish.yml: Marketplace (environment marketplace) + Maven Central
Central USER_MANAGED ends at VALIDATED: user clicks Publish at central.sonatype.com → Deployments; Claude cannot
Central is permanent: published version never deletable/replaceable
after release: version=<next>-SNAPSHOT in gradle.properties, keep `## [Unreleased]` as empty heading
CI flake: fixture 10-ear-module-not-dependency downloads maven-ear-plugin from Central into empty repo; "The POM for …maven-ear-plugin… is missing" + card "artifact not resolvable" instead of javaee-packaging = network, not code ⇒ `gh run rerun <run-id> --failed`
