// Records download counts on the `stats` branch (run by .github/workflows/download-stats.yml):
//   DOWNLOADS.md     totals per platform and per release
//   history.csv      cumulative totals, one row per day (today's row is updated in place)
//   pypi-daily.csv   PyPI downloads per day; pypistats.org only keeps 180 days, so the days are
//                    kept here and summed for the all-time total
//   badges/*.json    shields.io endpoint badges shown at the top of the README
// Commits only when something changed. Env: GITHUB_TOKEN, REPO (owner/name), PYPI_PACKAGE.
import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";

const repo = process.env.REPO;
const token = process.env.GITHUB_TOKEN;
const pypiPackage = process.env.PYPI_PACKAGE;
const branch = "stats";
const dir = path.resolve("stats-worktree");

// GitHub release files per platform; the Python package also counts PyPI (added below)
const PLATFORMS = [
  { key: "windows", name: "Windows", file: /\.exe$/i, color: "0078d6" },
  { key: "android", name: "Android", file: /\.apk$/i, color: "3ddc84" },
  { key: "python", name: "Python (pip)", file: /\.(whl|tar\.gz)$/i, color: "3775a9" },
];

const git = (...args) => execFileSync("git", args, { encoding: "utf8", stdio: ["ignore", "pipe", "inherit"] }).trim();
const compact = (n) => new Intl.NumberFormat("en", { notation: "compact", maximumFractionDigits: 1 }).format(n).toLowerCase();
const read = (file) => (fs.existsSync(path.join(dir, file)) ? fs.readFileSync(path.join(dir, file), "utf8") : "");
const write = (file, text) => {
  fs.mkdirSync(path.dirname(path.join(dir, file)), { recursive: true });
  fs.writeFileSync(path.join(dir, file), text);
};

async function api(url) {
  const res = await fetch(url, {
    headers: { Authorization: `Bearer ${token}`, Accept: "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28" },
  });
  if (!res.ok) throw new Error(`GitHub API ${res.status} for ${url}`);
  return res.json();
}

// --- Check out the stats branch (created on the first run) ---------------------------------------
// Commit as the Actions bot through the environment, never `git config`: running this script on a
// developer's PC must not change their own git identity.
for (const role of ["AUTHOR", "COMMITTER"]) {
  process.env[`GIT_${role}_NAME`] = "github-actions[bot]";
  process.env[`GIT_${role}_EMAIL`] = "41898282+github-actions[bot]@users.noreply.github.com";
}
if (git("ls-remote", "--heads", "origin", branch)) {
  git("fetch", "--depth=1", "origin", `${branch}:refs/remotes/origin/${branch}`);
  git("worktree", "add", "--detach", dir, `origin/${branch}`);
} else {
  git("worktree", "add", "--detach", dir);
  git("-C", dir, "checkout", "--orphan", branch);
  git("-C", dir, "rm", "-rf", "--quiet", ".");
}

// --- Count GitHub release files ------------------------------------------------------------------
const releases = [];
for (let page = 1; ; page++) {
  const batch = await api(`https://api.github.com/repos/${repo}/releases?per_page=100&page=${page}`);
  releases.push(...batch.filter((r) => !r.draft));
  if (batch.length < 100) break;
}

const zero = () => Object.fromEntries(PLATFORMS.map((p) => [p.key, 0]));
const totals = zero();
const rows = releases.map((release) => {
  const counts = zero();
  for (const asset of release.assets) {
    const platform = PLATFORMS.find((p) => p.file.test(asset.name));
    if (!platform) continue; // checksums etc.
    counts[platform.key] += asset.download_count;
    totals[platform.key] += asset.download_count;
  }
  return { tag: release.tag_name, url: release.html_url, date: (release.published_at ?? release.created_at).slice(0, 10), counts };
});

// --- Count PyPI downloads (without mirrors), merged into the days already recorded --------------
const pypiDays = new Map(
  read("pypi-daily.csv").trim().split("\n").slice(1).filter(Boolean).map((line) => {
    const [date, n] = line.split(",");
    return [date, Number(n)];
  }),
);
try {
  const res = await fetch(`https://pypistats.org/api/packages/${pypiPackage}/overall?mirrors=false`);
  if (!res.ok) throw new Error(`pypistats ${res.status}`);
  for (const day of (await res.json()).data) {
    if (day.category === "without_mirrors") pypiDays.set(day.date, day.downloads); // a recent day can still grow
  }
} catch (e) {
  console.log(`PyPI counts not updated this run (${e.message}); keeping the recorded days.`);
}
const pypiDaily = [...pypiDays].sort(([a], [b]) => a.localeCompare(b));
write("pypi-daily.csv", `date,downloads\n${pypiDaily.map(([d, n]) => `${d},${n}`).join("\n")}\n`);
const pypiTotal = pypiDaily.reduce((sum, [, n]) => sum + n, 0);
totals.python += pypiTotal;

const total = Object.values(totals).reduce((a, b) => a + b, 0);
const today = new Date().toISOString().slice(0, 10);

// --- Write ---------------------------------------------------------------------------------------
const header = `date,${PLATFORMS.map((p) => p.key).join(",")},total`;
const history = read("history.csv").trim().split("\n").slice(1).filter((line) => line && !line.startsWith(today));
history.push(`${today},${PLATFORMS.map((p) => totals[p.key]).join(",")},${total}`);
write("history.csv", `${header}\n${history.join("\n")}\n`);

for (const p of PLATFORMS) {
  write(`badges/${p.key}.json`, `${JSON.stringify({ schemaVersion: 1, label: `${p.name} downloads`, message: compact(totals[p.key]), color: p.color })}\n`);
}
write("badges/total.json", `${JSON.stringify({ schemaVersion: 1, label: "total downloads", message: compact(total), color: "3b5bdb" })}\n`);

const table = (cells) => `| ${cells.join(" | ")} |`;
const recent = history.slice(-30).reverse().map((line) => table(line.split(",")));
write(
  "DOWNLOADS.md",
  [
    "# Download stats",
    "",
    `Downloads of every [MangaBinder release](https://github.com/${repo}/releases) and of the`,
    `[\`${pypiPackage}\` package on PyPI](https://pypi.org/project/${pypiPackage}/), recorded every 6 hours by the`,
    `[Download stats workflow](https://github.com/${repo}/actions/workflows/download-stats.yml). As of ${today}.`,
    "",
    "## Totals",
    "",
    table(["Platform", "Downloads"]),
    table(["---", "---:"]),
    ...PLATFORMS.map((p) => table([p.name, totals[p.key].toLocaleString("en")])),
    table(["**All**", `**${total.toLocaleString("en")}**`]),
    "",
    `Python (pip) is ${pypiTotal.toLocaleString("en")} installs from PyPI (excluding mirrors, from pypistats.org)`,
    "plus the wheel and sdist downloaded from GitHub releases.",
    "",
    "## GitHub releases",
    "",
    table(["Release", "Published", ...PLATFORMS.map((p) => p.name), "Total"]),
    table(["---", "---", ...PLATFORMS.map(() => "---:"), "---:"]),
    ...rows.map((r) =>
      table([`[${r.tag}](${r.url})`, r.date, ...PLATFORMS.map((p) => r.counts[p.key].toLocaleString("en")), Object.values(r.counts).reduce((a, b) => a + b, 0).toLocaleString("en")]),
    ),
    "",
    "## Last 30 days (cumulative)",
    "",
    table(["Date", ...PLATFORMS.map((p) => p.name), "Total"]),
    table(["---", ...PLATFORMS.map(() => "---:"), "---:"]),
    ...recent,
    "",
    "Full daily history: [history.csv](history.csv). PyPI per day: [pypi-daily.csv](pypi-daily.csv).",
    "",
  ].join("\n"),
);

// --- Commit --------------------------------------------------------------------------------------
git("-C", dir, "add", "--all");
if (!git("-C", dir, "status", "--porcelain")) {
  console.log(`No change (${total} downloads).`);
} else {
  git("-C", dir, "commit", "--quiet", "-m", `Download stats ${today}: ${total} total`);
  git("-C", dir, "push", "--quiet", "origin", `HEAD:refs/heads/${branch}`);
  console.log(`Recorded ${total} downloads (${PLATFORMS.map((p) => `${p.name} ${totals[p.key]}`).join(", ")}).`);
}
