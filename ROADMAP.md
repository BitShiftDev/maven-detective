# Roadmap

What is being worked on, what comes next and what is still open. There are no dates on purpose, and the order can
change. What is already done is in the [changelog](CHANGELOG.md).

**The goal stays the same:** know why your Maven build failed. One sentence of cause, backed by evidence from your own
files, and the same diagnosis in the IDE, in the terminal and in CI. Around that cause, Maven Detective also answers the
everyday questions about your dependencies, and it is going to run your Maven goals.

## Now: version 0.2.0

These changes make up version 0.2.0, which is not released yet. The [changelog](CHANGELOG.md#unreleased) has the full list.

- **Version conflicts of a module, rated by risk:** in the IDE and as the command `conflicts` of the command line tool.
- **List and tree of all dependencies:** the tree can be reversed to see who brings a dependency in, and the views can be filtered by scope.
- **Exclude, remove, set version:** you see which version applies afterwards, in every affected module, before the POM changes.
- **A tab in your `pom.xml`:** conflicts, list and tree next to the text, with the same actions.

## Next

- **Run Maven goals:** one popup that searches favourites, recent goals, phases and plugin goals, and runs them for a module, for a module with the modules it needs, or from the root. Every run goes through *Build Doctor*.
- **Your own goals:** save a goal with a name, a target, profiles and placeholders, for yourself or shared with your team through Git.
- **Run and debug tests with Maven:** a class, a method or a package, with Surefire or Failsafe.
- **Terminal in the module:** open it in the right directory, or copy the command.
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
