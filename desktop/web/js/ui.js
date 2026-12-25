// Small helpers for building the page. Text always goes in as text, never as HTML.
import { label } from "./catalog.js";
import { image } from "./mangadex.js";

export function h(tag, props, ...children) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(props ?? {})) {
    if (v == null || v === false) continue;
    if (k.startsWith("on")) el.addEventListener(k.slice(2), v);
    else if (k === "class") el.className = v;
    else if (k in el && k !== "list" && k !== "form") el[k] = v;
    else el.setAttribute(k, v === true ? "" : v);
  }
  el.append(...children.flat(Infinity).filter((c) => c != null && c !== false));
  return el;
}

const PATHS = {
  home: "M3 11 12 3l9 8v10h-6v-6H9v6H3z", genres: "M3 3h8v8H3zM13 3h8v8h-8zM3 13h8v8H3zM13 13h8v8h-8z",
  library: "M4 3h4v18H4zM10 3h4v18h-4zM16.2 4.2l3.8-1 4 17-3.8 1z", downloads: "M11 3h2v10l4-4 1.4 1.4L12 17l-6.4-6.6L7 9l4 4zM4 19h16v2H4z",
  account: "M12 12a5 5 0 1 0 0-10 5 5 0 0 0 0 10zm-9 10c0-5 4-8 9-8s9 3 9 8z", back: "M20 11H8l5-5-1.4-1.4L4 12l7.6 7.4L13 18l-5-5h12z",
  heart: "M12 21C5 15 2 12 2 8a5 5 0 0 1 10-2 5 5 0 0 1 10 2c0 4-3 7-10 13z", full: "M4 4h6v2H6v4H4zM14 4h6v6h-2V6h-4zM4 14h2v4h4v2H4zM18 14h2v6h-6v-2h4z",
  prev: "M6 5h2v14H6zM20 5v14L9 12z", next: "M16 5h2v14h-2zM4 5v14l11-7z", close: "M6 4.6 4.6 6l6 6-6 6L6 19.4l6-6 6 6 1.4-1.4-6-6 6-6L18 4.6l-6 6z", check: "M9 17 4 12l1.4-1.4L9 14.2 18.6 4.6 20 6z",
};
export function icon(name) {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("aria-hidden", "true");
  const path = document.createElementNS("http://www.w3.org/2000/svg", "path");
  path.setAttribute("d", PATHS[name]);
  svg.append(path);
  return svg;
}

export function cover(url, title) {
  const box = h("span", { class: "cover" }, h("span", { class: "cover-text" }, title));
  if (url) box.append(h("img", { loading: "lazy", src: image(url), alt: "", onerror: (e) => e.target.remove() }));
  return box;
}

export const card = (manga, { href = `#/manga/${manga.id}`, note = manga.missing && label(manga.missing) } = {}) =>
  h("a", { class: "card", href, title: manga.title }, cover(manga.cover?.replace(".512.jpg", ".256.jpg"), manga.title), h("strong", null, manga.title), note && h("small", null, note));

export const status = (message, retry) => h("div", { class: "status" }, h("p", null, message), retry && h("button", { onclick: retry }, "Try again"));
export const spinner = () => h("div", { class: "spinner", role: "status", "aria-label": "Loading" });

/** A grid that loads more titles as its end comes near. */
export function endlessGrid(load, empty) {
  const grid = h("div", { class: "grid" });
  const foot = h("div");
  const seen = new Set();
  let offset = 0, busy = false, done = false;
  const more = async () => {
    if (busy || done) return;
    busy = true;
    foot.replaceChildren(spinner());
    try {
      // Leaving out incomplete titles can empty a whole page: keep going until there's a screenful
      for (let added = 0; !done && added < 12; ) {
        const page = await load(offset);
        if (!foot.isConnected) return; // another page was opened meanwhile
        offset = page.next;
        done = !page.more;
        for (const m of page.items) if (!seen.has(m.id)) seen.add(m.id), added++, grid.append(card(m));
      }
      foot.replaceChildren(...(done && !seen.size ? [status(empty)] : []));
    } catch (e) {
      foot.replaceChildren(status(e.message, more));
      return;
    } finally {
      busy = false;
    }
    // Still in view after a short page: the observer won't fire again on its own
    watcher.unobserve(foot);
    if (!done) watcher.observe(foot);
  };
  const watcher = new IntersectionObserver(([e]) => e.isIntersecting && !foot.querySelector(".status") && more(), { rootMargin: "800px" });
  watcher.observe(foot);
  return h("div", null, grid, foot);
}
