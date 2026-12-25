# How well does the error catalog work?

On 140 logs of real failed builds that it had not seen before, the catalog names the right cause for **85 (61 %)**. It
names a wrong cause for 11 and none for 44. Measured on 2026-12-25 with builds on Windows, failed releases and mixed
CI runs.

This is much less than the 28 of 30 (93 %) of the [first measurement](#first-measurement-2026-12-24). All of those
builds broke after a dependency update, so that number does not carry over to other failures.

## Results

The new catalog is the one of commit [`9c54c641`](https://github.com/BitShiftDev/maven-detective/commit/9c54c641),
0.1.7 is the released command line tool. Both ran once over the same logs. Brackets show the share of right causes and
the range in which the true rate lies with 95 % confidence (Wilson).

| Group | Logs | 0.1.7: right | wrong | unknown | New catalog: right | wrong | unknown |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Windows | 60 | 30 (50 %, 38–62 %) | 9 | 21 | 31 (52 %, 39–64 %) | 8 | 21 |
| Release | 40 | 26 (65 %, 50–78 %) | 0 | 14 | 26 (65 %, 50–78 %) | 0 | 14 |
| Mixed | 40 | 28 (70 %, 55–82 %) | 3 | 9 | 28 (70 %, 55–82 %) | 3 | 9 |
| All three | 140 | 84 (60 %, 52–68 %) | 12 | 44 | 85 (61 %, 52–68 %) | 11 | 44 |

**Full disk**, only as a count because there are so few logs: 0.1.7 recognises 2 of 4, the new catalog 3 of 4. The
others end as unknown.

- **The new catalog is hardly better than 0.1.7 on this sample.** One of the 140 logs changes from wrong to right
  (`windows-74`), none gets worse.
- **Wrong cards often sound sure:** 8 of the 11 are marked `certain`.
- **"Unknown" is sometimes the honest answer:** for 9 of the 44 logs the catalog has no rule. They count as missed
  anyway.
- **"All three" is only the sum.** The size of the groups was fixed in advance and does not reflect how common such
  failures are.

### By cause

New catalog, all three groups, causes with at least five logs:

| Cause | Logs | Right | Wrong | Unknown |
| --- | --- | --- | --- | --- |
| Signing failed | 24 | 23 | 0 | 1 |
| Tests failed | 21 | 19 | 1 | 1 |
| Access denied (401/403) | 13 | 4 | 0 | 9 |
| Artifact cannot be resolved | 11 | 9 | 1 | 1 |
| External program failed | 11 | 3 | 0 | 8 |
| No rule for this cause | 10 | 0 | 1 | 9 |
| Deploy rejected | 8 | 0 | 1 | 7 |
| JDK does not fit | 7 | 5 | 1 | 1 |
| Quality check not passed | 6 | 3 | 1 | 2 |
| Maven plugin does not fit the environment | 5 | 3 | 0 | 2 |

### Two choices that move the numbers

| Counted differently | 0.1.7: right | New catalog: right |
| --- | --- | --- |
| Windows as first drawn, with repeated failures | 37 of 60 (62 %, 49–73 %) | 37 of 60 (62 %, 49–73 %) |
| Release, missing GPG key counted once | 13 of 27 (48 %, 31–66 %) | 13 of 27 (48 %, 31–66 %) |

- **Repeated failures count once.** This rule was not there from the start. It was added after the Windows logs had
  been read, but before the tool ran on any log of the sample. One homework assignment, copied into many projects, was
  17 of the 60 Windows logs. The rule replaced 17 logs: 16 copies of the assignment and one other repetition. Both
  catalogs recognise the assignment, so the rule lowers the Windows rate from 62 % to 52 % (0.1.7: 50 %). See
  [the rule](../tools/measurement/README.md#the-same-failure-counts-only-once).
- **One message carries the release group.** 14 of its 40 logs end with `gpg: no default secret key`, and both
  catalogs recognise all 14. The projects are independent of each other, so the logs stay in. If the message counts
  only once, the rate falls from 65 % to 48 %.

The rule `java-program-failed` is newer than 0.1.7, which therefore cannot name it. This does not affect the
comparison: only `windows-70` has that label, and the new catalog misses it too.

## How it was done

1. Draw logs at random, at most one per project, and only from projects whose logs were not known while the rules were
   written. [tools/measurement](../tools/measurement/README.md) describes the sources, the draw and the script.
2. Freeze the catalog. Read each log and write down the expected rule before the tool runs on any of them. `none`
   means that no rule fits the cause, `unknown` that the log does not show it. The guidelines for labelling were
   extended while reading, but always before the first run.
3. Label 30 of the 140 logs a second time without knowing the first label. Both rounds agree on 29.
4. Settle how to count, then run `evaluate` once per catalog and group.

A log is right when the first diagnosis is the expected rule. It is unknown when the tool names no cause or finds no
error at all, and wrong in every other case. A log with the label `none` is never right.

The logs belong to other people and are not part of this repository.
[labels-2026-12-25.csv](../tools/measurement/labels-2026-12-25.csv) lists the link and the label of every log. The
`mixed` logs come from [GHALogs](https://zenodo.org/records/14796970) (CC BY-SA 4.0), all others from GitHub issues.
Labels, catalog and parser were not changed after the run.

## What is still missed

- **401 and 403 while uploading:** 8 of the 12 release logs with this cause end as unknown. The catalog knows
  `status code: 401`, but not `Error code 401, Unauthorized`, `with status code 401` or `Status: 401`.
- **Rejected deploys:** none of the 8 is recognised. Among them are a version that is already published, a missing
  address to publish to, a file that is too large (413) and a server that does not answer.
- **Programs started by the build:** 8 of the 11 logs end as unknown, for example with `git`, `gcloud`, `native-image`
  or ProGuard.
- **Tests that fail because of classes or the JDK:** three cards say "Tests failed", although the real cause is a few
  lines further down in the log.
- **Unusual line starts:** the parser finds no error at all in 4 logs. In `release-14`, for example, `Error:` precedes
  `[ERROR]`. `release-30` is recognised as soon as the `[INFO]` in front of `[ERROR]` is removed.

### Wrong causes

0.1.7 names the same wrong cause for these 11 logs, and is also wrong on `windows-74`.

| Log | Expected | Diagnosis | What happened |
| --- | --- | --- | --- |
| [windows-22](https://github.com/Spacehaven-modding-tools/SpaceHavenModTemplate/issues/2) | `none` | `plugin-missing` | The command line was split in the wrong place, Maven got `.0.0` as a lifecycle phase |
| [windows-29](https://github.com/testng-team/testng/issues/2422) | `runtime-class-conflict` | `test-failures` | A TestNG class is missing in the test JVM |
| [windows-31](https://github.com/jenkinsci/github-autostatus-plugin/issues/182) | `jdk-mismatch` | `test-failures` | PowerMock does not work on Java 21 |
| [windows-53](https://github.com/reactor/BlockHound/issues/357) | `unknown` | `test-failures` | A test listener cannot be created, the log does not say why |
| [windows-54](https://github.com/Samsuik/IonSpigot/issues/13) | `corrupt-jar` | `artifact-not-resolvable` | The local repository holds HTML instead of a plugin's POM |
| [windows-65](https://github.com/ucbull/maven/issues/1) | `artifact-not-resolvable` | `plugin-missing` | The certificate of Maven Central is not trusted; the plugin prefix also has a typo |
| [windows-66](https://github.com/jacoco/jacoco/issues/909) | `runtime-class-conflict` | `test-failures` | JaCoCo and AspectJ change a test class, the JVM rejects it |
| [windows-70](https://github.com/coekie/flowtracker/issues/4) | `java-program-failed` | `runtime-class-conflict` | `exec:java` got a class name with a backslash |
| [mixed-09](https://github.com/rabbitmq/rabbitmq-java-client/actions/runs/6779707563/attempts/1) | `deploy-rejected` | `repository-unavailable` | The server answers the deploy with 502 |
| [mixed-17](https://github.com/kafka-ops/julie/actions/runs/6545405084/attempts/1) | `test-failures` | `repository-access-denied` | A Kafka exception in a test looks like a repository that denies access |
| [mixed-27](https://github.com/hypfvieh/dbus-java/actions/runs/6796358612/attempts/1) | `quality-gate` | `compile-error` | Checkstyle stops the build, the card blames the compiler |

### Labels open to debate

Four of these labels can be seen differently. They were not changed after the run.

- `windows-22`: no plugin is missing, but the card rightly says that `.0.0` is not a lifecycle phase. This is also the
  one log on which the two rounds of labelling disagreed.
- `windows-54`: "cannot be resolved" is a consequence of the broken file.
- `windows-65`: the typo named on the card has to be fixed as well.
- `mixed-09`: the card names the 502, which is what the server answered.

If all four diagnoses counted as right, the new catalog would reach 89 of 140 (64 %) and 0.1.7 would reach 88 (63 %).

## Limits

- **Excerpts:** the Windows and release logs come from GitHub issues. Many are shortened to the lines someone found
  important, or were changed by copying. Complete logs of failed Windows builds are hard to find.
- **Age:** the mixed logs are complete, but date from July to November 2023. Messages of newer plugins are missing
  there.
- **Labels:** Claude, an AI model, set all labels, in the second round too. Mistakes that both rounds share stay
  invisible.
- **Size:** with 40 to 60 logs per group the ranges are wide and overlap. The sample does not prove that one group
  works better than another, nor that complete logs work better than excerpts.
- **Full disk:** these logs were found by searching for the error message itself, so they say little about messages
  the catalog does not know.

## First measurement, 2026-12-24

The logs come from [BUMP](https://github.com/chains-project/bump) (MIT licence), a collection of builds that broke
after a dependency update. They are not part of this repository. "New catalog" in this section is the one that became
0.1.7.

| Set | Logs | Catalog of 0.1.6: right cause | New catalog: right cause |
| --- | --- | --- | --- |
| A – first look (30 projects, 10 of the logs from GitHub Actions) | 30 | 20 (67 %) | 28 (93 %) |
| B – fresh (30 other projects, labelled before the first run) | 30 | 21 (70 %) | 28 (93 %) |

A third set of 544 logs from the same collection served to find gaps while the new rules were written. There the share of
logs that end as "unknown" fell from 29 % to 6 %. These logs have no labels, so this number says nothing about correctness.

**Set B is the honest number.** Set A was measured first, but its misses were known while the rules were written.

### How the first measurement was done

1. Draw logs at random, at most one per project, and only from projects that are in no other set.
2. Read each log and write the expected rule into `labels.properties` (`file.log=rule-id`), without running the tool.
3. Run `evaluate <dir>`. A log counts as right when the first diagnosis is the expected rule.

One label in set B was wrong and was corrected afterwards: the log shows many `cannot access …` messages, but one line
below them says `class file has wrong version 61.0, should be 55.0`. Both catalogs found the JDK as the cause.
With the original label the results of set B are 20 and 27.

### What the first measurement missed

- Jenkins plugins whose dependency "requires Jenkins 2.359 or higher" (one log in each set). There is no rule for it on
  purpose: the collection contains many Jenkins plugins, other projects never see the message.
- Set A: one log mixes ordinary compiler errors with `cannot find symbol`. The card leads with the missing symbol, the
  label expects the ordinary compiler error that comes first.
- Set B: a BOM that cannot be downloaded was reported as an invalid POM. This is fixed since, but not counted here.

### Limits of the first measurement

- Every build in the collection broke after a dependency update. Failures such as a full disk, a rejected deploy or a
  failed signature hardly occur in it. Their rules are tested with logs of real Maven runs (3.9.11 and 4.0.0-rc-7) that
  were made to fail on purpose, see `core/src/test/resources/logs`.
- Most logs of set A and all logs of set B were recorded in Linux containers. Windows is covered by test logs only.
- 30 logs are a small sample: 28 of 30 means that the true rate is most likely somewhere between 79 % and 98 %.
