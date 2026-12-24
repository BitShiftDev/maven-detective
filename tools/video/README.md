# Demo video

Renders the demo video (German and English, 43 s, 1920 × 1080, no sound), its poster images and the short GIF for the README.

Everything in the terminal is real output: `record.py` runs three commands on a copy of the [demo project](../../docs/marketplace/demo/README.md) and stores their output with timestamps in `recordings/`. Only the typing is re-enacted, and the page scrolls and highlights for the viewer. The IntelliJ scene is an excerpt from the screenshot `docs/images/screenshots/build-doctor.webp` and is labelled as such.

| Command in the video | Result |
| --- | --- |
| `mvn verify` | Fails with `NoSuchMethodError`, the extension prints the card *#10 Runtime conflict in tests · certain* |
| `java -jar maven-detective-cli.jar upgrade … --apply` | Puts the right Jackson version into the POMs |
| `mvn verify` | Green |

## Record

Needs Python 3, JDK 17 or newer, Maven, Linux or macOS. The output contains absolute paths, so run it as a user with a neutral name. The project folder must not exist yet.

```bash
python3 -I tools/video/record.py maven-detective-cli-0.1.6.jar 0.1.6 ~/shop-platform
```

The first argument is the command line tool, the second the version of the extension from Maven Central. The current recordings were made with release 0.1.6.

## Render

Needs Node.js, [Playwright](https://playwright.dev) with Chromium and ffmpeg.

```bash
node tools/video/render.js build/video
node tools/video/render.js build/video video-en --still 14
```

The second line saves a single frame for a quick look. Texts and highlighted passages are in `page/texts.js`, the sequence of scenes is in `page/video.js`. If the wording of the card changes, adjust the patterns under `marks`.

| Output | Used by |
| --- | --- |
| `maven-detective-<language>.mp4`, `maven-detective-<language>.webp` | [bitshiftdev.de](https://bitshiftdev.de/en/maven-detective) |
| `maven-detective-en.gif` | README of this repository |

The font Schibsted Grotesk in `fonts/` is licensed under the SIL Open Font License, see the license file next to it.
