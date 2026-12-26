// Works out which manga can be read from start to finish on MangaDex, for both apps
// (run weekly by .github/workflows/catalog.yml, published as <language>.json on the `catalog` branch).
//
// MangaDex lists many series whose chapters were removed at the publisher's request, or that only have
// the first and latest ones. Its lists can't tell those apart, so this reads every chapter of a language
// (about 1.2 million for English, 100 at a time, within MangaDex's request limit) and counts per manga.
// It also reads each finished manga's last chapter: some translations stop long before the end.
//
//   { v, language, at,                          `at`: when the scan started
//     complete: "<10 hex digits of the id>…",   at least 90% of the known chapters can be read
//     partial:  "<10 hex digits of the id>…",   the rest, with, in the same order:
//     have: [], total: [], official: [] }       chapters to read, chapters known, more on official sites
//
// Usage: node catalog.mjs <output file>   Env: LANGUAGE (en), SINCE / UNTIL (a part only, for testing)
import fs from "node:fs";

const language = process.env.LANGUAGE || "en";
const START = process.env.SINCE || "2018-01-01T00:00:00";
const now = new Date().toISOString().slice(0, 19);
const END = process.env.UNTIL || now;
const PAGE = 100;
const WINDOW = 10000; // MangaDex's limit for offset + limit
const INTERVAL = 240; // ms between requests: a little under 5 a second
const WORKERS = 6;

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let slot = 0;
async function page(path, filter, since, offset) {
  const params = new URLSearchParams([
    ...filter, ["limit", PAGE], ["offset", offset], ["createdAtSince", since], ["order[createdAt]", "asc"],
    ...["safe", "suggestive", "erotica", "pornographic"].map((r) => ["contentRating[]", r]),
  ]);
  for (let attempt = 1; ; attempt++) {
    const wait = Math.max(0, slot - Date.now());
    slot = Math.max(slot, Date.now()) + INTERVAL;
    await sleep(wait);
    try {
      const res = await fetch(`https://api.mangadex.org/${path}?${params}`, {
        headers: { "User-Agent": "MangaBinder-catalog/1 (+https://github.com/Preygle/manga-downloader)" }, signal: AbortSignal.timeout(60000),
      });
      if (res.ok) return (await res.json()).data;
      // Its API explains a wrong request in JSON. Anything else (rate limits, a web page from the servers in
      // front of it, whatever the status) passes: one odd reply must not waste an hour of counting.
      const text = await res.text();
      const wrong = res.status < 500 && res.status !== 429 && text.startsWith("{");
      throw Object.assign(new Error(`MangaDex ${res.status}: ${text.slice(0, 200)}`), { wrong });
    } catch (e) {
      if (e.wrong || attempt >= 10) throw e;
      console.log(`Trying again (${attempt}): ${String(e.message).slice(0, 80).replaceAll("\n", " ")}`);
    }
    await sleep(attempt * 5000);
  }
}

const titles = new Map(); // manga id -> { here, official, known: Sets of whole chapter numbers, single }
const lastChapters = new Map(); // manga id -> number of the last chapter, for finished manga
let seen = 0;
function add(chapter) {
  const { attributes: a, relationships } = chapter;
  const id = relationships.find((r) => r.type === "manga")?.id;
  if (!id) return;
  if (++seen % 50000 === 0) console.log(`${seen} chapters, ${titles.size} manga (${a.createdAt})`);
  let t = titles.get(id);
  if (!t) titles.set(id, (t = { here: new Set(), official: new Set(), known: new Set(), single: false }));
  const readable = !a.isUnavailable && !a.externalUrl && a.pages > 0;
  const number = Math.floor(parseFloat(a.chapter));
  if (!(number >= 1)) {
    if (readable) t.single = true; // a oneshot, or only a prologue
    return;
  }
  t.known.add(number);
  if (readable) t.here.add(number);
  else if (a.externalUrl && !a.isUnavailable) t.official.add(number);
}

/** Passes on everything added from `since` up to `until`. Windows overlap by what was added in one second. */
async function scan(path, filter, add, since, until) {
  const done = new Set();
  while (true) {
    let last = since;
    for (let offset = 0; offset < WINDOW; offset += PAGE) {
      const items = await page(path, filter, since, offset);
      for (const c of items) {
        last = c.attributes.createdAt.slice(0, 19);
        if (last >= until) return;
        if (done.has(c.id)) continue;
        done.add(c.id);
        add(c);
      }
      if (items.length < PAGE) return;
    }
    if (last === since) throw new Error(`More than ${WINDOW} at ${since}`);
    since = last;
    if (done.size > 60000) for (const id of [...done].slice(0, 40000)) done.delete(id);
  }
}

// Split the time range between a few workers: requests take longer than the pause between them
const from = Date.parse(START + "Z"), to = Date.parse(END + "Z");
const parts = Number(process.env.PARTS || 60);
const edge = (i) => new Date(from + ((to - from) * i) / parts).toISOString().slice(0, 19);
const chapterFilter = [["translatedLanguage[]", language], ["includeUnavailable", "1"]];
const mangaFilter = [["availableTranslatedLanguage[]", language]];
const queue = Array.from({ length: parts }, (_, i) => ["chapter", chapterFilter, add, edge(i), edge(i + 1)]);
for (let i = 0; i < parts; i++) queue.push(["manga", mangaFilter, (m) => {
  const last = Math.floor(parseFloat(m.attributes.lastChapter));
  if (last >= 1) lastChapters.set(m.id, last);
}, edge(i), edge(i + 1)]);
await Promise.all(Array.from({ length: WORKERS }, async () => {
  for (let part; (part = queue.shift()); ) await scan(...part);
}));

const complete = [], partial = [];
for (const [id, t] of titles) {
  const key = id.replaceAll("-", "").slice(0, 10);
  const total = Math.max(0, ...t.known, lastChapters.get(id) ?? 0);
  const have = t.here.size;
  if (total > 1 ? have >= 0.9 * total : have || t.single) complete.push(key);
  else partial.push([key, have, total, [...t.official].filter((n) => !t.here.has(n)).length]);
}
complete.sort();
partial.sort(([a], [b]) => (a < b ? -1 : 1));
console.log(`${seen} chapters, ${lastChapters.size} finished manga: ${complete.length} complete manga, ${partial.length} with chapters missing (${partial.filter((p) => !p[1]).length} with none to read)`);
if (!process.env.SINCE && complete.length < 20000) throw new Error("Far fewer manga than expected, so nothing is published");
fs.writeFileSync(process.argv[2], JSON.stringify({
  v: 1, language, at: now, complete: complete.join(""), partial: partial.map((p) => p[0]).join(""),
  have: partial.map((p) => p[1]), total: partial.map((p) => p[2]), official: partial.map((p) => p[3]),
}));
