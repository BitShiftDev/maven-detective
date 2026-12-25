# Logs for measuring the catalog

`collect.py` draws logs of real failed Maven builds. The error catalog is measured with them, see [docs/catalog-measurement.md](../../docs/catalog-measurement.md).

The logs belong to other people and may contain names or paths. They stay out of this repository; only the list of sources and labels is checked in.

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
- If a download fails for good, `draw` stops instead of taking the next log. Otherwise the network would decide what is drawn.

`draw` loads single logs out of the GHALogs archive (142 GB) and its table of contents (100 MB). Loaded logs stay in the candidates folder, so a second draw does not need the network.

## Tests

```bash
python3 tools/measurement/test_collect.py
```
