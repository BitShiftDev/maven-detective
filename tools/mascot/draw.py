"""Zeichnet Pom, das Maskottchen von Maven Detective, als Pixel-SVGs.

Pom entsteht aus Bauteilen: Textrastern mit einem Zeichen je Pixel und Flächen mit Licht von
links oben. Das Skript setzt daraus jede Pose zusammen, legt die Kontur darum und schreibt:

- `intellij-plugin/src/main/resources/mascot/pom-<pose>.svg`: eine Pose
- `intellij-plugin/src/main/resources/mascot/pom-gross-<pose>.svg`: dieselben Posen in der großen Fassung
- `docs/mascot/sheet.svg` und `sheet-large.svg`: alle Posen auf dunklem und hellem Grund

Die IDE zeigt ein Icon in der Größe, die im SVG steht; deshalb tragen die Dateien die Größe, in der Pom
erscheint. Schleifen wie bei Myko gibt es nicht: Die IDE spielt CSS-Animationen in SVGs nicht ab.

Gleiche Familie wie Myko, das Maskottchen von Mycel: dieselben Posen, Kontur und Augenfarbe.

Aufruf: python3 -I tools/mascot/draw.py
"""

from dataclasses import dataclass
from itertools import groupby
from math import cos, sin
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / 'intellij-plugin' / 'src' / 'main' / 'resources' / 'mascot'
DOCS = ROOT / 'docs' / 'mascot'

# Zeichen → Farbe.
COLORS = {
    'F': '#e8954a',  # Fell
    'f': '#f7bd84',  # Lichtkante
    'G': '#b9682d',  # Fell im Schatten
    'C': '#f1e9d2',  # Cremeweiß: Schnauze, Brust, Pfoten
    'c': '#d6caa8',  # Creme im Schatten
    'V': '#7c8bfb',  # Hut, Blauviolett aus dem Plugin-Icon
    'v': '#a9b4ff',  # Lichtkante am Hut
    'U': '#5a5fc9',  # Hut im Schatten, Fassung der Lupe
    'R': '#e66d17',  # Hutband
    'S': '#94744a',  # Hutband im Schatten
    'I': '#c97a1e',  # Griff der Lupe
    'L': '#dcebff',  # Glas der Lupe
    'W': '#ffffff',  # Glanz
    'K': '#ff5c45',  # Zunge
    'P': '#e79a7e',  # Wangen, Ohren innen
    'E': '#14261e',  # Augen, Nase
    'H': '#a8946a',  # „z“ und Denkpunkte, auf hellem und dunklem Grund sichtbar
    'O': '#2b2418',  # Kontur
}

# Fäden, „z“ und Denkpunkte bekommen keine Kontur, sonst verschmelzen sie zu einem Fleck.
NO_OUTLINE = 'H'

# Maße mit Kontur. Über der Figur bleibt Platz für „z“, Denkpunkte und Hüpfer.
WIDTH, HEIGHT, LEFT = 24, 23, 0
LARGE_WIDTH, LARGE_HEIGHT, LARGE_TOP = 48, 51, 6


class Canvas:
    """Pixel nach Koordinate; was außerhalb liegt, fällt beim Zuschneiden weg."""

    def __init__(self) -> None:
        self.pixels: dict[tuple[int, int], str] = {}

    def raster(self, x: int, y: int, rows: list[str], edge: bool = False) -> None:
        """Stempelt ein Textraster; `edge` zieht eine Kontur, wo es auf der Figur liegt."""
        new = {(x + dx, y + dy): ch for dy, row in enumerate(rows) for dx, ch in enumerate(row) if ch != '.'}
        if edge:
            self._edge(set(new))
        self.pixels.update(new)

    def _edge(self, mask: set[tuple[int, int]]) -> None:
        for x, y in mask:
            for q in neighbours(x, y):
                if q not in mask and q in self.pixels:
                    self.pixels[q] = 'O'

    def shape(self, mask, color, light=None, shade=None, edge=False, depth=2) -> None:
        """Fläche mit Lichtkante links oben und Schattenseite rechts unten (`depth` Pixel breit)."""
        if edge:
            self._edge(mask)
        middle = sum(x + y for x, y in mask) / len(mask) - 2
        for x, y in mask:
            ch = color(x, y) if callable(color) else color
            if shade and ((x + depth, y) not in mask or (x, y + 1) not in mask or (x + 1, y + 1) not in mask):
                ch = shade
            elif light and (x - 1, y - 1) in mask and (x - 2, y - 2) not in mask and x + y < middle:
                ch = light
            self.pixels[(x, y)] = ch


def neighbours(x: int, y: int) -> tuple[tuple[int, int], ...]:
    return (x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)


def ellipse(cx, cy, rx, ry):
    return {
        (x, y)
        for x in range(int(cx - rx) - 1, int(cx + rx) + 2)
        for y in range(int(cy - ry) - 1, int(cy + ry) + 2)
        if ((x - cx) / rx) ** 2 + ((y - cy) / ry) ** 2 <= 1
    }


def spans(y, rows):
    """Fläche aus Zeilen ab `y`, je Zeile erstes und letztes x."""
    return {(x, y + i) for i, (first, last) in enumerate(rows) for x in range(first, last + 1)}


def mirror(mask):
    """Spiegelt an der Mitte der großen Fassung."""
    return {(45 - x, y) for x, y in mask}


# --- Kleine Fassung ------------------------------------------------------------------------

BODY = [
    '..................',
    '.F..............F.',
    '.FF............FG.',
    '.FPF..........FPG.',
    '.FPFFFFFFFFFFFFPG.',
    '..FFFFFFFFFFFFFG..',
    '.fFFFFFFFFFFFFFFG.',
    'fFFFFFFFFFFFFFFFFG',
    '.FFFFFFFFFFFFFFFG.',
    'FFFFFFFFFFFFFFFFGG',
    '.FFFFFFFFFFFFFFGG.',
    '..GFFFFFFFFFFFGG..',
    '...OOOOOOOOOOOO...',
    '..FFCCCCCCCCCCFG..',
    '..FFFCCCCCCCCFFG..',
    '...FFFCCCCCCFFG...',
]
HAT = ['..vV..VU..', '.vVVVVVVU.', '.RRRRRRRS.', 'vVVVVVVVVU']
TAIL = ['..FF', '.FFF', 'FFFG', 'FFFG', 'FFG.', 'FG..']
PAW = ['CCCc', 'CCCc']
MUZZLE = ['..CCCC..', '.CCCCCC.', 'CCCCCCCC', '.cccccc.']
MAGNIFIER = ['.UUU.', 'ULWLU', 'UWLLU', 'ULLLU', '.UUU.']


def draw_small(c: Canvas, face: str, stance: str, lift: int) -> None:
    y = 3 - lift
    c.raster(18, y + 9, TAIL)
    for x in (3, 12):
        c.raster(x + 1, y + 16, ['FFG'] * lift)
        c.raster(x, y + 16 + lift, PAW)
    c.raster(1, y, BODY, edge=True)
    c.raster(5, y, HAT, edge=True)
    look = 1 if face == 'schaut' else 0
    up = 1 if face == 'denkt' else 0
    x = 1 + look
    c.raster(x + 5, y + 8 - up, MUZZLE)
    for eye in (x + 4, x + 13):
        if face in ('blinzelt', 'schlaeft'):
            c.raster(eye - 1, y + 7, ['EEE'])
        elif face == 'staunt':
            c.raster(eye - (eye > 9), y + 6, ['EE'] * 3)
        else:
            c.raster(eye, y + 6 - up, ['E', 'E'])
    c.raster(x + 2, y + 9, ['PP'])
    c.raster(x + 14, y + 9, ['PP'])
    c.raster(x + 8, y + 8 - up, ['EE', 'EE'])
    if face == 'freude':
        c.raster(x + 7, y + 10, ['EKKE'])
    elif face == 'staunt':
        c.raster(x + 8, y + 11, ['EE'])
    elif face == 'traurig':
        c.raster(x + 7, y + 10, ['.EE.', 'E..E'])
    if stance.startswith('winkt'):
        arm = y + (6 if stance == 'winkt' else 8)
        c.raster(18, arm + 6, ['I'])
        c.raster(17, arm + 7, ['FF', 'FG'], edge=True)
        c.raster(17, arm, MAGNIFIER, edge=True)
        c.raster(18, arm + 5, ['I'])


# --- Große Fassung -------------------------------------------------------------------------


def draw_large(c: Canvas, face: str, stance: str, lift: int) -> None:
    lift *= 2
    tail = ellipse(39, 31 - lift, 4.6, 5.4) | ellipse(36, 35 - lift, 4, 4)
    tail |= spans(24 - lift, [(40, 41), (39, 42)]) | spans(29 - lift, [(43, 45), (43, 44)])
    c.shape(tail, 'F', 'f', 'G')
    for x in (14, 26):
        c.shape(spans(37 - lift, [(x, x + 5)] * (7 + lift)), 'F', None, 'G', edge=True)
        c.shape(spans(41, [(x, x + 5), (x - 1, x + 6), (x, x + 5)]), 'C', None, 'c', edge=True, depth=1)
    c.shape(ellipse(22.5, 34 - lift, 12.5, 7), 'F', 'f', 'G', edge=True)
    draw_ears(c, lift)
    c.shape(fur(lift), 'F', 'f', 'G', edge=True)
    cheek = spans(25 - lift, [(12, 16), (11, 17), (12, 18), (13, 19), (15, 19)])
    c.shape(cheek, 'C')
    c.shape(mirror(cheek), 'C')
    c.shape(spans(34 - lift, [(13, 32), (14, 31), (16, 29), (18, 27), (20, 25), (22, 23)]), 'C', None, 'c')
    c.shape(ellipse(22.5, 26.5 - lift, 7, 5), 'C')
    c.raster(17, 31 - lift, ['c' * 12])
    draw_face(c, face, lift)
    draw_hat(c, 2 - lift)
    magnifier = {'winkt': (41, 21), 'winkt-unten': (41, 26), 'denkt': (39, 28)}.get(stance)
    if magnifier:
        draw_magnifier(c, *magnifier)


def draw_ears(c: Canvas, lift: int) -> None:
    ear = spans(3 - lift, [(7, 7), (6, 8), (6, 9), (6, 10), (6, 11), (6, 12), (6, 13), (6, 13), (6, 14), (7, 14), (7, 14)])
    inside = spans(6 - lift, [(8, 8), (8, 9), (8, 10), (8, 10), (8, 11), (9, 11)])
    for outer, inner in ((ear, inside), (mirror(ear), mirror(inside))):
        c.shape(outer, 'F', 'f', 'G')
        c.shape(inner, 'P')


def fur(lift: int):
    """Kopf als Scheibe, an deren Rand kleiner werdende Tupfen zu Zotteln auslaufen."""
    head = ellipse(22.5, 22 - lift, 15.4, 11.4)
    for angle in (-0.35, -0.02, 0.3, 0.62, 0.95, 1.28):
        for side in (1, -1):
            for step in range(3):
                size = 2.6 - step * 0.9
                x = 22.5 + side * (14.4 + step * 1.5) * cos(angle)
                y = 22 - lift + (11 + step * 1.3) * sin(angle)
                head |= ellipse(x, y, size, size)
    return head


def draw_face(c: Canvas, face: str, lift: int) -> None:
    y = (17 if face == 'denkt' else 18) - lift
    look = 2 if face == 'schaut' else 0
    if face in ('blinzelt', 'schlaeft'):
        c.raster(13, y + 3, ['EEEE'])
        c.raster(28, y + 3, ['EEEE'])
    elif face == 'staunt':
        c.raster(13, y, ['WEE', 'EEE', 'EEE', 'EEE'])
        c.raster(30, y, ['WEE', 'EEE', 'EEE', 'EEE'])
    else:
        c.raster(14 + look, y, ['WE', 'EE', 'EE', 'EE'])
        c.raster(30 + look, y, ['WE', 'EE', 'EE', 'EE'])
    c.raster(10, y + 6, ['PP'])
    c.raster(34, y + 6, ['PP'])
    c.raster(20 + look // 2, 23 - lift, ['.EEEE.', '.EEEE.', '..EE..'])
    if face == 'freude':
        c.raster(18, 26 - lift, ['....EE....', '.E..EE..E.', '..EE..EE..', '...KKKK...', '....KK....'])
    elif face == 'staunt':
        c.raster(21, 27 - lift, ['.EE.', 'EEEE', '.EE.'])
    elif face == 'traurig':
        c.raster(18, 26 - lift, ['....EE....', '...EEEE...', '..E....E..'])
        c.raster(12, y - 2, ['...EE', '.EE..'])
        c.raster(29, y - 2, ['EE...', '..EE.'])
    else:
        c.raster(20 + look // 2, 26 - lift, ['..EE..', 'EE..EE'])


def draw_hat(c: Canvas, y: int) -> None:
    """Hut aus dem Plugin-Icon: Kniff in der Krone, oranges Band."""
    crown = spans(y, [(17, 28), (15, 30), (14, 30), (14, 31), (13, 32), (13, 32), (13, 32), (13, 32)])
    crown -= spans(y, [(21, 24), (23, 22)])
    c.shape(crown, 'V', 'v', 'U', edge=True)
    c.raster(13, y + 6, ['R' * 17 + 'SSS'] * 2)
    c.shape(spans(y + 8, [(11, 34), (10, 35), (12, 33)]), 'V', edge=True)
    c.raster(12, y + 10, ['U' * 22])
    c.raster(12, y + 8, ['v' * 9])


def draw_magnifier(c: Canvas, x: int, y: int) -> None:
    c.shape(ellipse(x - 5, y + 11, 3.4, 3), 'F', 'f', 'G', edge=True)
    c.raster(x - 4, y + 4, ['..II', '..II', '.II.', '.II.', 'II..', 'II..'])
    c.shape(ellipse(x, y, 4.3, 4.3), 'U', edge=True)
    c.shape(ellipse(x, y, 2.9, 2.9), 'L')
    c.raster(x - 1, y - 2, ['WW', 'W.'])


# --- Posen ---------------------------------------------------------------------------------


@dataclass(frozen=True)
class Pose:
    face: str
    stance: str = 'steht'
    lift: int = 0
    # Zusätze ohne Kontur: „z“ und Denkpunkte als (x, y, Raster)
    extras: tuple = ()


Z_SMALL = (16, 1, ['HHH', '.H.', 'HHH'])
Z_BIG = (20, 0, ['HHHH', '..H.', '.H..', 'HHHH'])
LARGE_Z_SMALL = (38, 3, ['HHH', '.H.', 'HHH'])
LARGE_Z_BIG = (42, 0, ['HHHHH', '...H.', '..H..', '.H...', 'HHHHH'])
DOTS = ((18, 3, ['H']), (20, 2, ['H']), (22, 1, ['H']))
LARGE_DOTS = ((40, 5, ['H']), (42, 2, ['HH', 'HH']), (45, 0, ['HH', 'HH']))


def poses(z_small, z_big, dots) -> dict[str, Pose]:
    return {
        'ruhig': Pose('ruhig'),
        'blinzelt': Pose('blinzelt'),
        'freude': Pose('freude'),
        'schaut': Pose('schaut'),
        'denkt': Pose('denkt', 'denkt', extras=dots),
        'staunt': Pose('staunt'),
        'traurig': Pose('traurig'),
        'schlaeft': Pose('schlaeft', 'schlaeft', extras=(z_small, z_big)),
        'winkt': Pose('freude', 'winkt'),
        'huepft': Pose('freude', lift=1),
    }


def compose(pose: Pose) -> list[str]:
    canvas = Canvas()
    draw_small(canvas, pose.face, pose.stance, pose.lift)
    return finish(canvas, LEFT + 1, 1, WIDTH, HEIGHT, pose.extras)


def compose_large(pose: Pose) -> list[str]:
    canvas = Canvas()
    draw_large(canvas, pose.face, pose.stance, pose.lift)
    return finish(canvas, 1, LARGE_TOP, LARGE_WIDTH, LARGE_HEIGHT, pose.extras)


def finish(canvas: Canvas, dx: int, dy: int, width: int, height: int, extras) -> list[str]:
    """Legt die Kontur um die Figur, rückt sie auf ihr Feld und setzt die Zusätze darüber."""
    outlined = dict(canvas.pixels)
    for (x, y), ch in canvas.pixels.items():
        if ch not in NO_OUTLINE:
            for q in neighbours(x, y):
                if q not in canvas.pixels:
                    outlined[q] = 'O'
    field = Canvas()
    field.pixels = {(x + dx, y + dy): ch for (x, y), ch in outlined.items()}
    for x, y, rows in extras:
        field.raster(x, y, rows)
    return [''.join(field.pixels.get((x, y), '.') for x in range(width)) for y in range(height)]


# --- Dateien -------------------------------------------------------------------------------


def rects(grid: list[str], ox: int = 0, oy: int = 0) -> str:
    """Ein `rect` je waagerechtem Lauf gleicher Farbe, damit die Datei klein bleibt."""
    parts = []
    for y, row in enumerate(grid):
        x = 0
        for ch, run in ((ch, len(list(same))) for ch, same in groupby(row)):
            if ch != '.':
                parts.append(f'<rect x="{ox + x}" y="{oy + y}" width="{run}" height="1" fill="{COLORS[ch]}"/>')
            x += run
    return '\n  '.join(parts)


def svg_open(w: int, h: int, scale: int) -> str:
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{w * scale}" height="{h * scale}" '
        f'viewBox="0 0 {w} {h}" shape-rendering="crispEdges">\n'
    )


def figure_svg(grid: list[str], scale: int) -> str:
    return svg_open(len(grid[0]), len(grid), scale) + f'  {rects(grid)}\n</svg>\n'


def sheet_svg(grids: list[list[str]], scale: int, columns: int = 5) -> str:
    """Alle Posen, oben auf dunklem, unten auf hellem Grund."""
    pad = 2
    step_x, step_y = len(grids[0][0]) + pad, len(grids[0]) + pad
    width = columns * step_x + pad
    band = -(-len(grids) // columns) * step_y + pad
    body = []
    for top, background in ((0, '#2b2d30'), (band, '#f6f4ef')):
        body.append(f'<rect x="0" y="{top}" width="{width}" height="{band}" fill="{background}"/>')
        for i, grid in enumerate(grids):
            body.append(rects(grid, pad + i % columns * step_x, top + pad + i // columns * step_y))
    return svg_open(width, 2 * band, scale) + '  ' + '\n  '.join(body) + '\n</svg>\n'


def write(prefix: str, draw, parts, scale: int, sheet: Path, sheet_scale: int) -> None:
    grids = {name: draw(pose) for name, pose in poses(*parts).items()}
    for name, grid in grids.items():
        (ASSETS / f'{prefix}-{name}.svg').write_text(figure_svg(grid, scale), encoding='utf-8')
    sheet.write_text(sheet_svg(list(grids.values()), sheet_scale), encoding='utf-8')


def main() -> None:
    ASSETS.mkdir(parents=True, exist_ok=True)
    DOCS.mkdir(parents=True, exist_ok=True)
    for old in ASSETS.glob('pom-*.svg'):
        old.unlink()
    write('pom', compose, (Z_SMALL, Z_BIG, DOTS), 2, DOCS / 'sheet.svg', 8)
    write('pom-gross', compose_large, (LARGE_Z_SMALL, LARGE_Z_BIG, LARGE_DOTS), 2, DOCS / 'sheet-large.svg', 4)


if __name__ == '__main__':
    main()
