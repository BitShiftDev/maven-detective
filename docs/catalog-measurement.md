# How well does the error catalog work?

Measured on 2026-12-24 with logs of real failed builds. The logs come from
[BUMP](https://github.com/chains-project/bump) (MIT licence), a collection of builds that broke after a dependency
update. They are not part of this repository; the sampling below is reproducible.

| Set | Logs | Catalog of 0.1.6: right cause | New catalog: right cause |
| --- | --- | --- | --- |
| A – first look (30 projects, 10 of the logs from GitHub Actions) | 30 | 20 (67 %) | 28 (93 %) |
| B – fresh (30 other projects, labelled before the first run) | 30 | 21 (70 %) | 28 (93 %) |

A third set of 544 logs from the same collection served to find gaps while the new rules were written. There the share of
logs that end as "unknown" fell from 29 % to 6 %. These logs have no labels, so this number says nothing about correctness.

**Set B is the honest number.** Set A was measured first, but its misses were known while the rules were written.

## How it was done

1. Draw logs at random, at most one per project, and only from projects that are in no other set.
2. Read each log and write the expected rule into `labels.properties` (`file.log=rule-id`), without running the tool.
3. Run `evaluate <dir>`. A log counts as right when the first diagnosis is the expected rule.

One label in set B was wrong and was corrected afterwards: the log shows many `cannot access …` messages, but one line
below them says `class file has wrong version 61.0, should be 55.0`. Both catalogs found the JDK as the cause.
With the original label the results of set B are 20 and 27.

## What is still missed

- Jenkins plugins whose dependency "requires Jenkins 2.359 or higher" (one log in each set). There is no rule for it on
  purpose: the collection contains many Jenkins plugins, other projects never see the message.
- Set A: one log mixes ordinary compiler errors with `cannot find symbol`. The card leads with the missing symbol, the
  label expects the ordinary compiler error that comes first.
- Set B: a BOM that cannot be downloaded was reported as an invalid POM. This is fixed since, but not counted here.

## Limits

- Every build in the collection broke after a dependency update. Failures such as a full disk, a rejected deploy or a
  failed signature hardly occur in it. Their rules are tested with logs of real Maven runs (3.9.11 and 4.0.0-rc-7) that
  were made to fail on purpose, see `core/src/test/resources/logs`.
- Most logs of set A and all logs of set B were recorded in Linux containers. Windows is covered by test logs only.
- 30 logs are a small sample: 28 of 30 means that the true rate is most likely somewhere between 79 % and 98 %.
