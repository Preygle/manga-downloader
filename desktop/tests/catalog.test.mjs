import assert from "node:assert/strict";
import test from "node:test";
import { chapterList, label, officialSite, readIndex } from "../web/js/catalog.js";

const missing = readIndex({
  v: 1, language: "en", at: "2026-12-20T00:00:00", complete: "0000000001aaaaaaaaaaffffffffff", partial: "0000000002bbbbbbbbbb",
  have: [2, 0], total: [500, 143], official: [0, 16],
});
const manga = (id, createdAt = "2020-01-01T00:00:00") => ({ id: `${id.slice(0, 8)}-${id.slice(8, 12)}-4000-8000-000000000000`, createdAt });
const list = (total, ...numbers) => chapterList(numbers.map((number, i) => ({ id: `c${i}`, number })), total);

test("tells what is missing", () => {
  assert.equal(missing(manga("aaaaaaaaaa00")), null);
  assert.equal(label(missing(manga("000000000200"))), "2 of 500 chapters");
  assert.equal(label(missing(manga("bbbbbbbbbb00"))), "Official site only");
  assert.equal(label(missing(manga("cccccccccc00"))), "No chapters");
  assert.equal(missing(manga("cccccccccc00", "2026-12-24T10:00:00")), null, "newer than the count");
});

test("small gaps and oneshots count as complete", () => {
  assert.equal(list(0, null).missing, null);
  assert.equal(list(1, null).missing, null);
  assert.equal(list(20, ...Array.from({ length: 19 }, (_, i) => `${i + 1}`)).missing, null);
  assert.deepEqual(list(500, "1", "2", "2.5", "500").missing, { have: 3, total: 500, official: 0 });
});

test("names the gaps", () => {
  assert.deepEqual(list(500, "1", "2", "500").gaps, { c2: "Chapters 3 to 499" });
  assert.deepEqual(list(5, "2", "3", "4").gaps, { c0: "Chapter 1", "": "Chapter 5" });
  assert.deepEqual(list(3, "0", "1", "2", "3").gaps, {});
});

test("official chapters fill gaps but aren't readable here", () => {
  const l = chapterList([{ id: "a", number: "1" }, { id: "b", number: "2", officialUrl: "https://mangaplus.shueisha.co.jp/viewer/1" }], 2);
  assert.deepEqual(l.missing, { have: 1, total: 2, official: 1 });
  assert.deepEqual(l.gaps, {});
  assert.equal(officialSite(l.all[1].officialUrl), "MANGA Plus");
  assert.equal(officialSite("https://www.example.com/x"), "example.com");
});
