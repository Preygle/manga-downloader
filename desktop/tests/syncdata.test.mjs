import assert from "node:assert/strict";
import fs from "node:fs";
import test from "node:test";
import { canonical, MAX_PROGRESS, merge, normalize } from "../web/js/syncdata.js";

const cases = JSON.parse(fs.readFileSync(new URL("../testdata/sync-cases.json", import.meta.url), "utf8"));

for (const c of cases) {
  test(`merges like the Android app: ${c.name}`, () => {
    assert.equal(canonical(merge(c.a, c.b)), canonical(c.merged));
    assert.equal(canonical(merge(c.b, c.a)), canonical(c.merged), "swapped");
  });
}

test("keeps the newest progress when there is too much", () => {
  const progress = Object.fromEntries(Array.from({ length: MAX_PROGRESS + 5 }, (_, i) => [`c${i + 1}`, { m: "m", at: i + 1 }]));
  const merged = merge(normalize({ manga: { m: { title: "M" } }, progress }), normalize(null));
  assert.equal(Object.keys(merged.progress).length, MAX_PROGRESS);
  assert.ok(!merged.progress.c5 && merged.progress.c6);
});

test("fills in fields the other app left out", () => {
  assert.deepEqual(normalize({ manga: { a: { title: "A" } } }).manga.a, { title: "A", cover: "", authors: "", fav: false, favAt: 0 });
});
