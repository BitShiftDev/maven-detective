// Spielt die Aufnahme aus recordings/ als Video ab. Jedes Bild hängt nur von der Zeit ab: seek(t)
// stellt den Zustand zur Sekunde t her, render.js fotografiert ihn. Die Ausgabe der Befehle und ihr
// Tempo stammen aus der Aufnahme, nachgespielt ist nur das Tippen.

const MASCOT = "../../../intellij-plugin/src/main/resources/mascot/pom-gross-";
const PROMPT = "~/shop-platform $ ";
const FADE = 0.35;

const $ = (selector) => document.querySelector(selector);
const clamp = (x) => Math.min(1, Math.max(0, x));
const ease = (x) => { const c = clamp(x); return c < 0.5 ? 4 * c ** 3 : 1 - (2 - 2 * c) ** 3 / 2; };
const out = (x) => 1 - (1 - clamp(x)) ** 3;

// Merkt sich, ob sich seit dem letzten Bild etwas geändert hat. Gleiche Bilder werden nicht neu fotografiert.
let changed = true;
function set(element, name, value) {
  const before = element.style.getPropertyValue(name);
  if (before === value) return;
  element.style.setProperty(name, value);
  changed ||= element.style.getPropertyValue(name) !== before;
}

/* ---------- Terminal ---------- */

function toSpans(text) {
  const spans = [];
  let bold = false;
  let color = "";
  for (const part of text.split(/(\x1b\[[\d;]*m)/)) {
    const code = part.match(/^\x1b\[([\d;]*)m$/);
    if (!code) {
      if (part) spans.push({ text: part, classes: `${bold ? "b" : ""} ${color}`.trim() });
      continue;
    }
    for (const n of (code[1] || "0").split(";").map(Number)) {
      if (n === 0) { bold = false; color = ""; }
      if (n === 1) bold = true;
      if (n >= 31 && n <= 36) color = `c${n}`;
    }
  }
  return spans;
}

function element(tag, className, text) {
  const node = document.createElement(tag);
  node.className = className;
  node.textContent = text;
  return node;
}

function outputLine(raw, pattern) {
  const line = element("div", "", "");
  const spans = toSpans(raw);
  const plain = spans.map((span) => span.text).join("");
  const hit = pattern?.exec(plain);
  let at = 0;
  for (const { text, classes } of spans) {
    const from = hit ? Math.max(0, hit.index - at) : text.length;
    const to = hit ? Math.max(0, hit.index + hit[0].length - at) : text.length;
    line.append(element("span", classes, text.slice(0, from)));
    if (text.slice(from, to)) line.append(element("mark", classes, text.slice(from, to)));
    if (text.slice(to)) line.append(element("span", classes, text.slice(to)));
    at += text.length;
  }
  return { line, plain, marks: [...line.querySelectorAll("mark")] };
}

/* ---------- Ablauf ---------- */

let movie;

function build({ language, format, recording }) {
  const texts = TEXTS[language];
  const gif = format === "gif";
  const container = $(".lines");
  const lines = [];
  const typings = [];
  const scrolls = [];
  const captions = [];
  const poses = [];
  const marks = [];
  const dims = [];
  let now = 0;

  $("#stage").className = format;
  $(".claim").textContent = texts.claim;
  $(".source").textContent = texts.source;

  const caption = (key) => captions.push({ at: now, text: key ? texts.captions[key] : "" });
  const pose = (...names) => poses.push({ at: now, names });
  const wait = (seconds) => { now += seconds; };

  function command(name, typingTime) {
    const { command: text, lines: output } = recording[name];
    const node = element("div", "", "");
    const typed = element("span", "b", "");
    const cursor = element("span", "cursor", " ");
    node.append(element("span", "prompt", PROMPT), typed, cursor);
    container.append(node);
    lines.push({ at: Math.max(0, now - 0.6), node, plain: "" });
    typings.push({ at: now, until: now + typingTime, text, typed, cursor });
    now += typingTime + 0.25;
    const first = lines.length;
    for (const [at, raw] of output) {
      if (at === output.at(-1)[0] && !toSpans(raw).length && raw) continue; // letzte Zeile: nur Farben zurücksetzen
      const key = Object.keys(texts.marks).find((k) => belongs(k, name) && texts.marks[k].test(plainText(raw)));
      const { line, plain, marks: found } = outputLine(raw, key && texts.marks[key]);
      found.forEach((mark) => mark.classList.add(key));
      container.append(line);
      lines.push({ at: now + at, node: line, plain, key, found });
    }
    now += output.at(-1)[0];
    return first;
  }

  const plainText = (raw) => raw.replace(/\x1b\[[\d;]*m/g, "");
  const belongs = (key, name) => (["failure", "cause", "evidence", "changes"].includes(key) ? "red" : key) === name;

  function highlight(key, delay = 0.5) {
    for (const { found } of lines.filter((line) => line.key === key)) marks.push({ at: now + delay, found });
  }

  // Scrollt so, dass die Zeile `index` oben steht, null heißt zurück ans Ende
  const scrollTo = (index, seconds) => scrolls.push({ at: now, until: now + seconds, index });
  const focus = (from, to) => dims.push({ at: now, from, to });

  const title = { until: gif ? 0 : 2.3 };
  if (!gif) { pose("winkt"); wait(title.until); }

  const terminalFrom = now;
  if (!gif) wait(0.7);
  pose("ruhig");
  caption("start");
  wait(gif ? 0.5 : 0.3);
  poses.push({ at: now + 1.2, names: ["schaut"] });
  command("red", 0.7);
  pose("traurig");
  caption("red");
  wait(0.4);

  const find = (part) => lines.findIndex((line) => line.plain.includes(part));
  const card = find("+-- Maven Detective");
  const changes = lines.findIndex((line) => line.key === "changes") - 1;
  const cardEnd = lines.findIndex((line, i) => i > card && line.plain.includes("+-----"));
  const evidence = lines.findIndex((line) => line.key === "evidence");

  // Maven schreibt unter BUILD FAILURE noch viel, deshalb erst dorthin zurück
  scrollTo(find("BUILD FAILURE") - (gif ? 9 : 11), 0.5);
  highlight("failure", 0.4);
  wait(gif ? 1.6 : 2);

  caption("cause");
  pose("denkt");
  scrollTo(card, 0.9);
  focus(card, evidence - 2);
  highlight("cause", 1);
  wait(gif ? 4.6 : 5.2);
  if (!gif) {
    caption("evidence");
    focus(evidence, changes - 4);
    highlight("evidence");
    wait(4);
  }
  caption("changes");
  if (gif) scrollTo(evidence, 0.7);
  focus(changes, cardEnd - 1);
  highlight("changes", gif ? 0.8 : 0.5);
  wait(gif ? 3 : 3.4);

  caption("fix");
  pose("ruhig");
  focus(0, Infinity);
  scrollTo(null, 0.7);
  wait(0.9);
  const fix = lines.length;
  command("fix", 1.7);
  scrolls.push({ at: lines[fix + 1].at, until: lines[fix + 1].at, index: fix });
  highlight("fix", 0.5);
  wait(gif ? 3 : 3.8);

  caption("check");
  pose("schaut");
  scrollTo(null, 0.4);
  wait(0.5);
  command("green", 0.6);
  caption("green");
  pose("freude", "huepft");
  highlight("green", 0.2);
  wait(gif ? 2.6 : 2.2);

  const terminalUntil = gif ? Infinity : now;
  if (!gif) {
    caption("ide");
    pose("ruhig");
    wait(4.4);
    caption(null);
    pose("winkt");
  }
  const end = gif ? Infinity : now;
  if (!gif) wait(4);

  movie = { texts, gif, lines, typings, scrolls, captions, poses, marks, dims, title, terminalFrom, terminalUntil, end, duration: now };
  movie.tops = lines.map(({ node }) => node.offsetTop - container.offsetTop);
  // Nur ganze Zeilen zeigen
  const row = lines[0].node.offsetHeight;
  movie.view = Math.floor($(".view").clientHeight / row) * row;
  $(".view").style.height = `${movie.view}px`;
}

const last = (list, t) => list.findLast((entry) => entry.at <= t);

function scrollAt(t) {
  const { lines, tops, scrolls, view } = movie;
  const visible = lines.findLastIndex((line) => line.at <= t);
  const bottom = visible < 0 ? 0 : Math.max(0, tops[visible] + lines[visible].node.offsetHeight - view);
  const position = (scroll) => (scroll?.index != null ? tops[scroll.index] : bottom);
  const i = scrolls.findLastIndex((scroll) => scroll.at <= t);
  if (i < 0) return bottom;
  const { at, until } = scrolls[i];
  const progress = until > at ? ease((t - at) / (until - at)) : 1;
  return position(scrolls[i - 1]) + (position(scrolls[i]) - position(scrolls[i - 1])) * progress;
}

function seek(t) {
  const { texts, gif, lines, typings, marks, dims, terminalFrom, terminalUntil, end, title } = movie;
  changed = false;

  for (const { at, until, text, typed, cursor } of typings) {
    const shown = text.slice(0, Math.round(text.length * clamp((t - at) / (until - at))));
    if (typed.textContent !== shown) { typed.textContent = shown; changed = true; }
    set(cursor, "visibility", t < until + 0.2 ? "inherit" : "hidden");
  }
  // Der Befehl kann beim Tippen umbrechen, dann verschiebt sich alles darunter
  movie.tops = lines.map(({ node }) => node.offsetTop - lines[0].node.offsetTop);

  const focus = last(dims, t);
  const previous = dims[dims.indexOf(focus) - 1];
  const shade = (range, i) => (!range || (i >= range.from && i <= range.to) ? 1 : 0.3);
  lines.forEach(({ at, node }, i) => {
    set(node, "visibility", at <= t ? "visible" : "hidden");
    const blend = focus ? clamp((t - focus.at) / 0.5) : 1;
    set(node, "opacity", (shade(previous, i) * (1 - blend) + shade(focus, i) * blend).toFixed(2));
  });
  set($(".lines"), "transform", `translateY(${-Math.round(scrollAt(t))}px)`);

  for (const { at, found } of marks) {
    const share = `${Math.round(clamp((t - at) / 0.4) * 100)}%`;
    for (const mark of found) set(mark, "--share", share);
  }

  const { offsetHeight: height } = $("#stage");
  const shown = gif ? 1 : out((t - terminalFrom) / 0.7) * (1 - ease((t - terminalUntil) / 0.6));
  set($("#terminal"), "transform", `translateY(${Math.round((1 - shown) * height)}px)`);

  const inTitle = !gif && t < title.until + 0.3;
  const inEnd = t >= end;
  set($("#title"), "opacity", (inEnd ? out((t - end - 0.2) / 0.5) : inTitle ? 1 - clamp((t - title.until) / 0.3) : 0).toFixed(2));
  const where = inEnd ? texts.url : texts.where;
  if ($(".where").textContent !== where) { $(".where").textContent = where; changed = true; }
  set($("#ide"), "opacity", (gif ? 0 : clamp((t - terminalUntil - 0.35) / 0.4) * (1 - clamp((t - end) / 0.25))).toFixed(2));

  // Die Karte ist breiter als das Bild, die Kamera fährt an der Ursache entlang
  const travel = $("#ide .crop").offsetWidth - $("#terminal").offsetWidth;
  set($("#ide .crop"), "transform", `translateX(${(-travel * ease((t - terminalUntil - 1) / 2.6)).toFixed(1)}px)`);

  placePom(t, inTitle, inEnd);

  const caption = last(movie.captions, t);
  const node = $("#caption");
  const captionText = caption?.text ?? "";
  if (node.textContent !== captionText) { node.textContent = captionText; changed = true; }
  const first = gif && caption === movie.captions[0];
  set(node, "opacity", (first ? 1 : clamp((t - (caption?.at ?? 0)) / FADE)).toFixed(2));
  return changed;
}

// Pom sitzt auf der Oberkante des Terminals oder der Karte, im Titel neben dem Text
function placePom(t, inTitle, inEnd) {
  const pom = $("#pom");
  const { at, names } = last(movie.poses, t) ?? { at: 0, names: ["ruhig"] };
  const since = t - at;
  const blinking = names[0] === "ruhig" && since % 2.6 > 2.45;
  const name = blinking ? "blinzelt" : names[Math.floor(since / 0.28) % names.length];
  const source = `${MASCOT}${name}.svg`;
  if (pom.getAttribute("src") !== source) { pom.setAttribute("src", source); changed = true; }

  const { offsetWidth: width } = $("#stage");
  const big = inTitle || inEnd;
  const size = big ? 192 : 96;
  const inIde = !big && t >= movie.terminalUntil + 0.35;
  const seat = $(inIde ? "#ide .crop" : "#terminal");
  const seatWidth = $("#terminal").offsetWidth;
  const seatTop = inIde ? seat.offsetTop : seat.offsetTop + new DOMMatrix(getComputedStyle(seat).transform).m42;
  const hop = name === "huepft" ? 10 : 0;
  const height = (size * 51) / 48;
  set(pom, "z-index", inTitle ? "0" : "2");
  set(pom, "width", `${size}px`);
  set(pom, "left", `${Math.round(big ? width - 420 : $("#terminal").offsetLeft + seatWidth - size - 60)}px`);
  set(pom, "top", `${Math.round(big ? 1080 - height - 90 : seatTop - height + 2 - hop)}px`);
  set(pom, "opacity", inIde ? $("#ide").style.opacity : inEnd || inTitle ? $("#title").style.opacity : "1");
}

// Alles laden, bevor fotografiert wird: Schriften, Bilder und jede Pose
async function prepare(options) {
  await Promise.all(["400 20px 'JetBrains Mono'", "700 20px 'JetBrains Mono'", "650 20px 'Schibsted Grotesk'"].map((font) => document.fonts.load(font)));
  build(options);
  const poses = [...new Set(movie.poses.flatMap(({ names }) => names)), "blinzelt"].map((name) => `${MASCOT}${name}.svg`);
  await Promise.all(poses.map((src) => { const image = new Image(); image.src = src; return image.decode(); }));
  await Promise.all([...document.querySelectorAll("#title img, #ide img")].map((image) => image.decode()));
  return movie.duration;
}
