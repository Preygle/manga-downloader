// What an account keeps in step between devices: saved manga and reading progress. The Android app
// (android/.../account/SyncData.kt) reads and writes the same JSON and must merge it the same way;
// desktop/testdata/sync-cases.json checks both.
//
//   manga:    id -> { title, cover, authors, fav, favAt }   fav false with a time = removed
//   progress: chapter id -> { m: manga id, label, page, pages, at }

export const VERSION = 1;
/** Keeps the account's document well below Firestore's 1 MB limit; the oldest progress goes first. */
export const MAX_PROGRESS = 3000;

const mangaKeys = (m) => [m.favAt, m.fav, m.title, m.cover, m.authors];
const progressKeys = (p) => [p.at, p.page, p.pages, p.label, p.m];

/** The newer change wins; equal times are settled by content, the same way on every device. */
function beats(a, b, keys) {
  if (!b) return true;
  const [x, y] = [keys(a), keys(b)];
  const i = x.findIndex((v, n) => v !== y[n]);
  return i >= 0 && x[i] > y[i];
}
export const mangaBeats = (a, b) => beats(a, b, mangaKeys);
export const progressBeats = (a, b) => beats(a, b, progressKeys);

export function normalize(data) {
  const map = (o, defaults) => Object.fromEntries(Object.entries(o ?? {}).map(([id, v]) => [id, { ...defaults, ...v }]));
  return {
    v: VERSION,
    manga: map(data?.manga, { title: "", cover: "", authors: "", fav: false, favAt: 0 }),
    progress: map(data?.progress, { m: "", label: "", page: 0, pages: 0, at: 0 }),
  };
}

export function merge(a, b) {
  const progress = { ...a.progress };
  for (const [id, p] of Object.entries(b.progress)) if (progressBeats(p, progress[id])) progress[id] = p;
  const manga = { ...a.manga };
  for (const [id, m] of Object.entries(b.manga)) if (mangaBeats(m, manga[id])) manga[id] = m;
  const kept = Object.entries(progress);
  if (kept.length > MAX_PROGRESS) {
    kept.sort(([i, x], [j, y]) => y.at - x.at || (i < j ? -1 : 1));
    kept.length = MAX_PROGRESS;
  }
  const read = new Set(kept.map(([, p]) => p.m));
  return {
    v: VERSION,
    manga: Object.fromEntries(Object.entries(manga).filter(([id, m]) => m.favAt > 0 || read.has(id))),
    progress: Object.fromEntries(kept),
  };
}

/** Key-sorted JSON, so equal data compares equal whatever order it was added in. */
export const canonical = (value) =>
  JSON.stringify(value, (_, v) => (v && typeof v === "object" && !Array.isArray(v) ? Object.fromEntries(Object.entries(v).sort(([a], [b]) => (a < b ? -1 : 1))) : v));
