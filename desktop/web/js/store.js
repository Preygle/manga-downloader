// The library, reading progress and settings on this PC (localStorage), and what syncs of them.
import { mangaBeats, merge, normalize, progressBeats } from "./syncdata.js";

const KEYS = { data: "library", settings: "settings" };
const DEFAULTS = { language: "en", dataSaver: false, suggestive: true, erotica: false, mode: "vertical", width: 100, completeOnly: true };

const load = (key, fallback) => {
  try {
    return JSON.parse(localStorage.getItem(key)) ?? fallback;
  } catch {
    return fallback;
  }
};

let data = normalize(load(KEYS.data, null));
export const settings = { ...DEFAULTS, ...load(KEYS.settings, {}) };
const listeners = new Set();

/** Calls back with "library", "progress" or "sync" after a change; returns a function that stops it. */
export function onChange(listener) {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

function save(what) {
  localStorage.setItem(KEYS.data, JSON.stringify(data));
  listeners.forEach((l) => l(what));
}

export function setSetting(key, value) {
  settings[key] = value;
  localStorage.setItem(KEYS.settings, JSON.stringify(settings));
}

export const snapshot = () => data;
export const isFavorite = (id) => !!data.manga[id]?.fav;
export const progressOf = (chapterId) => data.progress[chapterId];

/** Keeps what the library needs to show a manga; changes `fav` only when it's given. */
export function remember(manga, fav) {
  const old = data.manga[manga.id];
  const next = {
    title: manga.title,
    cover: manga.cover ?? "",
    authors: (manga.authors ?? []).join(", "),
    fav: fav ?? old?.fav ?? false,
    favAt: fav !== undefined && fav !== !!old?.fav ? Date.now() : (old?.favAt ?? 0),
  };
  if (old && JSON.stringify(old) === JSON.stringify(next)) return;
  data.manga[manga.id] = next;
  save(fav === undefined ? "progress" : "library");
}

export function saveProgress(chapter, page, pages) {
  const old = data.progress[chapter.id];
  if (old && old.page === page && old.pages === pages && Date.now() - old.at < 60000) return;
  data.progress[chapter.id] = { m: chapter.mangaId, label: chapter.label, page, pages, at: Date.now() };
  save("progress");
}

/** Saved manga, latest first. */
export const favorites = () =>
  Object.entries(data.manga).filter(([, m]) => m.fav).sort(([, a], [, b]) => b.favAt - a.favAt).map(([id, m]) => ({ id, ...m }));

/** The last chapter opened in each manga, latest first. */
export function continueReading() {
  const last = {};
  for (const [id, p] of Object.entries(data.progress)) if (!last[p.m] || p.at > last[p.m].at) last[p.m] = { chapterId: id, ...p };
  return Object.values(last).filter((p) => data.manga[p.m]).sort((a, b) => b.at - a.at).slice(0, 20)
    .map((p) => ({ ...p, manga: { id: p.m, ...data.manga[p.m] } }));
}

export function latestProgress(mangaId) {
  let last = null;
  for (const [id, p] of Object.entries(data.progress)) if (p.m === mangaId && (!last || p.at > last.at)) last = { chapterId: id, ...p };
  return last;
}

/** Takes over what's newer in the account, compared with what is here right now. */
export function applyRemote(remote) {
  const manga = { ...data.manga };
  const progress = { ...data.progress };
  let changed = false;
  for (const [id, m] of Object.entries(remote.manga)) if (mangaBeats(m, manga[id])) (manga[id] = m), (changed = true);
  for (const [id, p] of Object.entries(remote.progress)) if (progressBeats(p, progress[id])) (progress[id] = p), (changed = true);
  if (!changed) return false;
  data = { ...data, manga, progress };
  save("sync");
  return true;
}

/** What this PC would store in the account, given what is there. */
export const mergedWith = (remote) => merge(data, remote ?? normalize(null));
