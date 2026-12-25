// MangaDex, through this app's own server (desktop/mangadex.go).
import { settings } from "./store.js";

export const ORDERS = { followedCount: "Popular", latestUploadedChapter: "Latest updates", rating: "Top rated", createdAt: "New on MangaDex" };
export const LANGUAGES = {
  en: "English", "es-la": "Spanish (Latin America)", es: "Spanish", "pt-br": "Portuguese (Brazil)", fr: "French", de: "German", it: "Italian",
  ru: "Russian", id: "Indonesian", vi: "Vietnamese", tr: "Turkish", ar: "Arabic", ja: "Japanese",
};

export async function call(path, body) {
  let res;
  try {
    res = await fetch(path, body && { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
  } catch {
    throw new Error("The app isn't responding. Close it and open it again.");
  }
  const reply = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(reply.error ?? `Something went wrong (${res.status}).`);
  return reply;
}

const api = (path, params = []) => call(`/api/${path}?${new URLSearchParams(params)}`);
export const image = (url) => `/img?u=${encodeURIComponent(url)}`;

const english = (o) => (o && !Array.isArray(o) ? (o.en ?? Object.values(o)[0]) : undefined);

function toManga({ id, attributes: a, relationships = [] }) {
  const cover = relationships.find((r) => r.type === "cover_art")?.attributes?.fileName;
  return {
    id,
    title: a.title?.en ?? a.altTitles?.find((t) => t.en)?.en ?? english(a.title) ?? "Untitled",
    cover: cover ? `https://uploads.mangadex.org/covers/${id}/${cover}.512.jpg` : "",
    description: (english(a.description) ?? "").trim(),
    authors: [...new Set(relationships.filter((r) => r.type === "author").map((r) => r.attributes?.name).filter(Boolean))],
    status: a.status,
    year: a.year,
    rating: a.contentRating,
    tags: (a.tags ?? []).map((t) => ({ id: t.id, name: t.attributes.name.en })),
  };
}

/** One page of titles: by search text, or by genres and order. */
export async function list({ title, order, tags = [], any = false, offset = 0, limit = 30 }) {
  const params = [
    ["limit", limit], ["offset", offset], ["includes[]", "cover_art"], ["includes[]", "author"],
    ["availableTranslatedLanguage[]", settings.language], ["hasAvailableChapters", "true"], ["contentRating[]", "safe"],
    ...(settings.suggestive ? [["contentRating[]", "suggestive"]] : []),
    ...(settings.erotica ? [["contentRating[]", "erotica"]] : []),
    ...(title ? [["title", title], ["order[relevance]", "desc"]] : [[`order[${order ?? "followedCount"}]`, "desc"]]),
    ...tags.map((t) => ["includedTags[]", t]),
    ...(tags.length ? [["includedTagsMode", any ? "OR" : "AND"]] : []),
  ];
  const r = await api("manga", params);
  return { items: r.data.map(toManga), more: r.data.length > 0 && offset + r.data.length < r.total };
}

export const manga = async (id) => toManga((await api(`manga/${id}`, [["includes[]", "cover_art"], ["includes[]", "author"]])).data);

const numberKey = (v) => (v && !Number.isNaN(Number(v)) ? Number(v) : Number.MAX_VALUE);

/** Every chapter in the chosen language, one upload per chapter (the one with the most pages), in reading order. */
export async function chapters(mangaId) {
  const all = [];
  for (let offset = 0; ; ) {
    const r = await api(`manga/${mangaId}/feed`, [
      ["translatedLanguage[]", settings.language], ["order[volume]", "asc"], ["order[chapter]", "asc"], ["limit", 500], ["offset", offset],
      ["includeExternalUrl", 0], ["includes[]", "scanlation_group"],
      ...["safe", "suggestive", "erotica", "pornographic"].map((c) => ["contentRating[]", c]),
    ]);
    for (const { id, attributes: a, relationships = [] } of r.data) {
      if (!a.pages || a.externalUrl) continue;
      const number = a.chapter?.trim() || null;
      const title = a.title?.trim() || "";
      all.push({
        id, mangaId, number, volume: a.volume?.trim() || null, pages: a.pages,
        label: (number ? `Chapter ${number}` : "Oneshot") + (title ? `: ${title}` : ""),
        group: relationships.find((g) => g.type === "scanlation_group")?.attributes?.name,
      });
    }
    offset += r.data.length;
    if (!r.data.length || offset >= r.total) break;
  }
  const best = new Map();
  for (const c of all) {
    const key = c.number ?? c.id;
    if (!best.has(key) || c.pages > best.get(key).pages) best.set(key, c);
  }
  return [...best.values()].sort((a, b) => numberKey(a.number) - numberKey(b.number) || numberKey(a.volume) - numberKey(b.volume));
}

export function byVolume(list) {
  const groups = new Map();
  for (const c of list) groups.set(c.volume, [...(groups.get(c.volume) ?? []), c]);
  return [...groups].sort(([a], [b]) => numberKey(a) - numberKey(b));
}

export async function pages(chapterId) {
  const { baseUrl, chapter } = await api(`at-home/server/${chapterId}`);
  const [dir, files] = settings.dataSaver ? ["data-saver", chapter.dataSaver] : ["data", chapter.data];
  return files.map((f) => image(`${baseUrl}/${dir}/${chapter.hash}/${f}`));
}

let guide;
export const genres = () => (guide ??= fetch("/shared/genres.json").then((r) => r.json()));

/** The file name a chapter is saved under: sorts in reading order. */
export function fileName(c) {
  const pad = (n, size) => n.replace(/^\d+/, (d) => d.padStart(size, "0"));
  return [c.volume && `Vol. ${pad(c.volume, 2)}`, c.number && `Ch. ${pad(c.number, 3)}`, c.label.split(": ").slice(1).join(": ") || (!c.number && `Oneshot ${c.id.slice(0, 8)}`)]
    .filter(Boolean).join(" - ");
}
