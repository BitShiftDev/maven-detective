#!/usr/bin/env python3
"""Zieht Logs gescheiterter Maven-Builds, an denen der Fehlerkatalog gemessen wird.

Zwei Schritte, damit sich die Auswahl wiederholen lässt:

- `search` speichert alle Kandidaten: Issues aus der GitHub-Suche und die gescheiterten Läufe von
  Java-Projekten aus GHALogs (https://zenodo.org/records/14796970). Dieses Ergebnis ändert sich mit der Zeit.
- `draw` zieht daraus höchstens ein Log je Projekt. Gleiche Kandidaten ergeben immer dieselbe Auswahl.

Derselbe Fehler aus verschiedenen Projekten zählt nur einmal. `similar` nennt Logs, bei denen das sein kann. Wer sie
gelesen hat, trägt die Wiederholungen in `repeated-failures.txt` ein und zieht neu: Dafür rücken andere Logs nach.

Die Logs gehören anderen und kommen nicht ins Repository, eingecheckt wird nur die Liste der Quellen.

Aufruf: python3 -I tools/measurement/collect.py search <Ordner für Kandidaten>
        python3 -I tools/measurement/collect.py draw <Ordner für Kandidaten> <neuer Ordner für Logs>
        python3 -I tools/measurement/collect.py similar <Ordner mit Logs>
"""

import argparse
import csv
import gzip
import hashlib
import http.client
import io
import json
import re
import subprocess
import sys
import tarfile
import time
import urllib.error
import urllib.request
import zipfile
from collections import defaultdict
from dataclasses import dataclass
from datetime import date, timedelta
from itertools import islice
from pathlib import Path

HERE = Path(__file__).resolve().parent
EXCLUDED = HERE / "excluded-projects.txt"
REPEATED = HERE / "repeated-failures.txt"

# Steht fest, bevor die Kandidaten bekannt sind. Ein anderer Wert ergibt eine andere Stichprobe.
SEED = "maven-detective-2026-12-25"

GHALOGS = "https://zenodo.org/records/14796970/files/"
# Ein Lauf mit größerem Archiv wird übersprungen (das Archiv enthält alle Jobs, gepackt)
MAX_ARCHIVE = 10_000_000

# Mehr Treffer gibt die GitHub-Suche je Anfrage nicht heraus
SEARCH_LIMIT = 1000
PAGE_SIZE = 100
# Die Suche erlaubt 30 Anfragen in der Minute
SEARCH_PAUSE = 2.1
FIRST_ISSUES = date(2009, 1, 1)
ATTEMPTS = 5


@dataclass(frozen=True)
class Group:
    name: str
    # Anzahl der Logs; None = alle brauchbaren
    size: int | None
    # Begriffe der GitHub-Suche, je Eintrag eine Suche; leer = Läufe aus GHALogs
    searches: tuple[str, ...] = ()
    # Muss im Text des Issues vorkommen
    issue_pattern: str = ""
    # Muss im Log vorkommen, verglichen ohne Leerraum (siehe squeeze)
    log_pattern: str = ""


RELEASE_PLUGINS = ("maven-deploy-plugin", "maven-gpg-plugin", "central-publishing-maven-plugin")

# Reihenfolge der Ziehung: Ein Projekt kommt nur in der ersten Gruppe vor, die es zieht. Gesucht wird nach
# Plugins und Pfaden statt nach Fehlermeldungen, sonst kämen vor allem Logs, die der Katalog schon kennt.
# Bei der vollen Platte geht es nicht anders, deshalb steht sie am Ende und zählt nicht in die Quote.
GROUPS = (
    Group("windows", 60, (r'"C:\Users"',), issue_pattern=r"\b[A-Za-z]:\\+\w"),
    Group("release", 40, tuple(f'"{plugin}"' for plugin in RELEASE_PLUGINS),
          log_pattern=r"Failedtoexecutegoal[\w.-]+:(?:" + "|".join(RELEASE_PLUGINS) + "):"),
    Group("mixed", 40),
    Group("disk-full", None, ('"No space left on device"', '"There is not enough space on the disk"'),
          log_pattern="Nospaceleftondevice|Thereisnotenoughspaceonthedisk"),
)


# --- Kandidaten suchen ---


def search_page(query: str, page: int) -> dict:
    """Eine Seite der GitHub-Suche; bricht ab, statt mit unvollständigen Treffern weiterzumachen."""
    command = ["gh", "api", "-X", "GET", "search/issues", "-f", f"q={query}", "-f", "sort=created", "-f", "order=asc",
               "-F", f"per_page={PAGE_SIZE}", "-F", f"page={page}"]
    for attempt in range(ATTEMPTS):
        time.sleep(SEARCH_PAUSE if attempt == 0 else 30)
        result = subprocess.run(command, capture_output=True, text=True, encoding="utf-8")
        if result.returncode == 0:
            answer = json.loads(result.stdout)
            if not answer["incomplete_results"]:
                return answer
    sys.exit(f"GitHub-Suche gescheitert: {query}\n{result.stderr.strip() or 'Treffer unvollständig'}")


def search_issues(terms: str, first: date, last: date) -> list[dict]:
    """Alle Treffer im Zeitraum; er wird halbiert, solange die Suche mehr findet, als sie herausgibt."""
    query = f'"INFO BUILD FAILURE" {terms} in:body is:issue created:{first}..{last}'
    answer = search_page(query, 1)
    total = answer["total_count"]
    if total > SEARCH_LIMIT:
        if first == last:
            sys.exit(f"Mehr als {SEARCH_LIMIT} Treffer an einem Tag: {query}")
        middle = first + (last - first) // 2
        return search_issues(terms, first, middle) + search_issues(terms, middle + timedelta(days=1), last)
    items = answer["items"]
    for page in range(2, (total + PAGE_SIZE - 1) // PAGE_SIZE + 1):
        items += search_page(query, page)["items"]
    print(f"  {first} bis {last}: {len(items)} Issues")
    return [{"project": item["repository_url"].split("/repos/")[1], "link": item["html_url"], "body": item["body"] or ""}
            for item in items]


def search_group(group: Group, today: date) -> list[dict]:
    found = {}
    for terms in group.searches:
        for candidate in search_issues(terms, FIRST_ISSUES, today):
            found[candidate["link"]] = candidate
    return list(found.values())


def failed_java_runs() -> list[dict]:
    """Gescheiterte Läufe von Java-Projekten aus GHALogs, ohne Forks (gleicher Code, gleiche Fehler)."""
    java = set()
    for line in remote_lines("repositories.json.gz"):
        entry = json.loads(line)
        repo = entry.get("repo") or {}
        if repo.get("mainLanguage") == "Java" and not repo.get("isFork"):
            java.add(entry["_id"].lower())
    runs = []
    for line in remote_lines("runs.json.gz"):
        # Spart bei den meisten der vielen GB das Parsen
        if b'"failure"' not in line:
            continue
        run = json.loads(line)
        archive = (run.get("logs_archive") or {}).get("path")
        if archive and run["metadata"]["conclusion"] == "failure" and run["repository_name"].lower() in java:
            # Ohne Nummer des Versuchs zeigt der Link den letzten, das Log kann von einem früheren stammen
            link = f'{run["metadata"]["html_url"]}/attempts/{run["run_attempt"]}'
            runs.append({"project": run["repository_name"], "link": link, "archive": archive.removeprefix("/data/")})
    return runs


def search(folder: Path) -> None:
    folder.mkdir(parents=True, exist_ok=True)
    for group in GROUPS:
        target = candidates_file(folder, group)
        if target.exists():
            print(f"{group.name}: Kandidaten sind schon da ({target})")
            continue
        print(f"{group.name}: suche Kandidaten …")
        candidates = search_group(group, date.today()) if group.searches else failed_java_runs()
        # Erst fertig umbenennen: Nach einem Abbruch gilt eine halbe Suche sonst als vollständig
        partial = target.with_suffix(".part")
        partial.write_text(json.dumps(candidates, ensure_ascii=False, indent=1), encoding="utf-8")
        partial.replace(target)
        print(f"{group.name}: {len(candidates)} Kandidaten")


def candidates_file(folder: Path, group: Group) -> Path:
    return folder / f"{group.name}.json"


# --- GHALogs lesen, ohne das Archiv mit 142 GB zu laden ---


class RemoteFile(io.RawIOBase):
    """Datei im Netz, die nur die gelesenen Bereiche lädt."""

    def __init__(self, url: str) -> None:
        self.url = url
        self.position = 0
        with fetch(urllib.request.Request(url, method="HEAD")) as response:
            self.size = int(response.headers["Content-Length"])

    def readable(self) -> bool:
        return True

    def seekable(self) -> bool:
        return True

    def seek(self, offset: int, whence: int = io.SEEK_SET) -> int:
        self.position = offset + {io.SEEK_SET: 0, io.SEEK_CUR: self.position, io.SEEK_END: self.size}[whence]
        return self.position

    def tell(self) -> int:
        return self.position

    def readinto(self, buffer) -> int:
        end = min(self.position + len(buffer), self.size)
        if end <= self.position:
            return 0
        data = fetch_range(self.url, self.position, end)
        buffer[:len(data)] = data
        self.position = end
        return len(data)


def fetch(request: urllib.request.Request):
    for attempt in range(ATTEMPTS):
        try:
            return urllib.request.urlopen(request, timeout=60)
        except OSError as e:
            # 4xx außer „zu viele Anfragen“ ändert sich durch Warten nicht
            final = isinstance(e, urllib.error.HTTPError) and e.code < 500 and e.code != 429
            if final or attempt == ATTEMPTS - 1:
                raise
            time.sleep(5 * 2 ** attempt)


def fetch_range(url: str, start: int, end: int) -> bytes:
    """Die Bytes start bis end (ohne end); ein abgerissener Download wird wiederholt, nie übersprungen."""
    request = urllib.request.Request(url, headers={"Range": f"bytes={start}-{end - 1}"})
    for _ in range(ATTEMPTS):
        try:
            with fetch(request) as response:
                if response.status != 206:
                    raise OSError(f"Server liefert keine Teilbereiche: {url}")
                data = response.read()
            if len(data) == end - start:
                return data
        except (http.client.IncompleteRead, ConnectionError, TimeoutError):
            pass
    raise OSError(f"Download bricht immer wieder ab: {url}, Bytes {start} bis {end}")


def remote_lines(name: str):
    with gzip.open(io.BufferedReader(RemoteFile(GHALOGS + name), 8 << 20)) as lines:
        yield from lines


class RunLogs:
    """Archive einzelner Läufe aus GHALogs; geladene bleiben im Kandidaten-Ordner liegen."""

    def __init__(self, cache: Path) -> None:
        self.cache = cache
        self.archives = None

    def read(self, archive: str) -> str | None:
        """Log des ersten Jobs mit gescheitertem Maven-Build; None, wenn es keinen gibt."""
        cached = self.cache / hashlib.sha256(archive.encode()).hexdigest()
        if not cached.exists():
            self.cache.mkdir(parents=True, exist_ok=True)
            print(f"  lade {archive} …")
            partial = cached.with_suffix(".part")
            partial.write_bytes(self.load(archive))
            partial.replace(cached)
        data = cached.read_bytes()
        return failed_job(data) if data else None

    def load(self, archive: str) -> bytes:
        """Archiv des Laufs; leer, wenn es in GHALogs fehlt oder zu groß ist."""
        if self.archives is None:
            print("  lade das Inhaltsverzeichnis von GHALogs (100 MB) …")
            self.archives = zipfile.ZipFile(io.BufferedReader(RemoteFile(GHALOGS + "github_run_logs.zip"), 1 << 18))
        try:
            entry = self.archives.getinfo(archive)
        except KeyError:
            return b""
        return self.archives.read(entry) if entry.file_size <= MAX_ARCHIVE else b""


def failed_job(data: bytes) -> str | None:
    """Erster Job (nach seiner Nummer), dessen Log einen gescheiterten Maven-Build enthält."""
    try:
        with tarfile.open(fileobj=io.BytesIO(data)) as archive:
            # Ganz oben liegt je Job eine Datei „<Nummer>_<Name>.txt“, in Ordnern dasselbe noch einmal je Schritt
            jobs = {member.name: archive.extractfile(member).read().decode("utf-8", "replace")
                    for member in archive if member.isfile() and re.fullmatch(r"\d+_[^/]*\.txt", member.name)}
    except (tarfile.TarError, EOFError, OSError):
        return None
    for name in sorted(jobs, key=lambda n: (int(n.split("_")[0]), n)):
        if is_failed_maven_build(jobs[name]):
            return jobs[name]
    return None


# --- Brauchbare Logs erkennen ---


def squeeze(text: str) -> str:
    """Text ohne Farbcodes, Zitatzeichen und Leerraum: So stören auch umbrochene und zitierte Zeilen nicht."""
    text = re.sub(r"\x1b?\[[0-9;]*m", "", text)
    text = re.sub(r"^[ \t]*(?:>[ \t]?)+", "", text, flags=re.M)
    return re.sub(r"\s+", "", text)


def is_failed_maven_build(text: str) -> bool:
    squeezed = squeeze(text)
    return "[INFO]BUILDFAILURE" in squeezed and "[ERROR]" in squeezed


def issue_log(body: str) -> str | None:
    """Der erste Codeblock mit gescheitertem Maven-Build, ohne einen solchen Block der ganze Text des Issues."""
    body = body.replace("\r\n", "\n")
    block, fence = [], None
    for line in body.split("\n"):
        marker = re.match(r"[ \t]*(?:>[ \t]?)*(`{3,}|~{3,})", line)
        if fence is None:
            if marker:
                block, fence = [], marker[1]
        elif marker and marker[1].startswith(fence):
            fence = None
            text = "\n".join(block) + "\n"
            if is_failed_maven_build(text):
                return text
        else:
            block.append(line)
    return body if is_failed_maven_build(body) else None


def usable_issues(group: Group, candidates: list[dict]) -> list[dict]:
    """Kandidaten mit ihrem Log, ohne die, deren Issue nicht zur Gruppe passt."""
    usable = []
    for candidate in candidates:
        log = issue_log(candidate["body"])
        if log and re.search(group.issue_pattern, candidate["body"]) and re.search(group.log_pattern, squeeze(log)):
            usable.append({**candidate, "log": log})
    return usable


# --- Ziehen ---


def rank(*parts: str) -> str:
    """Zufälliger, aber fester Platz in der Reihenfolge; hängt weder von anderen Kandidaten noch von Python ab."""
    return hashlib.sha256("\n".join((SEED, *parts)).encode("utf-8")).hexdigest()


def shuffled(group: Group, candidates: list[dict], taken: set[str]) -> list[dict]:
    """Ein Kandidat je Projekt in zufälliger Reihenfolge; ein Projekt mit vielen Issues kommt nicht eher dran."""
    projects = defaultdict(list)
    for candidate in candidates:
        project = candidate["project"].lower()
        if project not in taken:
            projects[project].append(candidate)
    return [min(projects[project], key=lambda c: rank(group.name, c["link"]))
            for project in sorted(projects, key=lambda p: rank(group.name, p))]


def logs_in_order(group: Group, candidates: list[dict], taken: set[str], run_logs: RunLogs):
    """Alle Logs der Gruppe mit ihrer Nummer in der Ziehung; ein Lauf wird erst geladen, wenn er dran ist."""
    if group.searches:
        return enumerate(shuffled(group, usable_issues(group, candidates), taken), 1)
    # Erst der Download zeigt, ob Maven gescheitert ist: ein Versuch je Projekt
    order = shuffled(group, candidates, taken)
    logs = ({**candidate, "log": run_logs.read(candidate["archive"])} for candidate in order)
    return enumerate((candidate for candidate in logs if candidate["log"]), 1)


def without_repeated(drawn: list, rest, taken: set[str], repeated: set[str]) -> list:
    """Ersetzt Logs, die einen Fehler wiederholen, durch die nächsten der Reihenfolge; alle anderen behalten die Nummer."""
    kept = [(number, candidate) for number, candidate in drawn if candidate["link"] not in repeated]
    others = (candidate for _, candidate in rest if candidate["link"] not in repeated)
    fresh = ((number, candidate) for number, candidate in enumerate(others, len(drawn) + 1)
             if candidate["project"].lower() not in taken)
    return kept + list(islice(fresh, len(drawn) - len(kept)))


def draw(folder: Path, target: Path) -> None:
    if target.exists():
        sys.exit(f"{target} gibt es schon. Labels darin gingen verloren, deshalb bitte einen neuen Ordner nennen.")
    missing = [group.name for group in GROUPS if not candidates_file(folder, group).exists()]
    if missing:
        sys.exit(f"Kandidaten fehlen für {', '.join(missing)}: erst „search {folder}“ aufrufen.")
    taken = {project.lower() for project in entries(EXCLUDED)}
    repeated = entries(REPEATED)
    run_logs = RunLogs(folder / "ghalogs")
    drawn, rest = {}, {}
    # Alle Logs erst ziehen, dann schreiben: Nach einem Abbruch bleibt keine halbe Auswahl liegen
    for group in GROUPS:
        candidates = json.loads(candidates_file(folder, group).read_text(encoding="utf-8"))
        rest[group.name] = logs_in_order(group, candidates, taken, run_logs)
        drawn[group.name] = list(islice(rest[group.name], group.size))
        taken.update(candidate["project"].lower() for _, candidate in drawn[group.name])
        count = len(drawn[group.name])
        short = f", geplant waren {group.size}" if group.size and count < group.size else ""
        print(f"{group.name}: {count} Logs aus {len(candidates)} Kandidaten{short}")
    # Erst nach allen Gruppen: Ein Nachrücker darf kein Projekt nehmen, das eine spätere Gruppe gezogen hat
    sources = []
    for name in drawn:
        final = without_repeated(drawn[name], rest[name], taken, repeated)
        taken.update(candidate["project"].lower() for _, candidate in final)
        sources += [(name, f"{name}-{number:02}.log", candidate) for number, candidate in final]
    for group, file, candidate in sources:
        (target / group).mkdir(parents=True, exist_ok=True)
        (target / group / file).write_text(candidate["log"], encoding="utf-8", errors="replace", newline="")
    with (target / "sources.csv").open("w", encoding="utf-8", newline="") as out:
        rows = csv.writer(out, lineterminator="\n")
        rows.writerow(("group", "file", "link"))
        rows.writerows((group, file, candidate["link"]) for group, file, candidate in sources)


def entries(file: Path) -> set[str]:
    """Einträge einer Liste, ohne Kommentare und leere Zeilen."""
    lines = (line.strip() for line in file.read_text(encoding="utf-8").splitlines())
    return {line for line in lines if line and not line.startswith("#")}


# --- Denselben Fehler in mehreren Logs finden ---

# Meldungen, die in vielen Logs stehen und nichts über den Fehler sagen
GENERAL = re.compile(
    r"COMPILATION ERROR|To see the full stack trace|Re-run Maven|For more information about the errors"
    r"|After correcting the problems|mvn <|(?:-> )?\[Help|(?:Please )?[Rr]efer to|Failures:|Errors:|Tests run:"
    r"|Tests in error|at |-+$|.*(?:There are test failures|There was an error in the forked|Compilation failure:?$)")
MIN_MESSAGE = 25


def messages(log: str) -> set[str]:
    """Fehlermeldungen ohne das, was sich zwischen Projekten unterscheidet: Projektname, Pfade und Zahlen."""
    found = set()
    for line in re.sub(r"\x1b?\[[0-9;]*m", "", log).splitlines():
        match = re.search(r"\[(?:ERROR|FATAL)\]:?\s+(.*)", line) or re.search(r"([\w.$]+(?:Exception|Error): .*)", line)
        if match:
            text = re.sub(r"on project \S+|\S*[\\/]\S*|\d+", "", match[1])
            text = " ".join(text.split())
            if len(text) >= MIN_MESSAGE and not GENERAL.match(text):
                found.add(text)
    return found


def similar(folder: Path) -> None:
    files = defaultdict(list)
    for file in sorted(folder.rglob("*.log")):
        for message in messages(file.read_text(encoding="utf-8", errors="replace")):
            files[message].append(file.stem)
    shared = defaultdict(list)
    for message, names in files.items():
        if len(names) > 1:
            shared[tuple(names)].append(message)
    for names, texts in sorted(shared.items(), key=lambda entry: (-len(entry[0]), entry[0])):
        print(f"{', '.join(names)}: {min(texts)[:200]}")
    print(f"{len(shared)} Gruppen mit gemeinsamen Meldungen")


def main() -> None:
    parser = argparse.ArgumentParser(description="Zieht Logs gescheiterter Maven-Builds für die Messung des Katalogs.")
    commands = parser.add_subparsers(dest="command", required=True)
    search_parser = commands.add_parser("search", help="Kandidaten suchen und speichern")
    search_parser.add_argument("candidates", type=Path)
    draw_parser = commands.add_parser("draw", help="aus den gespeicherten Kandidaten ziehen")
    draw_parser.add_argument("candidates", type=Path)
    draw_parser.add_argument("logs", type=Path)
    similar_parser = commands.add_parser("similar", help="Logs nennen, die denselben Fehler zeigen können")
    similar_parser.add_argument("logs", type=Path)
    args = parser.parse_args()
    if args.command == "search":
        search(args.candidates)
    elif args.command == "draw":
        draw(args.candidates, args.logs)
    else:
        similar(args.logs)


if __name__ == "__main__":
    main()
