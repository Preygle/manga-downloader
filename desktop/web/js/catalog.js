// How much of a manga can be read. The Android app does the same (android/.../data/Catalog.kt, Models.kt).

const KEY = 10; // hex digits of a manga id in the index
const keys = (text) => Array.from({ length: text.length / KEY }, (_, i) => text.slice(i * KEY, (i + 1) * KEY));

export function label({ have, total, official }) {
  return have > 0 ? `${have} of ${total} chapters` : official > 0 ? "Official site only" : "No chapters";
}

/**
 * The weekly count of every manga's chapters (.github/scripts/catalog.mjs). Returns a function that
 * gives { have, total, official } for a manga with chapters missing, and null when they are all there
 * or the manga is newer than the count.
 */
export function readIndex(data) {
  const complete = new Set(keys(data.complete));
  const partial = new Map(keys(data.partial).map((key, i) => [key, { have: data.have[i], total: data.total[i], official: data.official[i] }]));
  return (manga) => {
    const key = manga.id.replaceAll("-", "").slice(0, KEY);
    if (complete.has(key)) return null;
    return partial.get(key) ?? ((manga.createdAt ?? "") >= data.at ? null : { have: 0, total: 0, official: 0 });
  };
}

export const wholeNumber = (chapter) => (chapter?.number && Number(chapter.number) >= 1 ? Math.floor(Number(chapter.number)) : null);

/** The chapters between two numbers, or null when none are missing. */
export function missingRange(after, before) {
  if (after == null || before == null || before - after <= 1) return null;
  return before - after === 2 ? `Chapter ${after + 1}` : `Chapters ${after + 1} to ${before - 1}`;
}

/**
 * What is known about a manga's chapters, from chapters in reading order (those with `officialUrl`
 * can only be read on an official site) and the highest number known, including removed ones and, for
 * a finished manga, its last.
 */
export function chapterList(all, total, removed = 0) {
  const readable = all.filter((c) => !c.officialUrl);
  const have = new Set(readable.map(wholeNumber).filter(Boolean)).size;
  const gaps = {}; // chapter id -> what is missing just before it; "" -> after the last
  let last = 0;
  for (const c of all) {
    const number = wholeNumber(c);
    if (!number) continue;
    const range = missingRange(last, number);
    if (range) gaps[c.id] = range;
    last = Math.max(last, number);
  }
  const end = last && missingRange(last, total + 1);
  if (end) gaps[""] = end;
  return { all, readable, removed, gaps, missing: have >= 0.9 * total || (total === 1 && readable.length) ? null : { have, total, official: all.length - readable.length } };
}

const SITES = [[/^mangaplus/, "MANGA Plus"], [/manga-up\.com$/, "Manga UP!"], [/^kmanga/, "K MANGA"], [/comikey\.com$/, "Comikey"], [/webtoons\.com$/, "WEBTOON"], [/viz\.com$/, "VIZ"]];
export function officialSite(url) {
  const host = new URL(url).hostname.replace(/^www\./, "");
  return SITES.find(([pattern]) => pattern.test(host))?.[1] ?? host;
}
