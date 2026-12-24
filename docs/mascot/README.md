# Pom, the mascot

Pom is a fox with a hat and a magnifying glass who looks for the cause of a broken build. The name is short for `pom.xml`. Pom belongs to the same family as Myko, the mascot of [Mycel](https://github.com/BitShiftDev/mycel/blob/main/docs/maskottchen/README.md): same grid, same outline, same poses.

![All poses of the large version on a dark and a light background](sheet-large.svg)

`python3 -I tools/mascot/draw.py` draws the images into `intellij-plugin/src/main/resources/mascot/` and the overviews `sheet.svg` and `sheet-large.svg` into this folder. Do not edit the SVGs by hand; the script deletes and rewrites them on every run.

## Poses

File names are German, like in the other projects of the family.

| Pose | File | Meant for |
| --- | --- | --- |
| calm | `pom-ruhig.svg` | base form |
| blinking | `pom-blinzelt.svg` | second frame for *calm* |
| happy | `pom-freude.svg` | something is done |
| jumping | `pom-huepft.svg` | second frame for *happy* |
| looking | `pom-schaut.svg` | something will show up here |
| thinking | `pom-denkt.svg` | something is running |
| surprised | `pom-staunt.svg` | nothing matches |
| sad | `pom-traurig.svg` | something failed |
| asleep | `pom-schlaeft.svg` | nothing to do here |
| waving | `pom-winkt.svg` | greeting |

Every pose exists twice: small with 24 × 23 pixels, shown at 48 × 46, and large with 48 × 51 pixels (`pom-gross-…`), shown at 96 × 102. The IDE uses the size written in the SVG, so the files carry the size Pom appears in.

## In the plugin

| Place | Pose | When |
| --- | --- | --- |
| Build Doctor, no run yet | waving, large if there is room | greeting |
| Card of a green build | happy | the build works |
| Card without a recognised error line | sad | failed, cause unknown |
| Dependency pages, nothing to complain about | happy | no conflicts, duplicates, stale exclusions or unused dependencies |
| Dependency pages, not checked yet | looking | before the first check or simulation |
| Dependency pages, search or filter hides everything | surprised | nothing matches |
| Dependency pages, no Maven project | asleep | nothing to analyse |

The code is in `idea/ui/Mascot.java`; empty views show Pom through `DetectivePanel.intro` and `noMatch`, the cards through `Mascot.visibleIcon()`, which respects the setting. *Calm* and *thinking* are available but not used yet. Pom is decoration: the text next to the image says what is going on, and every place has to work without the image. Below 170 px of height the text gets the space alone.

To hide Pom: *Settings | Tools | Maven Detective | Show Pom*.

Deliberately without Pom: the diagnosis card of a red build (cause and fix come first there), tables, dialogs and the editor. Pom does not move, because the IDE does not play CSS animations in SVGs, and the IDE's own loading indicator already shows that something is running.
