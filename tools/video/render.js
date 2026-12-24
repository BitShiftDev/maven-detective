#!/usr/bin/env node
// Rendert das Demo-Video und das GIF aus recordings/ mit Chromium (Playwright) und ffmpeg.
//
// node tools/video/render.js <Zielordner> [video-de video-en gif-en …]
// node tools/video/render.js <Zielordner> video-en --still 12.5   einzelnes Bild zur Kontrolle

const { spawnSync } = require("node:child_process");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const { pathToFileURL } = require("node:url");
const { chromium } = require("playwright");

const FORMATS = {
  video: { width: 1920, height: 1080, fps: 30, type: "jpeg" },
  gif: { width: 1200, height: 750, fps: 12.5, type: "png" },
};

const args = process.argv.slice(2);
const stills = args.includes("--still") ? args.splice(args.indexOf("--still")).slice(1).map(Number) : null;
const [target, ...names] = args;
if (!target) {
  console.error("Aufruf: node tools/video/render.js <Zielordner> [video-de video-en gif-en …] [--still Sekunde …]");
  process.exit(2);
}

function ffmpeg(...options) {
  const { status } = spawnSync("ffmpeg", ["-v", "error", "-y", ...options], { stdio: "inherit" });
  if (status !== 0) throw new Error(`ffmpeg endete mit ${status}`);
}

async function open(browser, format, language) {
  const { width, height } = FORMATS[format];
  const page = await browser.newPage({ viewport: { width, height } });
  await page.goto(pathToFileURL(path.join(__dirname, "page", "index.html")).href);
  const recording = JSON.parse(fs.readFileSync(path.join(__dirname, "recordings", `${language}.json`), "utf8"));
  const duration = await page.evaluate((options) => prepare(options), { language, format, recording });
  return { page, duration };
}

async function shoot(page, file, type) {
  await page.screenshot({ path: file, type, ...(type === "jpeg" && { quality: 97 }) });
}

// Ein Teil der Bilder in einem eigenen Tab. Unveränderte Bilder sind Links auf das vorige.
async function renderFrames(browser, format, language, folder, from, to) {
  const { fps, type } = FORMATS[format];
  const { page } = await open(browser, format, language);
  const file = (i) => path.join(folder, `${String(i).padStart(5, "0")}.${type}`);
  for (let i = from; i < to; i++) {
    const changed = await page.evaluate((t) => seek(t), i / fps);
    if (changed || i === from) await shoot(page, file(i), type);
    else fs.linkSync(file(i - 1), file(i));
  }
  await page.close();
}

async function render(browser, name) {
  const [format, language] = name.split("-");
  const { fps, type } = FORMATS[format];
  const { page, duration } = await open(browser, format, language);
  if (stills) {
    for (const t of stills) {
      await page.evaluate((time) => seek(time), t);
      await shoot(page, path.join(target, `${name}-${t}.png`), "png");
    }
    console.log(`${name}: ${duration.toFixed(1)} s`);
    return;
  }
  await page.close();

  const folder = fs.mkdtempSync(path.join(os.tmpdir(), `${name}-`));
  const frames = Math.round(duration * fps);
  const parts = Math.min(4, os.cpus().length);
  await Promise.all(Array.from({ length: parts }, (_, i) =>
    renderFrames(browser, format, language, folder, Math.round((frames * i) / parts), Math.round((frames * (i + 1)) / parts))));

  const input = ["-framerate", String(fps), "-i", path.join(folder, `%05d.${type}`)];
  if (format === "gif") {
    ffmpeg(...input, "-vf", "split[a][b];[a]palettegen=max_colors=128:stats_mode=full[p];[b][p]paletteuse=dither=none:diff_mode=rectangle",
      path.join(target, `maven-detective-${language}.gif`));
  } else {
    ffmpeg(...input, "-vf", "scale=out_color_matrix=bt709:out_range=tv,format=yuv420p",
      "-c:v", "libx264", "-preset", "slow", "-crf", "20", "-tune", "animation",
      "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-color_range", "tv",
      "-movflags", "+faststart", path.join(target, `maven-detective-${language}.mp4`));
    // Vorschaubild ist der Titel
    ffmpeg("-i", path.join(folder, `${String(1.5 * fps).padStart(5, "0")}.${type}`), "-quality", "90", path.join(target, `maven-detective-${language}.webp`));
  }
  fs.rmSync(folder, { recursive: true });
  console.log(`${name}: ${duration.toFixed(1)} s, ${frames} Bilder`);
}

(async () => {
  fs.mkdirSync(target, { recursive: true });
  const browser = await chromium.launch();
  for (const name of names.length ? names : ["video-de", "video-en", "gif-en"]) await render(browser, name);
  await browser.close();
})();
