// MangaBinder's pages, picked by the address after #.
import { AccountError, accountsEnabled, initAccount, onState, sendPasswordReset, signIn, signOut, state as account, sync } from "./account.js";
import { officialSite } from "./catalog.js";
import * as dex from "./mangadex.js";
import { call, genres, LANGUAGES, ORDERS } from "./mangadex.js";
import { reader } from "./reader.js";
import { continueReading, favorites, isFavorite, latestProgress, onChange, progressOf, remember, setSetting, settings } from "./store.js";
import { card, cover, endlessGrid, h, icon, spinner, status } from "./ui.js";

const view = document.getElementById("view");
const config = await call("/config");
const title = (text, ...more) => h("div", { class: "page-head" }, h("h1", null, text), ...more);
const note = (text) => h("p", { class: "note" }, text);

// ---- pages ------------------------------------------------------------------------------------------

function shelf(name, items, more) {
  return h("section", null, h("div", { class: "row-head" }, h("h2", null, name), more && h("a", { href: more }, "See all")), h("div", { class: "shelf" }, items));
}

function home(el) {
  const top = h("div");
  const drawTop = () => {
    const list = continueReading();
    top.replaceChildren(...(list.length
      ? [shelf("Continue reading", list.map((p) => card(p.manga, { href: `#/read/${p.m}/${p.chapterId}`, note: p.label.split(":")[0] })))] : []));
  };
  drawTop();
  el.append(updateBanner(), top);
  for (const [order, name] of Object.entries(ORDERS)) {
    const section = h("div");
    const load = () => {
      section.replaceChildren(shelf(name, [spinner()], `#/browse/${order}`));
      dex.list({ order }).then(
        (r) => section.replaceChildren(shelf(name, r.items.slice(0, 20).map((m) => card(m)), `#/browse/${order}`)),
        (e) => section.replaceChildren(shelf(name, [status(e.message, load)])));
    };
    load();
    el.append(section);
  }
  return onChange(drawTop);
}

const browse = (el, [order]) => void el.append(title(ORDERS[order] ?? "Popular"), endlessGrid((offset) => dex.list({ order: order in ORDERS ? order : "followedCount", offset }), "Nothing here."));

function search(el, _, params) {
  const q = params.get("q")?.trim() ?? "";
  document.querySelector("#search input").value = q;
  if (!q) return void el.append(title("Search"), status("Type a title in the search box."));
  el.append(title(`Results for “${q}”`), endlessGrid((offset) => dex.list({ title: q, offset }), "Nothing matches in your language and content settings."));
}

async function genreGuide(el) {
  el.append(title("Genres"));
  for (const group of await genres()) {
    el.append(h("section", null,
      h("div", { class: "row-head" }, h("h2", null, group.name), h("span", null, group.blurb)),
      h("div", { class: "genre-grid" }, group.genres.map((g) =>
        h("a", { class: "genre", href: `#/genre/${g.id}` }, cover(g.cover, g.name),
          h("span", null, h("strong", null, g.name), h("span", null, g.blurb), g.example && h("small", null, `e.g. ${g.example}`)))))));
  }
}

async function genre(el, [ids], params) {
  const all = (await genres()).flatMap((g) => g.genres);
  const chosen = ids.split(",").map((id) => all.find((g) => g.id === id)).filter(Boolean);
  if (!chosen.length) return void (location.hash = "#/genres");
  const any = params.get("any") === "1" && chosen.length > 1;
  const order = params.get("order") in ORDERS ? params.get("order") : "followedCount";
  const to = (next, change = {}) => {
    const p = new URLSearchParams();
    if (change.any ?? any) p.set("any", 1);
    if ((change.order ?? order) !== "followedCount") p.set("order", change.order ?? order);
    location.replace(`#/genre/${next.map((g) => g.id).join(",")}${p.size ? `?${p}` : ""}`);
  };
  const toggle = (g) => (chosen.includes(g) ? chosen.filter((c) => c !== g) : [...chosen, g]);
  const pick = async () => {
    const groups = await genres();
    let selection = [...chosen];
    const chip = (g) => h("button", { class: "chip", "aria-pressed": String(selection.includes(g)), onclick: (e) => {
      selection = selection.includes(g) ? selection.filter((c) => c !== g) : [...selection, g];
      e.currentTarget.setAttribute("aria-pressed", String(selection.includes(g)));
    } }, g.name);
    const dialog = h("dialog", { onclose: () => dialog.remove(), onclick: (e) => e.target === dialog && dialog.close() },
      h("div", { class: "picker" }, h("h2", null, "Combine genres"),
        groups.map((group) => [h("h3", null, group.name), h("div", { class: "chips" }, group.genres.map(chip))]),
        h("div", { class: "actions" }, h("button", { class: "primary", onclick: () => { dialog.close(); if (selection.length) to(selection); } }, "Show titles"), h("button", { onclick: () => dialog.close() }, "Cancel"))));
    document.body.append(dialog);
    dialog.showModal();
  };
  el.append(
    title(chosen.map((g) => g.name).join(any ? " or " : " + ")),
    h("div", { class: "chips" },
      h("select", { "aria-label": "Sort by", onchange: (e) => to(chosen, { order: e.target.value }) }, Object.entries(ORDERS).map(([v, name]) => h("option", { value: v, selected: v === order }, name))),
      chosen.length > 1 && [
        h("button", { class: "chip", "aria-pressed": String(!any), onclick: () => to(chosen, { any: false }) }, "All of"),
        h("button", { class: "chip", "aria-pressed": String(any), onclick: () => to(chosen, { any: true }) }, "Any of"),
        chosen.map((g) => h("button", { class: "chip on", title: `Remove ${g.name}`, onclick: () => to(toggle(g)) }, g.name, icon("close")))],
      h("button", { class: "chip", "aria-pressed": String(settings.completeOnly), title: "Leave out manga with chapters missing", onclick: () => { setSetting("completeOnly", !settings.completeOnly); show(); } }, "All chapters"),
      h("button", { class: "chip", onclick: pick }, "+ Combine genres")),
    endlessGrid((offset) => dex.list({ tags: chosen.map((g) => g.id), any, order, offset }),
      chosen.length > 1 && !any ? "Nothing is in all of these genres. Try “Any of”, or fewer genres." : "Nothing matches your language and content settings."));
}

function library(el) {
  const draw = () => {
    const list = favorites();
    el.replaceChildren(title("Library"), list.length ? h("div", { class: "grid" }, list.map((m) => card(m, { note: latestProgress(m.id)?.label.split(":")[0] })))
      : status(accountsEnabled() && !account.username ? "Your library is empty. Add manga with the heart on its page, or sign in to bring your phone's library here."
        : "Your library is empty. Add manga with the heart on its page."));
  };
  draw();
  return onChange(draw);
}

function details(el, [id]) {
  el.append(spinner());
  let stop = () => {};
  let left = false;
  const load = () => dex.manga(id).then((m) => { if (!left) stop = showDetails(el, m); }, (e) => el.replaceChildren(status(e.message, load)));
  load();
  return () => { left = true; stop(); };
}

function showDetails(el, manga) {
  const heart = h("button", { onclick: () => remember(manga, !isFavorite(manga.id)) });
  const read = h("a", { class: "button primary", hidden: true });
  const all = h("button", { hidden: true, onclick: () => confirm(`Download ${missing().length} chapters to this PC?`) && startDownload(manga, missing()) }, "Download all");
  const list = h("div", null, spinner());
  let known = null; // everything about the chapters, once loaded
  let chapters = []; // those that can be read here
  let have = new Set();
  const missing = () => chapters.filter((c) => !have.has(c.id));

  const text = h("p", { class: "description" }, manga.description);
  el.replaceChildren(
    h("div", { class: "details" }, cover(manga.cover, manga.title),
      h("div", null, h("h1", null, manga.title), manga.authors.length > 0 && h("p", { class: "authors" }, manga.authors.join(", ")),
        h("p", { class: "facts" }, [manga.status, manga.year, manga.rating !== "safe" && manga.rating].filter(Boolean).join(" · ")),
        h("div", { class: "actions" }, read, heart, all, h("button", { onclick: () => call("/open", { url: `https://mangadex.org/title/${manga.id}` }) }, "Open on MangaDex")),
        h("div", { class: "chips" }, tagLinks(manga.tags)),
        manga.description && text, manga.description.length > 400 && h("button", { class: "plain more", onclick: (e) => { text.classList.toggle("open"); e.target.textContent = text.classList.contains("open") ? "Show less" : "Show more"; } }, "Show more"))),
    list);

  const gap = (range) => range && h("p", { class: "gap" }, `${range} missing`);
  const row = (c) => {
    if (c.officialUrl) return h("div", { class: "chapter" }, h("a", { href: c.officialUrl, onclick: (e) => { e.preventDefault(); call("/open", { url: c.officialUrl }); } }, h("span", null, c.label), h("small", { class: "official" }, `Opens ${officialSite(c.officialUrl)} ↗`)));
    const p = progressOf(c.id);
    const done = p && p.page >= p.pages - 1;
    return h("div", { class: `chapter${done ? " read" : ""}` },
      h("a", { href: `#/read/${manga.id}/${c.id}` }, h("span", null, c.label), h("small", null, [done ? "Read" : p ? `Page ${p.page + 1} of ${p.pages}` : `${c.pages} pages`, c.group].filter(Boolean).join(" · "))),
      have.has(c.id) ? h("span", { class: "saved", title: "Saved on this PC" }, icon("check")) : h("button", { class: "plain", title: `Download ${c.label}`, onclick: () => startDownload(manga, [c]) }, icon("downloads")));
  };
  const draw = () => {
    const fav = isFavorite(manga.id);
    heart.replaceChildren(icon("heart"), fav ? "In library" : "Add to library");
    heart.classList.toggle("on", fav);
    if (!known) return;
    list.replaceChildren(missingNotice(manga, known), ...volumes());
    if (!chapters.length) return;
    // Continue where the last chapter was left, or with the one after it
    const last = latestProgress(manga.id);
    const at = chapters.findIndex((c) => c.id === last?.chapterId);
    const target = at < 0 ? chapters[0] : last.page >= last.pages - 1 ? (chapters[at + 1] ?? chapters[at]) : chapters[at];
    read.href = `#/read/${manga.id}/${target.id}`;
    read.textContent = at < 0 ? "Start reading" : `Continue ${target.label.split(":")[0]}`;
    read.hidden = false;
    all.hidden = !missing().length;
  };
  const volumes = () => [...dex.byVolume(known.all).map(([volume, items]) => {
    const rest = items.filter((c) => !c.officialUrl && !have.has(c.id));
    return h("section", { class: "volume" },
      h("div", { class: "row-head" }, h("h2", null, volume ? `Volume ${volume}` : "No volume"), h("span", null, `${items.length} chapter${items.length === 1 ? "" : "s"}`),
        rest.length > 0 && h("button", { class: "plain", title: "Download these chapters", onclick: () => startDownload(manga, rest) }, icon("downloads"))),
      items.map((c) => [gap(known.gaps[c.id]), row(c)]));
  }), gap(known.gaps[""]) ?? ""];
  const checkSaved = async () => {
    if (!chapters.length) return;
    const r = await call("/download/have", { title: manga.title, chapters: chapters.map((c) => ({ id: c.id, name: dex.fileName(c) })) }).catch(() => null);
    if (r) have = new Set(r.have), draw();
  };
  const load = () => dex.chapters(manga.id, manga.lastChapter).then((r) => {
    known = r;
    chapters = r.readable;
    draw();
    checkSaved();
  }, (e) => list.replaceChildren(status(e.message, load)));
  draw();
  load();
  const stops = [onChange(draw), onDownloads(checkSaved)];
  return () => stops.forEach((s) => s());
}

/** Says plainly that chapters are missing, why, and where to read them officially. */
function missingNotice(manga, { missing, removed, readable }) {
  if (!missing && readable.length) return "";
  const { have, total, official } = missing ?? { have: 0, total: 0, official: 0 };
  const why = removed ? `MangaDex had to remove ${removed} chapters at the publisher's request.`
    : official ? "The others are only on the publisher's own sites." : "Nobody has shared the others on MangaDex in your language.";
  return h("div", { class: "banner missing" }, h("strong", null, have ? `${have} of ${total} chapters can be read here` : "No chapters to read here"),
    h("p", null, why, official ? ` ${official} open on an official site, where some may need an account or payment.` : ""),
    manga.officialUrl && h("button", { class: "primary", onclick: () => call("/open", { url: manga.officialUrl }) }, "Official release"));
}

function tagLinks(tags) {
  const box = h("span", { class: "chips" });
  genres().then((groups) => {
    const known = new Set(groups.flatMap((g) => g.genres.map((x) => x.id)));
    box.append(...tags.map((t) => (known.has(t.id) ? h("a", { class: "chip", href: `#/genre/${t.id}` }, t.name) : h("span", { class: "chip" }, t.name))));
  });
  return box;
}

// ---- downloads --------------------------------------------------------------------------------------

let downloads = [];
let downloadTimer = 0;
const downloadListeners = new Set();
const onDownloads = (listener) => (downloadListeners.add(listener), () => downloadListeners.delete(listener));
const activeDownloads = () => downloads.filter((d) => d.state === "queued" || d.state === "downloading").length;

/** Follows the downloads while any are going; tells listeners when chapters finish. */
async function followDownloads(update) {
  clearTimeout(downloadTimer);
  const before = downloads.filter((d) => d.state === "done").length;
  const r = await (update ?? call("/download/status")).catch(() => null);
  if (r) downloads = r.items;
  drawNav();
  if (route.name === "downloads") route.redraw?.();
  if (downloads.filter((d) => d.state === "done").length !== before) downloadListeners.forEach((l) => l());
  if (activeDownloads()) downloadTimer = setTimeout(followDownloads, 1000);
}

const startDownload = (manga, chapters) => followDownloads(call("/download/start", {
  title: manga.title, dataSaver: settings.dataSaver, chapters: chapters.map((c) => ({ id: c.id, name: dex.fileName(c) })),
}));

function downloadsPage(el) {
  const draw = () => {
    el.replaceChildren(
      title("Downloads", h("button", { onclick: () => call("/download/open", {}) }, "Open folder"), downloads.length > 0 && h("button", { onclick: () => followDownloads(call("/download/clear", {})) }, activeDownloads() > 1 ? "Cancel waiting" : "Clear list")),
      note(`Chapters are saved as CBZ files in ${config.downloads}. Any comic reader opens them.`),
      ...(downloads.length ? downloads.map((d) => h("div", { class: "download" },
        h("span", null, h("strong", null, d.title), h("small", null, d.name)),
        d.state === "downloading" ? h("progress", { max: d.total || 1, value: d.done }) : h("small", { class: d.state }, d.state === "done" ? "Saved" : d.state === "failed" ? `Failed: ${d.error}` : "Waiting"))).reverse()
        : [status("Nothing downloaded since the app was opened. Use the arrow next to a chapter or volume.")]));
  };
  draw();
  route.redraw = draw;
}

// ---- account, settings and updates --------------------------------------------------------------------

const update = { latest: null, state: "idle", progress: 0, error: null };
const newer = (v) => {
  const [a, b] = [v, config.version].map((s) => s.split(".").map(Number));
  const i = a.findIndex((n, k) => n !== b[k]);
  return i >= 0 && a[i] > b[i];
};
async function checkForUpdate() {
  update.error = null;
  try {
    update.latest = (await call("/update/latest")).version;
  } catch (e) {
    update.error = e.message;
  }
  update.redraw?.();
}
async function installUpdate() {
  Object.assign(update, await call("/update/start", { version: update.latest }).catch((e) => ({ state: "error", error: e.message })));
  while (update.state === "downloading") {
    update.redraw?.();
    await new Promise((r) => setTimeout(r, 400));
    Object.assign(update, await call("/update/status").catch(() => ({})));
  }
  update.redraw?.();
}
function updateLine() {
  if (update.state === "downloading") return [h("progress", { max: 1, value: update.progress }), " Downloading the update"];
  if (update.state === "restarting") return ["Restarting on the new version"];
  const failed = update.error && h("p", { class: "error" }, update.error);
  if (update.latest && newer(update.latest)) return [failed, h("span", null, `Version ${update.latest} is available. `), h("button", { class: "primary", onclick: installUpdate }, "Update now")];
  return [failed, update.latest ? "You have the latest version. " : "", h("button", { onclick: checkForUpdate }, "Check for updates")];
}
function updateBanner() {
  const box = h("div");
  update.redraw = () => {
    const show = update.state !== "idle" || (update.latest && newer(update.latest));
    box.replaceChildren(...(show ? [h("div", { class: "banner" }, updateLine())] : []));
  };
  update.redraw();
  return box;
}

function signInForm() {
  let create = false;
  const username = h("input", { autocomplete: "username", autocapitalize: "none", required: true, minLength: 3, oninput: () => showForgot() });
  const password = h("input", { type: "password", required: true, minLength: 6, autocomplete: "current-password" });
  const confirmation = h("input", { type: "password", minLength: 6, autocomplete: "new-password" });
  const repeat = h("label", { hidden: true }, "Confirm password", confirmation);
  const message = h("p", { class: "error", role: "alert" }, account.error ?? "");
  const submit = h("button", { class: "primary", type: "submit" }, "Sign in");
  const forgot = h("button", { type: "button", hidden: true, onclick: () => attempt(async () => { await sendPasswordReset(username.value); message.textContent = `Password reset email sent to ${username.value.trim()}.`; }) }, "Forgot password?");
  const showForgot = () => (forgot.hidden = create || !username.value.includes("@"));
  const attempt = async (action) => {
    message.textContent = "";
    submit.disabled = true;
    try {
      await action();
    } catch (e) {
      message.textContent = e instanceof AccountError ? e.message : "Something went wrong. Try again.";
    }
    submit.disabled = false;
  };
  const tabs = [false, true].map((c) => h("button", { type: "button", class: "chip", "aria-pressed": String(!c), onclick: () => {
    create = c;
    tabs.forEach((t, i) => t.setAttribute("aria-pressed", String(!!i === c)));
    repeat.hidden = !c;
    confirmation.required = c;
    password.autocomplete = c ? "new-password" : "current-password";
    submit.textContent = c ? "Create account" : "Sign in";
    message.textContent = "";
    showForgot();
  } }, c ? "Create account" : "Sign in"));
  return h("form", { onsubmit: (e) => {
    e.preventDefault();
    if (create && password.value !== confirmation.value) return void (message.textContent = "The passwords don't match.");
    attempt(() => signIn(username.value, password.value, create));
  } }, h("h2", null, "Sync with your phone"), note("Sign in with the same account in the Android app to keep your library and reading progress the same on both."),
    h("div", { class: "chips" }, tabs), h("label", null, "Username", username), h("label", null, "Password", password), repeat, message,
    h("div", { class: "actions" }, submit, forgot), note("Tip: use your email address as the username if you want to be able to reset a forgotten password."));
}

const ago = (t) => {
  const s = Math.round((Date.now() - t) / 1000);
  return s < 10 ? "just now" : s < 60 ? `${s}s ago` : s < 3600 ? `${Math.round(s / 60)} min ago` : `${Math.round(s / 3600)} h ago`;
};
const syncText = () => (account.syncing ? "Syncing…" : account.error ? account.error : account.lastSync ? `Synced ${ago(account.lastSync)}` : "Not synced yet");

function accountPage(el) {
  const box = h("section", { class: "panel" });
  let shown;
  const draw = () => {
    if (account.username) {
      box.replaceChildren(h("h2", null, account.username), h("p", { class: account.error && !account.syncing ? "error" : "note" }, syncText()),
        h("div", { class: "actions" }, h("button", { class: "primary", disabled: account.syncing, onclick: () => sync() }, "Sync now"), h("button", { onclick: () => signOut() }, "Sign out")),
        note("Your library and reading progress stay the same on every device signed in to this account. Downloads and settings stay on each device. Signing out keeps everything on this PC."));
    } else if (shown !== "form") box.replaceChildren(signInForm()); // don't clear what's being typed
    shown = account.username ? "account" : "form";
  };
  const check = (key, label, text) => h("label", { class: "check" }, h("input", { type: "checkbox", checked: settings[key], onchange: (e) => setSetting(key, e.target.checked) }), h("span", null, h("strong", null, label), text));
  const app = h("p");
  update.redraw = () => app.replaceChildren(...updateLine().filter(Boolean));
  update.redraw();
  el.append(title(accountsEnabled() ? "Account & settings" : "Settings"));
  if (accountsEnabled()) draw(), el.append(box);
  el.append(
    h("section", { class: "panel" }, h("h2", null, "Browsing and reading"),
      h("label", null, "Chapter language", h("select", { onchange: (e) => setSetting("language", e.target.value) }, Object.entries(LANGUAGES).map(([v, n]) => h("option", { value: v, selected: v === settings.language }, n)))),
      check("completeOnly", "Only list manga with all their chapters", "Publishers have had many popular series removed from MangaDex. Search still finds those, and shows how much is there."),
      check("suggestive", "Show suggestive content", "Fan service and similar"),
      check("erotica", "Show mature content (18+)", "Erotica-rated titles. Explicit titles are never shown."),
      check("dataSaver", "Data saver", "Smaller, compressed pages when reading and downloading")),
    h("section", { class: "panel" }, h("h2", null, `MangaBinder ${config.version}`), app,
      note("Manga data and images come from MangaDex (mangadex.org). MangaBinder isn't affiliated with MangaDex. Only download what you have the right to, and support the creators by buying official releases.")));
  const stop = onState(draw);
  const tick = setInterval(() => account.username && draw(), 10000);
  return () => { stop(); clearInterval(tick); };
}

// ---- frame ------------------------------------------------------------------------------------------

const PAGES = { "": home, browse, search, genres: genreGuide, genre, library, manga: details, read: reader, downloads: downloadsPage, account: accountPage };
const route = { name: "", redraw: null };
const scrolls = new Map();
let leave = null;

async function show() {
  const [path, query] = location.hash.replace(/^#\/?/, "").split("?");
  const [name, ...args] = path.split("/").map(decodeURIComponent);
  leave?.();
  leave = null;
  update.redraw = null;
  Object.assign(route, { name, redraw: null });
  const page = h("div", { class: `page ${name || "home"}` });
  view.replaceChildren(page);
  drawNav();
  const stop = (PAGES[name] ?? home)(page, args, new URLSearchParams(query));
  if (typeof stop === "function") leave = stop;
  view.scrollTop = scrolls.get(location.hash) ?? 0;
}

function drawNav() {
  const active = activeDownloads();
  const items = [["", "home", "Home"], ["genres", "genres", "Genres"], ["library", "library", "Library"], ["downloads", "downloads", active ? `Downloads (${active})` : "Downloads"], ["account", "account", accountsEnabled() ? "Account & settings" : "Settings"]];
  document.getElementById("nav").replaceChildren(...items.map(([to, image, label]) => h("a", { href: `#/${to}`, "aria-current": route.name === to || (to === "genres" && route.name === "genre") ? "page" : null }, icon(image), h("span", null, label))));
  const line = document.getElementById("sync-line");
  line.textContent = account.username ? syncText() : "";
  line.classList.toggle("error", !!account.error && !account.syncing);
}

view.addEventListener("scroll", () => scrolls.set(location.hash, view.scrollTop), { passive: true });
document.getElementById("search").addEventListener("submit", (e) => {
  e.preventDefault();
  const q = new FormData(e.target).get("q").trim();
  if (q) location.hash = `#/search?q=${encodeURIComponent(q)}`;
});
window.addEventListener("hashchange", show);
onState(drawNav);
setInterval(() => account.username && drawNav(), 15000);
initAccount(config);
show();
followDownloads();
checkForUpdate();
