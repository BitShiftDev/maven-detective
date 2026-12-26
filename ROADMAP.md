# Roadmap

What is being worked on, what comes next and what is still open. There are no dates on purpose, and the order can
change. What is already done is in the [changelog](CHANGELOG.md).

**The goal stays the same:** know why your Maven build failed. One sentence of cause, backed by evidence from your own
files, and the same diagnosis in the IDE, in the terminal and in CI.

## Now: version 0.1.8

Version 0.1.7 is [released](CHANGELOG.md#017---2026-12-25). These changes are finished and come with 0.1.8. The [changelog](CHANGELOG.md#unreleased) has the full list.

- **A broader measurement of the catalog:** 140 logs from Windows, failed releases and mixed CI runs. The catalog names the right cause for 85 of them (61 %), see the [report](docs/catalog-measurement.md).
- **Logs copied from the Windows console, a quote or a Docker build** are read correctly, even with cut lines or a prefix before `[ERROR]`.
- **Most gaps the measurement found are closed:** rejected credentials and deploys while publishing, failed Git commands and other programs, test JVMs that abort, and the errors of a Maven started by Maven. The [report](docs/catalog-measurement.md#what-is-still-missed) shows the state before; the rate above was measured without these changes.
- **Java programs that fail in `exec:java` or `spring-boot:run`** have their own card.
- **JDK does not fit** is recognised for more messages, also in German, Japanese and Chinese.

## Next

- **Maven 4.0.0:** full support once the final version is out. Until then, CI also tries newer release candidates.
- **Remaining gaps from the measurement:** old mocking libraries on a newer JDK, wrong toolchains, and programs such as `gcloud` or ProGuard that fail without a clear message. They get a rule where a general one is possible.
- **More rules from real builds:** reports of [wrong or missing diagnoses](https://github.com/BitShiftDev/maven-detective/issues/new?template=misdiagnosis.yml) decide which ones come first.

## Later, still open

- **Your own rules everywhere:** today only the command line tool loads an [extra catalog](README.md#extend-the-error-catalog). The Maven extension and the IntelliJ plugin could do the same, so a team can share its rules.
- **The card on the run page of other CI systems:** the job summary only exists for GitHub Actions so far.
- **Maven Daemon in CI:** run the extension against a real `mvnd` as well.

## Not planned

- **Gradle.** Maven Detective stays with Maven.
- **Uploading logs or project data.** Checks stay local, and the network is only used when you explicitly ask for it.
- **Changing the build.** The Maven extension reports and never changes the outcome.

## Have a say

Is something missing, or is an open point important to you?
[Suggest it](https://github.com/BitShiftDev/maven-detective/issues/new?template=feature_request.yml), in English or
German. The most useful contribution is an anonymised log of a build that was diagnosed wrongly.
