# Logs for measuring the catalog

`collect.py` draws logs of real failed Maven builds. The error catalog is measured with them, see [docs/catalog-measurement.md](../../docs/catalog-measurement.md).

The logs belong to other people and may contain names or paths. They stay out of this repository; only the list of sources and labels is checked in: [labels-2026-12-25.csv](labels-2026-12-25.csv).

## Run

Needs Python 3.10 or newer and a logged-in [GitHub CLI](https://cli.github.com).

```bash
python3 -I tools/measurement/collect.py search build/measurement/candidates
python3 -I tools/measurement/collect.py draw build/measurement/candidates build/measurement/logs
```

`search` stores all candidates and downloads about 1.1 GB for it. Its result changes over time, because people open and delete issues. If it is interrupted, call it again; finished groups are kept.

`draw` picks the logs. The same candidates always give the same selection, in whatever order the search returned them. It never writes into an existing folder, so labels cannot get lost.

| Output of `draw` | Content |
| --- | --- |
| `<group>/<group>-01.log`, … | The logs in the order they were drawn. The name does not reveal the project |
| `sources.csv` | Group, file and link of every log |

Every group is a folder for `evaluate`: add a `labels.properties` and run `java -jar maven-detective-cli.jar evaluate build/measurement/logs/windows`.

## The same failure counts only once

`draw` takes one log per project, but copies of a template fail in the same way in many projects. In the first draw, one homework assignment was 17 of the 60 `windows` logs. So logs from different projects that show the same failure count only once: the first one in the order of the draw stays, the next projects in that order replace the others.

The same failure means that the same goal fails with the same message about the same name (variable, class, file, artifact). Paths, numbers, versions and project names do not matter. The same kind of failure is not enough, and neither is a general message such as "There are test failures". Whether the tool would diagnose it correctly must not play a role.

1. `python3 -I tools/measurement/collect.py similar build/measurement/logs` lists logs with common error messages. It only finds candidates, reading the logs decides.
2. Add the link of every repeated log to `repeated-failures.txt`.
3. Call `draw` again with a new folder. The other logs keep their names, the replacements get the next numbers. A number is missing if that project was already drawn for another group.
4. Check the replacements in the same way. Label them only after the last draw, because their numbers move up when one of them is left out.

This rule was added on 2026-12-25, after the `windows` logs had been read and before the tool ran on any log of the sample.

## Labels

`labels-2026-12-25.csv` holds the expected diagnosis of every drawn log. All labels were set before the tool ran on any of these logs, for the catalog of commit `9c54c641`.

| Column | Content |
| --- | --- |
| `group`, `file`, `link` | As in `sources.csv` |
| `label` | The expected rule. `none`: no rule fits the cause, `unknown`: the log does not show the cause |
| `second_label` | Result of a second, blind labelling of 30 logs, empty for all others |

The 30 logs are those with the smallest SHA-256 of `maven-detective-2026-12-25`, `second-label` and `<group>/<file>`, joined by line breaks, among the 140 logs outside `disk-full`. Both rounds were done by Claude. For the second one, a fresh agent got the rules and the logs under neutral names, but not the first labels.

Both rounds agree on 29 of 30 logs. The exception is `windows-22`: Maven got `.0.0` as a lifecycle phase because the command line was split in the wrong place. The first label was `plugin-missing`, the final one is `none`, because no plugin is missing.

## Groups

| Group | Logs | Source |
| --- | --- | --- |
| `windows` | 60 | GitHub issues with a failed Maven build and a Windows path |
| `release` | 40 | GitHub issues in which `maven-deploy-plugin`, `maven-gpg-plugin` or `central-publishing-maven-plugin` failed |
| `mixed` | 40 | Failed GitHub Actions runs of Java projects from [GHALogs](https://zenodo.org/records/14796970) (CC BY-SA 4.0) |
| `disk-full` | all | GitHub issues with the message of a full disk |

The search looks for plugins and paths, not for error messages. Otherwise it would mostly find logs the catalog already knows. Only the full disk has no other mark, so this group is reported as a count and not as part of the hit rate.

## Rules of the draw

- At most one log per project, across all groups. Every project has the same chance, no matter how many issues or failed runs it has.
- No project from `excluded-projects.txt`. Logs of these projects were known while the rules were written.
- A log needs `BUILD FAILURE` and at least one `[ERROR]` line. Line breaks, quote marks and colour codes in between do not matter, so logs that are hard to read are not sorted out.
- From an issue, the first code block with such a build counts, otherwise the whole text.
- From a GitHub Actions run, the first job with such a build counts. Runs with more than 10 MB of packed logs and forks are left out.
- No log from `repeated-failures.txt`, see [above](#the-same-failure-counts-only-once).
- If a download fails for good, `draw` stops instead of taking the next log. Otherwise the network would decide what is drawn.

`draw` loads single logs out of the GHALogs archive (142 GB) and its table of contents (100 MB). Loaded logs stay in the candidates folder, so a second draw does not need the network.

## Tests

```bash
python3 tools/measurement/test_collect.py
```
