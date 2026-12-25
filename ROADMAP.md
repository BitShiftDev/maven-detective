# Roadmap

What is being worked on, what comes next and what is still open. There are no dates on purpose, and the order can
change. What is already done is in the [changelog](CHANGELOG.md).

**The goal stays the same:** know why your Maven build failed. One sentence of cause, backed by evidence from your own
files, and the same diagnosis in the IDE, in the terminal and in CI.

## Now: version 0.1.7

These changes make up version 0.1.7. The [changelog](CHANGELOG.md#017---2026-12-25) has the full list.

- **28 instead of 15 kinds of failure**, among them ordinary compiler errors, rejected deploys, overloaded repositories, Lombok, Javadoc, quality checks and a full disk.
- **Maven 4** supported from release candidate `4.0.0-rc-7`, including POM model 4.1.0.
- **Diagnosis as JSON and SARIF**, so GitHub code scanning can show the cause on the pull request.
- **Profiles count:** preflight, dependency views and checks evaluate active profiles like Maven does.
- **Credentials masked** in every output.

## Next

- **Maven 4.0.0:** full support once the final version is out. Until then, CI also tries newer release candidates.
- **A broader measurement of the catalog:** more real logs from Windows, and more failures that do not come from a dependency update, such as rejected deploys, signing or a full disk. The [current measurement](docs/catalog-measurement.md#limits) hardly covers them.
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
