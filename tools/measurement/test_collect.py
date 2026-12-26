"""Tests für collect.py, ohne Netz. Aufruf: python3 tools/measurement/test_collect.py"""

import collections
import contextlib
import functools
import http.server
import io
import json
import random
import sys
import tarfile
import tempfile
import threading
import unittest
import zipfile
from datetime import date
from pathlib import Path
from unittest import mock

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
import collect  # noqa: E402

FAILURE = "[INFO] BUILD FAILURE\n[ERROR] Failed to execute goal {} on project app: kaputt\n"
COMPILER = FAILURE.format("org.apache.maven.plugins:maven-compiler-plugin:3.11.0:compile (default-compile)")
DEPLOY = FAILURE.format("org.apache.maven.plugins:maven-deploy-plugin:3.1.1:deploy (default-deploy)")
WINDOWS = COMPILER + "[ERROR] C:\\Users\\dev\\app\\src\\App.java:[1,1] ';' expected\n"


def issue(project, number, body):
    return {"project": project, "link": f"https://github.com/{project}/issues/{number}", "body": body}


def tar_gz(files):
    data = io.BytesIO()
    with tarfile.open(fileobj=data, mode="w:gz") as archive:
        for name, text in files.items():
            content = text.encode()
            info = tarfile.TarInfo(name)
            info.size = len(content)
            archive.addfile(info, io.BytesIO(content))
    return data.getvalue()


def quiet(function, *args):
    with contextlib.redirect_stdout(io.StringIO()):
        return function(*args)


class LogTest(unittest.TestCase):

    def test_code_block_wins_over_prose(self):
        body = "Hilfe!\r\n```\r\nmvn -v\r\n```\r\n```text\r\n" + COMPILER.replace("\n", "\r\n") + "```\r\nDanke"
        self.assertEqual(COMPILER, collect.issue_log(body))

    def test_without_matching_block_the_whole_body_counts(self):
        body = "```\nmvn verify\n```\n" + COMPILER
        self.assertEqual(body, collect.issue_log(body))

    def test_wrapped_quoted_and_coloured_lines_are_recognised(self):
        self.assertTrue(collect.is_failed_maven_build("> [INFO] BUILD FAIL\n> URE\n> [ERROR] kaputt"))
        self.assertTrue(collect.is_failed_maven_build(
            "[\x1b[1;34mINFO\x1b[m] \x1b[1;31mBUILD FAILURE\x1b[m\n[\x1b[1;31mERROR\x1b[m] kaputt"))

    def test_other_builds_are_not_usable(self):
        self.assertIsNone(collect.issue_log("BUILD FAILED\nFAILURE: Build failed with an exception."))
        self.assertIsNone(collect.issue_log("[INFO] BUILD SUCCESS\n[ERROR] nur eine Meldung"))
        self.assertIsNone(collect.issue_log("[INFO] BUILD FAILURE"))

    def test_first_failed_job_by_number(self):
        data = tar_gz({"10_b.txt": COMPILER + "zehn", "2_a.txt": COMPILER + "zwei", "1_ok.txt": "[INFO] BUILD SUCCESS",
                       "a/1_Schritt.txt": COMPILER + "Schritt"})
        self.assertEqual(COMPILER + "zwei", collect.failed_job(data))
        self.assertIsNone(collect.failed_job(tar_gz({"1_ok.txt": "[INFO] BUILD SUCCESS"})))


class GroupTest(unittest.TestCase):

    def usable(self, name, *bodies):
        group = next(g for g in collect.GROUPS if g.name == name)
        return [c["body"] for c in collect.usable_issues(group, [issue("a/b", i, b) for i, b in enumerate(bodies)])]

    def test_windows_needs_a_windows_path(self):
        self.assertEqual([WINDOWS], self.usable("windows", WINDOWS, COMPILER + "/home/dev/Users"))

    def test_release_needs_a_release_plugin_as_the_failed_goal(self):
        skipped = "[INFO] maven-deploy-plugin:3.1.1:deploy\n" + COMPILER
        wrapped = DEPLOY.replace("maven-deploy", "maven-de\nploy")
        self.assertEqual([DEPLOY, wrapped], self.usable("release", DEPLOY, skipped, wrapped))

    def test_disk_full_needs_the_message_in_the_log(self):
        full = COMPILER + "No space left on device"
        self.assertEqual([full], self.usable("disk-full", full, f"No space left on device?\n```\n{COMPILER}```"))


class SimilarTest(unittest.TestCase):

    def test_same_message_is_found_despite_other_project_path_and_version(self):
        message = "[ERROR] Failed to execute goal a:check:{} on project {}: {}App.java: Name 'Percent' is wrong\n"
        logs = {"a-01": message.format("3.1", "one", "C:\\one\\"), "a-02": message.format("3.2", "two", "/home/two/"),
                "a-03": COMPILER + "[ERROR] There are test failures in this module\n", "a-04": COMPILER.replace("app", "b")}
        with tempfile.TemporaryDirectory() as folder:
            for name, text in logs.items():
                (Path(folder) / f"{name}.log").write_text(text, encoding="utf-8")
            with contextlib.redirect_stdout(io.StringIO()) as out:
                collect.similar(Path(folder))
        lines = out.getvalue().splitlines()
        self.assertEqual(["a-01, a-02", "a-03, a-04"], [line.split(":")[0] for line in lines[:-1]])
        self.assertIn("Name 'Percent' is wrong", lines[0])


class SearchTest(unittest.TestCase):

    def test_period_is_split_until_the_search_returns_everything(self):
        # Fünf Treffer je Tag, zusammen weit mehr, als eine Anfrage herausgibt
        first, last = date(2020, 1, 1), date(2021, 12, 31)

        def page(query, number):
            start, end = (date.fromisoformat(d) for d in query.rsplit("created:", 1)[1].split(".."))
            numbers = range(start.toordinal() * 5, (end.toordinal() + 1) * 5)
            part = numbers[(number - 1) * collect.PAGE_SIZE:number * collect.PAGE_SIZE]
            return {"total_count": len(numbers), "items": [
                {"repository_url": "https://api.github.com/repos/a/b", "html_url": str(n), "body": None} for n in part]}

        with mock.patch.object(collect, "search_page", page):
            found = quiet(collect.search_issues, '"x"', first, last)
        self.assertEqual([str(n) for n in range(first.toordinal() * 5, (last.toordinal() + 1) * 5)],
                         [c["link"] for c in found])


class DrawTest(unittest.TestCase):

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        excluded = self.folder / "excluded.txt"
        excluded.write_text("# Kommentar\n\nknown/project\n", encoding="utf-8")
        self.repeated = self.folder / "repeated.txt"
        self.repeated.write_text("", encoding="utf-8")
        for name, value in (("EXCLUDED", excluded), ("REPEATED", self.repeated), ("fetch", self.no_network)):
            patch = mock.patch.object(collect, name, value)
            patch.start()
            self.addCleanup(patch.stop)
        # 90 Projekte mit je drei Issues; vier weitere Projekte gibt es in allen Issue-Gruppen
        shared = [issue(f"shared/p{n}", 1, WINDOWS + DEPLOY + "No space left on device") for n in range(4)]
        excluded_issue = issue("Known/Project", 1, WINDOWS + DEPLOY + "No space left on device")
        self.candidates = {
            "windows": [issue(f"win/p{n}", i, WINDOWS + f"{n}-{i}") for n in range(90) for i in range(3)]
            + shared + [excluded_issue],
            "release": [issue(f"rel/p{n}", 1, DEPLOY + str(n)) for n in range(20)] + shared + [excluded_issue],
            "mixed": [{"project": f"mix/p{n}", "link": f"run/{n}/{i}", "archive": f"logs/{n}/{i}.tar.gz"}
                      for n in range(70) for i in range(2)],
            "disk-full": shared + [excluded_issue],
        }

        # Jedes dritte Projekt hat keinen gescheiterten Maven-Build; geladene Archive liegen im Zwischenspeicher
        def archive(run_logs, name):
            project = int(name.split("/")[1])
            return tar_gz({"1_build.txt": COMPILER + name if project % 3 else "npm ERR!"})

        patch = mock.patch.object(collect.RunLogs, "load", archive)
        patch.start()
        self.addCleanup(patch.stop)

    def no_network(self, request):
        self.fail(f"Zugriff aufs Netz: {request.full_url}")

    def draw(self, run, candidates):
        folder = self.folder / f"candidates-{run}"
        folder.mkdir()
        for name, entries in candidates.items():
            (folder / f"{name}.json").write_text(json.dumps(entries), encoding="utf-8")
        target = self.folder / f"logs-{run}"
        quiet(collect.draw, folder, target)
        return {str(p.relative_to(target)): p.read_bytes() for p in target.rglob("*") if p.is_file()}

    def test_same_candidates_give_the_same_selection(self):
        mixed_up = {name: random.sample(entries, len(entries)) for name, entries in self.candidates.items()}
        self.assertEqual(self.draw(1, self.candidates), self.draw(2, mixed_up))

    def test_sizes_and_at_most_one_log_per_project(self):
        files = self.draw(1, self.candidates)
        rows = files["sources.csv"].decode().splitlines()
        self.assertEqual("group,file,link", rows[0])
        self.assertEqual(len(files) - 1, len(rows) - 1)
        count = {g.name: sum(r.startswith(g.name + ",") for r in rows) for g in collect.GROUPS}
        self.assertEqual((60, 40), (count["windows"], count["mixed"]))
        projects = [r.split(",")[2].removeprefix("https://github.com/").rsplit("/", 2)[0] for r in rows[1:]
                    if not r.startswith("mixed,")]
        projects += [r.split("/")[1] for r in rows if r.startswith("mixed,")]
        self.assertEqual(len(projects), len(set(projects)))
        self.assertNotIn("known/project", [p.lower() for p in projects])

    def links(self, files):
        rows = [row.split(",") for row in files["sources.csv"].decode().splitlines()[1:]]
        return {file.removesuffix(".log"): link for _, file, link in rows}

    def test_repeated_failures_are_replaced_and_the_others_keep_their_number(self):
        before = self.links(self.draw(1, self.candidates))
        removed = {"windows-02", "windows-60", "mixed-05"}
        self.repeated.write_text("# Kommentar\n" + "\n".join(before[name] for name in removed), encoding="utf-8")
        after = self.links(self.draw(2, self.candidates))
        self.assertEqual({n: link for n, link in before.items() if n not in removed},
                         {n: link for n, link in after.items() if n in before})
        self.assertEqual({"windows": 2, "mixed": 1}, collections.Counter(n.split("-")[0] for n in after.keys() - before))
        self.assertEqual(len(after), len(set(after.values())))

    def test_replacement_repeats_nothing_and_takes_no_project_of_another_group(self):
        drawn = [(1, issue("a/first", 1, "")), (2, issue("a/copy", 1, ""))]
        rest = iter([(3, issue("a/copy2", 1, "")), (4, issue("B/Other-Group", 1, "")), (5, issue("a/next", 1, "")),
                     (6, issue("a/late", 1, ""))])
        repeated = {drawn[1][1]["link"], "https://github.com/a/copy2/issues/1"}
        final = collect.without_repeated(drawn, rest, {"a/first", "a/copy", "b/other-group"}, repeated)
        self.assertEqual([(1, "a/first"), (4, "a/next")], [(number, c["project"]) for number, c in final])

    def test_existing_logs_are_never_overwritten(self):
        self.draw(1, self.candidates)
        with self.assertRaises(SystemExit):
            quiet(collect.draw, self.folder / "candidates-1", self.folder / "logs-1")


class RangeHandler(http.server.SimpleHTTPRequestHandler):
    """Dateiserver, der Teilbereiche kennt und jeden zweiten Download zu früh beendet."""

    requests = 0

    def do_GET(self):
        data = Path(self.translate_path(self.path)).read_bytes()
        start, end = (int(n) for n in self.headers["Range"].removeprefix("bytes=").split("-"))
        part = data[start:end + 1]
        RangeHandler.requests += 1
        self.send_response(206)
        self.send_header("Content-Length", str(len(part)))
        self.end_headers()
        self.wfile.write(part[:len(part) // 2] if RangeHandler.requests % 2 else part)

    def log_message(self, *args):
        pass


class RemoteFileTest(unittest.TestCase):

    def test_reads_single_entries_and_survives_broken_downloads(self):
        with tempfile.TemporaryDirectory() as folder:
            noise = random.Random(1).randbytes(300_000)
            with zipfile.ZipFile(Path(folder) / "logs.zip", "w") as archive:
                archive.writestr("other", noise)
                archive.writestr("wanted", "gesucht")
            handler = functools.partial(RangeHandler, directory=folder)
            server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler)
            threading.Thread(target=server.serve_forever, daemon=True).start()
            try:
                url = f"http://127.0.0.1:{server.server_port}/logs.zip"
                with zipfile.ZipFile(io.BufferedReader(collect.RemoteFile(url), 1 << 16)) as remote:
                    self.assertEqual(b"gesucht", remote.read("wanted"))
                    self.assertEqual(noise, remote.read("other"))
            finally:
                server.shutdown()
                server.server_close()


if __name__ == "__main__":
    unittest.main()
