#!/usr/bin/env python3
"""Nimmt die Terminal-Läufe für das Demo-Video auf: rot, Fix, grün.

Kopiert docs/marketplace/demo an einen neuen Ort, baut einmal grün (Vergleichslauf), trägt dann in
gateway eine zu alte Jackson-Version ein und zeichnet drei Befehle in einem Pseudoterminal auf.
Gespeichert werden Ausgabe und Zeitpunkte unverändert, je Sprache eine Datei in recordings/.

Aufruf: python3 -I tools/video/record.py <maven-detective-cli.jar> <Version der Extension> <neuer Projektordner>
"""

import fcntl
import json
import os
import pty
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import termios
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
DEMO = HERE.parent.parent / "docs" / "marketplace" / "demo"
COLUMNS, ROWS = 100, 40

JACKSON = "com.fasterxml.jackson.core:jackson-databind"
OLD, NEW = "2.15.4", "2.18.2"
ARTIFACT = "            <artifactId>jackson-databind</artifactId>\n"
VERSION = f"            <version>{OLD}</version>\n"

EXTENSIONS = """<extensions>
  <extension>
    <groupId>io.github.bitshiftdev.mavendetective</groupId>
    <artifactId>maven-detective-extension</artifactId>
    <version>{}</version>
  </extension>
</extensions>
"""


def create_project(target, extension_version):
    """Das Demo-Projekt ohne das Profil und die Kommentare, die nur den Marketplace-Bildern dienen."""
    shutil.copytree(DEMO, target, ignore=shutil.ignore_patterns("target", ".run", "README.md"))
    gateway = target / "gateway" / "pom.xml"
    text = gateway.read_text(encoding="utf-8")
    text = re.sub(r"\n\s*<!--.*?-->", "", text, flags=re.S)
    text = re.sub(r"\n\s*<profiles>.*</profiles>", "", text, flags=re.S)
    if text.count(VERSION) != 1:
        sys.exit(f"Erwartet genau einmal {OLD} in {gateway}")
    gateway.write_text(text.replace(VERSION, ""), encoding="utf-8")
    (target / ".mvn").mkdir()
    (target / ".mvn" / "extensions.xml").write_text(EXTENSIONS.format(extension_version), encoding="utf-8")
    return gateway


def record(command, cwd, env):
    """Führt den Befehl in einem Pseudoterminal aus und merkt sich, wann welche Ausgabe kam."""
    pid, fd = pty.fork()
    if pid == 0:
        os.chdir(cwd)
        os.execvpe(command[0], command, env)
    fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack("HHHH", ROWS, COLUMNS, 0, 0))
    start = time.monotonic()
    chunks = []
    while True:
        try:
            data = os.read(fd, 65536)
        except OSError:  # Linux meldet das Ende der Gegenseite als EIO
            break
        if not data:
            break
        chunks.append((round(time.monotonic() - start, 3), data))
    _, status = os.waitpid(pid, 0)
    return chunks, os.waitstatus_to_exitcode(status)


def to_lines(chunks):
    """Zeilen mit dem Zeitpunkt, an dem sie vollständig waren. Farben bleiben als ANSI-Folgen stehen."""
    lines, rest = [], b""
    for at, data in chunks:
        *complete, rest = (rest + data).split(b"\n")
        lines += [[at, line.decode("utf-8").rstrip("\r")] for line in complete]
    if rest.strip():
        lines.append([chunks[-1][0], rest.decode("utf-8")])
    return lines


def run_language(language, project, gateway, cli, snapshots, env):
    env = dict(env, MAVEN_DETECTIVE_LANGUAGE=language, MAVEN_DETECTIVE_HOME=snapshots)
    poms = {pom: pom.read_text(encoding="utf-8") for pom in project.rglob("pom.xml")}
    quiet = {"cwd": project, "env": env, "stdout": subprocess.DEVNULL, "check": True}
    subprocess.run(["mvn", "-B", "verify"], **quiet)
    gateway.write_text(poms[gateway].replace(ARTIFACT, ARTIFACT + VERSION), encoding="utf-8")
    # Lädt die alte Version schon vorher, damit in der Aufnahme keine Downloads stehen
    subprocess.run(["mvn", "-B", "verify"], **dict(quiet, check=False))

    upgrade = ["java", "-jar", cli.name, "upgrade", f"{JACKSON}:{NEW}", "--apply"]
    steps = [("red", ["mvn", "verify"], 1), ("fix", upgrade, 0), ("green", ["mvn", "verify"], 0)]
    result = {}
    for name, command, expected in steps:
        chunks, code = record(command, project, env)
        if code != expected:
            sys.exit(f"{language}/{name}: Exit-Code {code} statt {expected}\n" + b"".join(d for _, d in chunks).decode())
        result[name] = {"command": " ".join(command), "lines": to_lines(chunks)}
    for pom, text in poms.items():
        pom.write_text(text, encoding="utf-8")
    return result


def main():
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    cli, extension_version, project = Path(sys.argv[1]).resolve(), sys.argv[2], Path(sys.argv[3]).resolve()
    if project.exists():
        sys.exit(f"{project} gibt es schon")
    gateway = create_project(project, extension_version)
    shutil.copy(cli, project / "maven-detective-cli.jar")
    env = dict(os.environ, TERM="xterm-256color")
    for language in ("de", "en"):
        with tempfile.TemporaryDirectory() as snapshots:
            recording = run_language(language, project, gateway, project / "maven-detective-cli.jar", snapshots, env)
        target = HERE / "recordings" / f"{language}.json"
        target.write_text(json.dumps(recording, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
        print(target)


if __name__ == "__main__":
    main()
