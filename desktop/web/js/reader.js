// The reader: a vertical strip, or single pages from left to right or right to left.
import { missingRange, wholeNumber } from "./catalog.js";
import * as dex from "./mangadex.js";
import { h, icon, spinner, status } from "./ui.js";
import { progressOf, remember, saveProgress, setSetting, settings, snapshot } from "./store.js";

const MODES = { vertical: "Vertical scroll", ltr: "Pages, left to right", rtl: "Pages, right to left" };
let isFullscreen = false;

function setFullscreen(on) {
  isFullscreen = on;
  if (window.mangabinderFullscreen) window.mangabinderFullscreen(on);
  else if (on) document.documentElement.requestFullscreen?.().catch(() => {});
  else if (document.fullscreenElement) document.exitFullscreen();
}

export function reader(view, [mangaId, chapterId]) {
  document.body.classList.add("reading");
  view.append(spinner());
  let close = () => {};
  let left = false;
  const load = async () => {
    try {
      const saved = snapshot().manga[mangaId];
      const [manga, list, pages] = await Promise.all([
        dex.manga(mangaId).catch((e) => { if (saved) return { id: mangaId, title: saved.title, cover: saved.cover, authors: saved.authors ? [saved.authors] : [] }; throw e; }),
        dex.chapters(mangaId).then((l) => l.readable),
        dex.pages(chapterId),
      ]);
      if (left) return;
      const at = list.findIndex((c) => c.id === chapterId);
      // Progress may be from another upload or language of the chapter than the list shows
      const chapter = list[at] ?? { id: chapterId, mangaId, label: progressOf(chapterId)?.label ?? "Chapter", pages: pages.length };
      if (!pages.length) throw new Error("MangaDex has no pages for this chapter.");
      remember(manga);
      view.replaceChildren();
      close = show(view, chapter, pages, list[at - 1], at >= 0 ? list[at + 1] : undefined);
    } catch (e) {
      if (!left) view.replaceChildren(h("a", { class: "button", href: `#/manga/${mangaId}` }, "Back"), status(e.message, () => { view.replaceChildren(spinner()); load(); }));
    }
  };
  load();
  return () => {
    left = true;
    close();
    setFullscreen(false);
    document.body.classList.remove("reading");
  };
}

function show(view, chapter, pages, previous, next) {
  const saved = progressOf(chapter.id);
  const gap = next && missingRange(wholeNumber(chapter), wholeNumber(next));
  let page = saved && saved.page < pages.length - 1 ? Math.min(Math.max(saved.page, 0), pages.length - 1) : 0;
  let saveTimer = 0, hideTimer = 0;
  let stopMode = () => {};

  const save = () => (clearTimeout(saveTimer), (saveTimer = 0), saveProgress(chapter, page, pages.length));
  const open = (c) => c && location.replace(`#/read/${c.mangaId}/${c.id}`);
  const back = () => (isFullscreen ? toggleFullscreen() : (location.hash = `#/manga/${chapter.mangaId}`));
  const toggleFullscreen = () => setFullscreen(!isFullscreen);

  const count = h("output", null, "");
  const slider = h("input", { type: "range", min: 0, max: Math.max(pages.length - 1, 1), "aria-label": "Page", oninput: () => go(Number(slider.value)) });
  const stage = h("div", { class: "stage", tabIndex: -1 });
  const mode = h("select", { "aria-label": "Reading mode", onchange: () => { setSetting("mode", mode.value); setMode(); mode.blur(); } },
    Object.entries(MODES).map(([v, label]) => h("option", { value: v, selected: settings.mode === v }, label)));
  const width = h("input", { type: "range", min: 40, max: 100, step: 5, value: settings.width, title: "Page width", "aria-label": "Page width",
    oninput: () => { setSetting("width", Number(width.value)); stage.style.setProperty("--width", `${width.value}%`); } });
  const bars = h("div", { class: "bars" },
    h("header", null,
      h("button", { class: "plain", title: "Back (Esc)", onclick: () => { setFullscreen(false); back(); } }, icon("back")),
      h("strong", null, chapter.label), width, mode,
      h("button", { class: "plain", title: "Full screen (F)", onclick: toggleFullscreen }, icon("full"))),
    h("footer", null,
      h("button", { class: "plain", title: "Previous chapter (P)", disabled: !previous, onclick: () => open(previous) }, icon("prev")),
      slider, count,
      h("button", { class: "plain", title: "Next chapter (N)", disabled: !next, onclick: () => open(next) }, icon("next"))));
  view.append(stage, bars);

  /** Shows the controls; they fade once the mouse rests, unless it is on them. */
  const showBars = () => {
    bars.classList.add("on");
    clearTimeout(hideTimer);
    hideTimer = setTimeout(() => !bars.querySelector("header:hover, footer:hover") && bars.classList.remove("on"), 2500);
  };
  const turned = (to) => {
    page = to;
    slider.value = to;
    count.textContent = `${to + 1} / ${pages.length}`;
    if (!saveTimer) saveTimer = setTimeout(save, 400);
  };

  let go, step;
  function setMode() {
    stopMode();
    stage.replaceChildren();
    stage.className = `stage ${settings.mode}`;
    stage.style.setProperty("--width", `${settings.width}%`);
    width.hidden = settings.mode !== "vertical";
    ({ go, step, stop: stopMode } = settings.mode === "vertical" ? strip() : single());
    turned(page);
    stage.focus({ preventScroll: true });
  }

  const end = () => h("div", { class: "chapter-end" },
    h("p", null, next ? `Up next: ${next.label}` : "You're all caught up"),
    gap && h("p", { class: "gap" }, `${gap} can't be read here`),
    next && h("button", { class: "primary", onclick: () => open(next) }, "Read next chapter"));

  function strip() {
    const load = new IntersectionObserver((entries) => entries.forEach((e) => {
      if (!e.isIntersecting) return;
      load.unobserve(e.target);
      e.target.src = e.target.dataset.src;
    }), { root: stage, rootMargin: "250% 0px" });
    const images = pages.map((src, i) => {
      const img = h("img", { alt: `Page ${i + 1}`, class: "waiting", onload: () => img.classList.remove("waiting"),
        onerror: () => { if (!img.dataset.again) (img.dataset.again = 1), setTimeout(() => (img.src = `${src}&again=1`), 1500); } });
      img.dataset.src = src;
      load.observe(img);
      return img;
    });
    stage.append(...images, end());
    const atEnd = () => stage.scrollTop + stage.clientHeight >= stage.scrollHeight - 4;
    const jump = (i) => images[i].scrollIntoView({ block: "start" });
    // Pages above change height as they load; stay on the page until the reader moves
    let hold = page;
    const settle = () => hold != null && jump(hold);
    images.forEach((img) => img.addEventListener("load", settle));
    const release = () => (hold = null);
    ["wheel", "pointerdown", "keydown"].forEach((t) => stage.addEventListener(t, release, { passive: true }));
    const onScroll = () => {
      if (hold != null) return;
      const line = stage.scrollTop + stage.clientHeight * 0.4;
      let i = images.findIndex((img) => img.offsetTop + img.offsetHeight > line);
      if (i < 0 || atEnd()) i = pages.length - 1;
      if (i !== page) turned(i);
    };
    stage.addEventListener("scroll", onScroll, { passive: true });
    jump(page);
    return {
      go: (i) => { hold = i; jump(i); turned(i); },
      step: (d) => { release(); if (d > 0 && atEnd()) open(next); else stage.scrollBy({ top: d * stage.clientHeight * 0.85, behavior: "smooth" }); },
      stop: () => { load.disconnect(); stage.removeEventListener("scroll", onScroll); ["wheel", "pointerdown", "keydown"].forEach((t) => stage.removeEventListener(t, release)); },
    };
  }

  function single() {
    const img = h("img", { alt: "" });
    stage.append(img);
    const go = (i) => {
      stage.replaceChildren(img);
      img.src = pages[i];
      img.alt = `Page ${i + 1}`;
      turned(i);
      for (const src of pages.slice(i + 1, i + 4)) new Image().src = src;
    };
    let ended = false;
    go(page);
    return {
      go: (i) => { ended = false; go(i); },
      step: (d) => {
        if (d > 0 && page === pages.length - 1) {
          if (ended) return open(next);
          ended = true;
          stage.replaceChildren(end());
        } else if (d < 0 && ended) { ended = false; go(page); }
        else go(Math.max(0, page + d));
      },
      stop: () => {},
    };
  }

  const onKey = (e) => {
    if (e.ctrlKey || e.altKey || e.metaKey || e.target.closest?.("select, input")) return;
    const vertical = settings.mode === "vertical";
    const forward = settings.mode === "rtl" ? -1 : 1;
    const actions = {
      Escape: back, f: toggleFullscreen, F11: toggleFullscreen, n: () => open(next), p: () => open(previous),
      " ": () => step(e.shiftKey ? -1 : 1), PageDown: () => step(1), PageUp: () => step(-1),
      Home: () => go(0), End: () => go(pages.length - 1),
      ...(vertical ? {} : { ArrowRight: () => step(forward), ArrowLeft: () => step(-forward), ArrowDown: () => step(1), ArrowUp: () => step(-1) }),
    };
    const action = actions[e.key.length === 1 ? e.key.toLowerCase() : e.key];
    if (!action) return;
    e.preventDefault();
    action();
  };
  const onClick = (e) => {
    if (e.target.closest("button")) return;
    const x = e.clientX / stage.clientWidth;
    const forward = settings.mode === "rtl" ? -1 : 1;
    if (settings.mode !== "vertical" && (x < 0.33 || x > 0.67)) step(x > 0.5 ? forward : -forward);
    else if (bars.classList.contains("on")) bars.classList.remove("on");
    else showBars();
  };
  const onMove = (e) => (e.clientY < 90 || e.clientY > innerHeight - 90) && showBars();
  const onHide = () => document.visibilityState === "hidden" && saveTimer && save();
  document.addEventListener("keydown", onKey);
  document.addEventListener("mousemove", onMove);
  document.addEventListener("visibilitychange", onHide);
  stage.addEventListener("click", onClick);
  setMode();
  showBars();

  return () => {
    if (saveTimer) save();
    clearTimeout(hideTimer);
    stopMode();
    document.removeEventListener("keydown", onKey);
    document.removeEventListener("mousemove", onMove);
    document.removeEventListener("visibilitychange", onHide);
  };
}
