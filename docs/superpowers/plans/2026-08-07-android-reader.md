# 佛典白话阅读器 (Android) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship an Android APK that reads Buddhist scriptures in modern Chinese, where every passage has three pre-generated translation variants the reader can switch between, fed by an offline Node pipeline that publishes JSON to an EC2 host.

**Architecture:** Three pieces. The Node pipeline (`tools/pipeline/`) cleans CBETA text, chunks it into frozen-ID passages, invokes the local Codex CLI three times per chunk (once per style), and publishes `manifest.json` + `sutras/<slug>.json` — rsynced to EC2 *and* copied into the app's assets as an offline seed. nginx on EC2 serves those files over HTTPS as static content; there is no API and no writes in v1. The Android app (Kotlin + Compose) loads the bundled seed on first launch, then syncs any sutra whose `content_version` advanced, storing content in Room and reader preferences in DataStore.

**Tech Stack:** Node 20 (ESM, Vitest) driving the Codex CLI; Kotlin 2.0 + Jetpack Compose, Room, DataStore, OkHttp, kotlinx.serialization; Gradle KTS; JDK 17.

**Supersedes:** `2026-08-06-buddhist-scripture-reader.md`. Its Tasks 1–3 (project scaffold, CBETA cleaner, deterministic chunker) are **already complete and committed** — do not redo them. Its Tasks 8–15 (CloudBase seeding, WeChat mini app) are void. This plan's Tasks 1–4 are the surviving pipeline tasks from that plan, renumbered.

## Global Constraints

- **Node side:** Node 20+. ESM only (`"type": "module"`). No TypeScript. Tests in `test/**/*.test.js` under Vitest.
- **Android side:** Kotlin 2.0.21, JDK 17, `compileSdk` 35, `targetSdk` 35, `minSdk` 26. Gradle Kotlin DSL (`.kts`), never Groovy.
- Translation runs through the locally installed **Codex CLI**, model `gpt-5.6-sol` (exact string — the bare `5.6-sol` is rejected by the server). Invocation:
  `codex exec -m gpt-5.6-sol --ignore-user-config --sandbox read-only --ephemeral --skip-git-repo-check -o <file> <prompt>`.
  Auth comes from the user's existing ChatGPT login; there is no API key and no per-token billing.
- **Chunk IDs are frozen.** Format `` `${sutra_slug}-${String(seq).padStart(4, "0")}` `` — e.g. `xinjing-0007`, `seq` 0-indexed. Once published, IDs and boundaries never change; re-chunking means a new sutra version, never an in-place edit.
- The three style keys are exactly `literal`, `plain`, `gloss`. They are JSON keys, Room column values, and DataStore values — they must match in every layer.
- The app never calls an LLM. No API keys or model credentials ship in the APK.
- All remote content is fetched over **HTTPS**. Cleartext HTTP stays blocked by the default network security config.
- Reading progress, per-chunk variant choices, and settings are local to the device. v1 writes nothing to the server.
- All Chinese UI copy is Simplified Chinese.
- Package name: `com.fojing.reader`.

---

## File Structure

```
package.json  vitest.config.js                  root: Node pipeline harness (exists)
tools/pipeline/
  src/clean.js          EXISTS   CBETA text → clean plain text
  src/chunk.js          EXISTS   clean text → frozen-ID chunk records
  src/styles.js                  three style personas + prompt scaffold
  src/translate.js               chunk records → batch requests → translations
  src/qa.js                      flag suspicious translations
  src/publish.js                 chunks + translations → manifest.json + sutras/*.json
  bin/chunk.js  bin/translate.js  bin/qa.js  bin/publish.js  bin/deploy.sh
  data/raw/<slug>.txt   data/sutras.json  data/glossary.json
  data/chunks.json               GENERATED, committed, frozen
  data/translations.json         GENERATED, committed
  dist/                          GENERATED deploy bundle, gitignored
test/                            Vitest: clean, chunk (exist), qa, publish
android/
  settings.gradle.kts  build.gradle.kts  gradle.properties
  app/build.gradle.kts
  app/src/main/AndroidManifest.xml
  app/src/main/assets/seed/manifest.json, sutras/<slug>.json
  app/src/main/java/com/fojing/reader/
    FojingApp.kt  MainActivity.kt
    data/model/Wire.kt              wire-format DTOs + parser
    data/local/Entities.kt  Daos.kt  FojingDatabase.kt
    data/local/ReaderPreferences.kt DataStore wrapper
    data/remote/ContentApi.kt       OkHttp + base URL
    data/seed/SeedSource.kt         reads bundled assets
    data/ScriptureRepository.kt     seed-then-sync policy, the UI's only seam
    ui/shelf/ShelfScreen.kt  ShelfViewModel.kt
    ui/reader/ReaderScreen.kt  ReaderViewModel.kt  VariantSheet.kt
    ui/settings/SettingsScreen.kt  SettingsViewModel.kt
    ui/theme/Theme.kt
  app/src/test/java/com/fojing/reader/    JVM unit tests
```

Boundaries that matter: `ScriptureRepository` is the single seam the UI talks to, so replacing the static host with a real API in v2 touches it and `data/remote/` only. `data/seed/` and `data/remote/` both emit the same wire DTOs, so one parser serves both. The pipeline knows nothing about Android; `bin/publish.js` writes files, and a separate script copies them.

---

### Task 1: Chunk CLI and frozen chunks.json

**Files:**
- Create: `tools/pipeline/data/sutras.json`
- Create: `tools/pipeline/data/raw/xinjing.txt`
- Create: `tools/pipeline/bin/chunk.js`
- Create: `tools/pipeline/data/chunks.json` (generated)

**Interfaces:**
- Consumes: `cleanText(raw) -> string` from `tools/pipeline/src/clean.js`; `chunkText({slug, text}) -> Array<{_id, sutra_slug, seq, original}>` from `tools/pipeline/src/chunk.js`. Both already exist and are tested.
- Produces: `tools/pipeline/data/chunks.json` — a flat array of chunk records across all sutras, committed and frozen from this point.

- [ ] **Step 1: Create the sutra metadata and source text**

Create `tools/pipeline/data/sutras.json`:

```json
[
  {
    "slug": "xinjing",
    "title": "般若波罗蜜多心经",
    "cbeta_id": "T08n0251",
    "order": 1,
    "content_version": 1
  }
]
```

Create `tools/pipeline/data/raw/xinjing.txt` containing the CBETA text of 心经 (T08n0251, 玄奘 translation). Plain UTF-8. CBETA line markers and `[n]` notes may be left in — `cleanText` strips them.

- [ ] **Step 2: Write the CLI**

Create `tools/pipeline/bin/chunk.js`:

```javascript
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { cleanText } from "../src/clean.js";
import { chunkText } from "../src/chunk.js";

const here = dirname(fileURLToPath(import.meta.url));
const dataDir = join(here, "..", "data");

const sutras = JSON.parse(readFileSync(join(dataDir, "sutras.json"), "utf8"));

const all = [];
for (const sutra of sutras) {
  const raw = readFileSync(join(dataDir, "raw", `${sutra.slug}.txt`), "utf8");
  const chunks = chunkText({ slug: sutra.slug, text: cleanText(raw) });
  console.log(`${sutra.slug}: ${chunks.length} chunks`);
  all.push(...chunks);
}

writeFileSync(join(dataDir, "chunks.json"), JSON.stringify(all, null, 2) + "\n");
console.log(`wrote ${all.length} chunks to data/chunks.json`);
```

- [ ] **Step 3: Run the CLI**

Run: `npm run chunk`
Expected: prints a per-sutra chunk count and writes `tools/pipeline/data/chunks.json`.

- [ ] **Step 4: Verify determinism**

Run: `npm run chunk && git diff --exit-code tools/pipeline/data/chunks.json`
Expected: exit code 0 — re-running is byte-identical. If this fails, stop; do not proceed with a non-deterministic chunker.

- [ ] **Step 5: Commit**

```bash
git add tools/pipeline/bin/chunk.js tools/pipeline/data/
git commit -m "feat(pipeline): add chunk CLI and freeze xinjing chunks"
```

---

### Task 2: Style personas and prompt scaffold

**Files:**
- Create: `tools/pipeline/src/styles.js`
- Create: `tools/pipeline/data/glossary.json`

**Interfaces:**
- Consumes: nothing.
- Produces:
  - `STYLES: Array<{ key: "literal"|"plain"|"gloss", name: string, persona: string }>`
  - `buildSystemPrompt(style, glossary) -> string`
  - `buildUserPrompt({ prev, current, next }) -> string`

The system prompt is identical for every chunk within a style, which makes it a stable cacheable prefix. The glossary is what keeps terminology consistent — without it one chunk renders 般若 as 智慧 and the next as 般若智.

- [ ] **Step 1: Create the glossary**

Create `tools/pipeline/data/glossary.json`:

```json
{
  "般若": "智慧",
  "波罗蜜多": "到彼岸",
  "五蕴": "构成身心的五种要素",
  "色": "物质现象",
  "受想行识": "感受、思想、意志、意识",
  "舍利子": "舍利子(佛陀弟子的名字)",
  "阿耨多罗三藐三菩提": "无上正等正觉",
  "涅槃": "涅槃(彻底的寂静与解脱)"
}
```

- [ ] **Step 2: Write the styles module**

Create `tools/pipeline/src/styles.js`:

```javascript
export const STYLES = [
  {
    key: "literal",
    name: "直译严谨",
    persona:
      "你的风格是直译严谨:紧贴原文语序与结构,尽量一一对应,不增补原文没有的内容,只在现代汉语无法直接对应时才作最小改写。",
  },
  {
    key: "plain",
    name: "白话流畅",
    persona:
      "你的风格是白话流畅:以现代汉语的自然表达为先,可以调整语序、拆分长句,让没有佛学背景的读者一读就懂。不增加原文没有的义理解释。",
  },
  {
    key: "gloss",
    name: "解释加注",
    persona:
      "你的风格是解释加注:在流畅白话的基础上,对专有名词、典故、隐含前提用括号作简短说明。注解要短,每处不超过十五字,不要展开长篇义理。",
  },
];

export function buildSystemPrompt(style, glossary) {
  const terms = Object.entries(glossary)
    .map(([term, rendering]) => `${term} → ${rendering}`)
    .join("\n");

  return [
    "你是佛典白话翻译者,把文言佛经翻译成现代汉语。",
    "",
    style.persona,
    "",
    "统一译名表(遇到左边的词,一律译作右边的说法,以保证全经一致):",
    terms,
    "",
    "规则:",
    "- 只翻译标记为【本段】的内容。前后文只是上下文,不要翻译、不要复述。",
    "- 只输出译文正文。不要任何前言、解释、标题或标记。",
    "- 保留原文的段落感,不要合并或拆散成完全不同的结构。",
  ].join("\n");
}

export function buildUserPrompt({ prev, current, next }) {
  const parts = [];
  if (prev) parts.push(`【上文】\n${prev}`);
  parts.push(`【本段】\n${current}`);
  if (next) parts.push(`【下文】\n${next}`);
  return parts.join("\n\n");
}
```

- [ ] **Step 3: Sanity-check the module loads**

Run: `node -e "import('./tools/pipeline/src/styles.js').then(m => console.log(m.STYLES.map(s => s.key)))"`
Expected: `[ 'literal', 'plain', 'gloss' ]`

- [ ] **Step 4: Commit**

```bash
git add tools/pipeline/src/styles.js tools/pipeline/data/glossary.json
git commit -m "feat(pipeline): add three style personas and term glossary"
```

---

### Task 3: Translation runner (Codex CLI)

**Files:**
- Create: `tools/pipeline/src/translate.js`
- Create: `tools/pipeline/bin/translate.js`
- Test: `test/translate.test.js`
- Modify: `package.json` (drop the unused `@anthropic-ai/sdk` dependency)

**Interfaces:**
- Consumes: `STYLES`, `buildSystemPrompt`, `buildUserPrompt` (Task 2); `data/chunks.json` (Task 1).
- Produces:
  - `buildJobs({ chunks, glossary }) -> Array<{ id, chunkId, style, prompt }>` — `id` is `` `${chunk._id}::${style.key}` ``
  - `translateAll({ jobs, existing, run, concurrency, now, retries }) -> Promise<{ translations, failures }>`
  - `MODEL`, `PROMPT_VERSION`
  - CLI writing `tools/pipeline/data/translations.json`

There is no batch API here — each job is one `codex exec` invocation, roughly 7–8 seconds. At ~300 chunks × 3 styles that is ~900 invocations: about two hours serial, about twenty minutes at six-way concurrency. Two properties follow from that and are requirements, not niceties:

- **Resumable.** A run that dies at job 600 must not redo the first 599. `translateAll` skips any job already present in `existing`, and the CLI loads `translations.json` as `existing` and writes it back incrementally.
- **Retried.** A single flaky invocation must not poison a two-hour run. Each job retries up to `retries` times before being recorded as a failure; failures never abort the run.

`run` is injected, which is what makes all of this unit-testable without spawning a single process.

- [ ] **Step 1: Write the failing test**

Create `test/translate.test.js`:

```javascript
import { describe, it, expect } from "vitest";
import { buildJobs, translateAll, MODEL, PROMPT_VERSION } from "../tools/pipeline/src/translate.js";

const chunks = [
  { _id: "x-0000", sutra_slug: "x", seq: 0, original: "甲。" },
  { _id: "x-0001", sutra_slug: "x", seq: 1, original: "乙。" },
];
const glossary = { 般若: "智慧" };

const NOW = () => "2026-08-07T00:00:00.000Z";

describe("buildJobs", () => {
  it("creates one job per chunk per style", () => {
    const jobs = buildJobs({ chunks, glossary });
    expect(jobs).toHaveLength(6);
    expect(new Set(jobs.map((j) => j.style))).toEqual(new Set(["literal", "plain", "gloss"]));
  });

  it("ids each job as chunkId::style", () => {
    const jobs = buildJobs({ chunks, glossary });
    expect(jobs.map((j) => j.id)).toContain("x-0000::plain");
  });

  it("includes the neighbouring chunks as context in the prompt", () => {
    const jobs = buildJobs({ chunks, glossary });
    const second = jobs.find((j) => j.id === "x-0001::plain");
    expect(second.prompt).toContain("【上文】");
    expect(second.prompt).toContain("甲。");
    expect(second.prompt).toContain("【本段】");
  });

  it("omits the context markers at the corpus edges", () => {
    const jobs = buildJobs({ chunks, glossary });
    const first = jobs.find((j) => j.id === "x-0000::plain");
    expect(first.prompt).not.toContain("【上文】");
    expect(first.prompt).toContain("【下文】");
  });

  it("carries the glossary into every prompt", () => {
    const jobs = buildJobs({ chunks, glossary });
    for (const job of jobs) expect(job.prompt).toContain("般若 → 智慧");
  });
});

describe("translateAll", () => {
  it("returns one record per job with provenance fields", async () => {
    const jobs = buildJobs({ chunks, glossary });
    const { translations, failures } = await translateAll({
      jobs,
      run: async () => "译文",
      now: NOW,
    });

    expect(failures).toEqual([]);
    expect(translations).toHaveLength(6);
    expect(translations[0]).toMatchObject({
      style: expect.any(String),
      text: "译文",
      model: MODEL,
      prompt_version: PROMPT_VERSION,
      created_at: "2026-08-07T00:00:00.000Z",
    });
  });

  it("skips jobs already present in existing, and keeps them in the output", async () => {
    const jobs = buildJobs({ chunks, glossary });
    const existing = [{ _id: "x-0000::plain", chunk_id: "x-0000", style: "plain", text: "旧译文" }];
    const seen = [];

    const { translations } = await translateAll({
      jobs,
      existing,
      run: async (prompt, job) => {
        seen.push(job.id);
        return "新译文";
      },
      now: NOW,
    });

    expect(seen).not.toContain("x-0000::plain");
    expect(seen).toHaveLength(5);
    expect(translations.find((t) => t._id === "x-0000::plain").text).toBe("旧译文");
    expect(translations).toHaveLength(6);
  });

  it("retries a failing job and succeeds on a later attempt", async () => {
    let attempts = 0;
    const { translations, failures } = await translateAll({
      jobs: [{ id: "a::plain", chunkId: "a", style: "plain", prompt: "p" }],
      run: async () => {
        attempts++;
        if (attempts < 3) throw new Error("codex blew up");
        return "终于成功";
      },
      retries: 3,
      now: NOW,
    });

    expect(attempts).toBe(3);
    expect(failures).toEqual([]);
    expect(translations[0].text).toBe("终于成功");
  });

  it("records a failure after exhausting retries without aborting the run", async () => {
    const { translations, failures } = await translateAll({
      jobs: [
        { id: "bad::plain", chunkId: "bad", style: "plain", prompt: "p" },
        { id: "good::plain", chunkId: "good", style: "plain", prompt: "p" },
      ],
      run: async (prompt, job) => {
        if (job.id.startsWith("bad")) throw new Error("always fails");
        return "好";
      },
      retries: 2,
      now: NOW,
    });

    expect(failures.map((f) => f.id)).toEqual(["bad::plain"]);
    expect(translations.map((t) => t._id)).toEqual(["good::plain"]);
  });

  it("treats an empty response as a failure rather than storing a blank translation", async () => {
    const { translations, failures } = await translateAll({
      jobs: [{ id: "a::plain", chunkId: "a", style: "plain", prompt: "p" }],
      run: async () => "   ",
      retries: 1,
      now: NOW,
    });

    expect(translations).toEqual([]);
    expect(failures).toHaveLength(1);
  });

  it("never exceeds the configured concurrency", async () => {
    let inFlight = 0;
    let peak = 0;
    const jobs = Array.from({ length: 20 }, (_, i) => ({
      id: `c${i}::plain`, chunkId: `c${i}`, style: "plain", prompt: "p",
    }));

    await translateAll({
      jobs,
      concurrency: 4,
      now: NOW,
      run: async () => {
        inFlight++;
        peak = Math.max(peak, inFlight);
        await new Promise((r) => setTimeout(r, 5));
        inFlight--;
        return "好";
      },
    });

    expect(peak).toBeLessThanOrEqual(4);
    expect(peak).toBeGreaterThan(1);
  });

  it("reports progress through the onProgress callback", async () => {
    const jobs = buildJobs({ chunks, glossary });
    const events = [];
    await translateAll({
      jobs,
      run: async () => "译文",
      now: NOW,
      onProgress: (done, total) => events.push([done, total]),
    });
    expect(events).toHaveLength(6);
    expect(events.at(-1)).toEqual([6, 6]);
  });
});
```

- [ ] **Step 2: Run it to verify it fails**

Run: `npx vitest run test/translate.test.js`
Expected: FAIL — `Failed to resolve import "../tools/pipeline/src/translate.js"`.

- [ ] **Step 3: Write the implementation**

Create `tools/pipeline/src/translate.js`:

```javascript
import { STYLES, buildSystemPrompt, buildUserPrompt } from "./styles.js";

export const MODEL = "gpt-5.6-sol";
export const PROMPT_VERSION = 1;

/**
 * One job per (chunk, style). Codex takes a single prompt string, so the system
 * and user halves are concatenated here rather than sent as separate roles.
 */
export function buildJobs({ chunks, glossary }) {
  const bySutra = new Map();
  for (const chunk of chunks) {
    if (!bySutra.has(chunk.sutra_slug)) bySutra.set(chunk.sutra_slug, []);
    bySutra.get(chunk.sutra_slug).push(chunk);
  }

  const jobs = [];
  for (const style of STYLES) {
    const system = buildSystemPrompt(style, glossary);
    for (const list of bySutra.values()) {
      list.forEach((chunk, i) => {
        const user = buildUserPrompt({
          prev: list[i - 1]?.original ?? null,
          current: chunk.original,
          next: list[i + 1]?.original ?? null,
        });
        jobs.push({
          id: `${chunk._id}::${style.key}`,
          chunkId: chunk._id,
          style: style.key,
          prompt: `${system}\n\n---\n\n${user}`,
        });
      });
    }
  }
  return jobs;
}

/**
 * Runs every job through `run`, at most `concurrency` at a time.
 *
 * Jobs already present in `existing` are skipped and passed straight through, so
 * a run interrupted after hundreds of invocations resumes instead of restarting.
 * A job that keeps failing is recorded in `failures` and never aborts the run.
 */
export async function translateAll({
  jobs,
  existing = [],
  run,
  concurrency = 6,
  retries = 3,
  now = () => new Date().toISOString(),
  onProgress = null,
}) {
  const done = new Map(existing.map((t) => [t._id, t]));
  const pending = jobs.filter((job) => !done.has(job.id));

  const translations = [...done.values()];
  const failures = [];
  let completed = 0;
  let cursor = 0;

  async function worker() {
    while (cursor < pending.length) {
      const job = pending[cursor++];
      let lastError = null;

      for (let attempt = 1; attempt <= retries; attempt++) {
        try {
          const text = (await run(job.prompt, job)).trim();
          if (!text) throw new Error("empty response");
          translations.push({
            _id: job.id,
            chunk_id: job.chunkId,
            style: job.style,
            text,
            model: MODEL,
            prompt_version: PROMPT_VERSION,
            created_at: now(),
          });
          lastError = null;
          break;
        } catch (error) {
          lastError = error;
        }
      }

      if (lastError) failures.push({ id: job.id, error: String(lastError.message ?? lastError) });

      completed++;
      if (onProgress) onProgress(completed, pending.length);
    }
  }

  await Promise.all(
    Array.from({ length: Math.min(concurrency, pending.length) }, () => worker()),
  );

  return { translations, failures };
}
```

- [ ] **Step 4: Run the tests**

Run: `npx vitest run test/translate.test.js`
Expected: PASS — 12 tests.

- [ ] **Step 5: Write the CLI**

Create `tools/pipeline/bin/translate.js`:

```javascript
import { execFile } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { promisify } from "node:util";
import { buildJobs, translateAll, MODEL } from "../src/translate.js";

const execFileAsync = promisify(execFile);
const here = dirname(fileURLToPath(import.meta.url));
const dataDir = join(here, "..", "data");
const translationsPath = join(dataDir, "translations.json");

const onlySlug = process.argv[2] ?? null; // e.g. `npm run translate xinjing`

const read = (name) => JSON.parse(readFileSync(join(dataDir, name), "utf8"));

let existing = [];
try {
  existing = JSON.parse(readFileSync(translationsPath, "utf8"));
} catch {
  // First run — nothing to resume from.
}

let chunks = read("chunks.json");
if (onlySlug) chunks = chunks.filter((c) => c.sutra_slug === onlySlug);

const jobs = buildJobs({ chunks, glossary: read("glossary.json") });
const remaining = jobs.filter((j) => !existing.some((t) => t._id === j.id)).length;
console.log(`${jobs.length} jobs for ${chunks.length} chunks — ${remaining} to run`);

/** One `codex exec` per job. The reply is read from -o rather than parsed out of stdout. */
async function runCodex(prompt) {
  const dir = mkdtempSync(join(tmpdir(), "fojing-"));
  const outFile = join(dir, "out.txt");
  try {
    await execFileAsync(
      "codex",
      [
        "exec",
        "-m", MODEL,
        "--ignore-user-config",
        "--sandbox", "read-only",
        "--ephemeral",
        "--skip-git-repo-check",
        "-C", dir,
        "-o", outFile,
        prompt,
      ],
      { maxBuffer: 32 * 1024 * 1024 },
    );
    return readFileSync(outFile, "utf8");
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

const { translations, failures } = await translateAll({
  jobs,
  existing,
  run: runCodex,
  concurrency: Number(process.env.FOJING_CONCURRENCY ?? 6),
  onProgress: (done, total) => {
    if (done % 10 === 0 || done === total) console.log(`  ${done}/${total}`);
  },
});

// Sorted so re-runs produce a stable diff rather than reordering the whole file.
translations.sort((a, b) => a._id.localeCompare(b._id));
writeFileSync(translationsPath, JSON.stringify(translations, null, 2) + "\n");
console.log(`wrote ${translations.length} translations`);

if (failures.length > 0) {
  console.error(`${failures.length} failed — re-run to retry just these:`);
  for (const f of failures) console.error(`  ${f.id}: ${f.error}`);
  process.exitCode = 1;
}
```

- [ ] **Step 6: Drop the unused Anthropic dependency**

The scaffold installed `@anthropic-ai/sdk` for the superseded design. Nothing imports it now.

Run: `npm uninstall @anthropic-ai/sdk`
Then: `npm test`
Expected: the suite still passes.

- [ ] **Step 7: Run it on 心经 only**

Requires the Codex CLI logged in (`codex login status` reports a ChatGPT login). No API key.

Run: `npm run translate xinjing`
Expected: roughly 3× the 心经 chunk count of invocations at ~7s each, six at a time; progress every 10; writes `tools/pipeline/data/translations.json`. Re-running immediately should report `0 to run`.

- [ ] **Step 8: Read the output and judge it**

Open `translations.json` and read several chunks across all three styles. This is the project's viability gate: if the three variants are not meaningfully different and genuinely good, stop and iterate on `styles.js` and the glossary before translating anything else.

- [ ] **Step 9: Commit**

```bash
git add tools/pipeline/src/translate.js tools/pipeline/bin/translate.js test/translate.test.js tools/pipeline/data/translations.json package.json package-lock.json
git commit -m "feat(pipeline): add resumable Codex-backed translation runner"
```

---

### Task 4: QA flagging script

**Files:**
- Create: `tools/pipeline/src/qa.js`
- Create: `tools/pipeline/bin/qa.js`
- Test: `test/qa.test.js`

**Interfaces:**
- Consumes: `STYLES` (Task 2); `chunks.json`, `translations.json`, `glossary.json`.
- Produces: `flagTranslations({ chunks, translations, glossary }) -> Array<{ chunk_id, style, reason }>`

Three flags: a variant under 50% or over 250% of the median variant length for its chunk; a variant where a glossary source term survived untranslated; a chunk missing one of the three variants.

- [ ] **Step 1: Write the failing test**

Create `test/qa.test.js`:

```javascript
import { describe, it, expect } from "vitest";
import { flagTranslations } from "../tools/pipeline/src/qa.js";

const chunks = [{ _id: "x-0000", sutra_slug: "x", seq: 0, original: "般若。" }];
const glossary = { 般若: "智慧" };

const t = (style, text) => ({ chunk_id: "x-0000", style, text });

describe("flagTranslations", () => {
  it("flags a variant far shorter than its siblings", () => {
    const flags = flagTranslations({
      chunks,
      glossary,
      translations: [t("literal", "短"), t("plain", "一".repeat(40)), t("gloss", "一".repeat(40))],
    });
    expect(flags).toContainEqual({ chunk_id: "x-0000", style: "literal", reason: "length_outlier" });
  });

  it("flags a variant far longer than its siblings", () => {
    const flags = flagTranslations({
      chunks,
      glossary,
      translations: [t("literal", "一".repeat(10)), t("plain", "一".repeat(10)), t("gloss", "一".repeat(100))],
    });
    expect(flags).toContainEqual({ chunk_id: "x-0000", style: "gloss", reason: "length_outlier" });
  });

  it("flags an untranslated glossary term", () => {
    const flags = flagTranslations({
      chunks,
      glossary,
      translations: [t("literal", "般若"), t("plain", "智慧"), t("gloss", "智慧")],
    });
    expect(flags).toContainEqual({ chunk_id: "x-0000", style: "literal", reason: "untranslated_term:般若" });
  });

  it("flags a chunk missing a variant", () => {
    const flags = flagTranslations({
      chunks,
      glossary,
      translations: [t("literal", "智慧"), t("plain", "智慧")],
    });
    expect(flags).toContainEqual({ chunk_id: "x-0000", style: "gloss", reason: "missing" });
  });

  it("returns no flags for healthy translations", () => {
    const flags = flagTranslations({
      chunks,
      glossary,
      translations: [t("literal", "智慧啊"), t("plain", "智慧呀"), t("gloss", "智慧(般若)")],
    });
    expect(flags).toEqual([]);
  });
});
```

The last case matters: `gloss` legitimately contains 般若 inside a parenthetical, but the untranslated-term check fires only when the glossary's *rendering* is absent — so a variant containing both term and rendering is clean.

- [ ] **Step 2: Run it to verify it fails**

Run: `npx vitest run test/qa.test.js`
Expected: FAIL — `Failed to resolve import "../tools/pipeline/src/qa.js"`.

- [ ] **Step 3: Write the implementation**

Create `tools/pipeline/src/qa.js`:

```javascript
import { STYLES } from "./styles.js";

const SHORT_RATIO = 0.5;
const LONG_RATIO = 2.5;

function median(numbers) {
  const sorted = [...numbers].sort((a, b) => a - b);
  const mid = Math.floor(sorted.length / 2);
  return sorted.length % 2 === 0 ? (sorted[mid - 1] + sorted[mid]) / 2 : sorted[mid];
}

export function flagTranslations({ chunks, translations, glossary }) {
  const flags = [];
  const byChunk = new Map();
  for (const tr of translations) {
    if (!byChunk.has(tr.chunk_id)) byChunk.set(tr.chunk_id, []);
    byChunk.get(tr.chunk_id).push(tr);
  }

  for (const chunk of chunks) {
    const variants = byChunk.get(chunk._id) ?? [];
    const present = new Set(variants.map((v) => v.style));

    for (const style of STYLES) {
      if (!present.has(style.key)) {
        flags.push({ chunk_id: chunk._id, style: style.key, reason: "missing" });
      }
    }

    if (variants.length >= 2) {
      const mid = median(variants.map((v) => v.text.length));
      for (const v of variants) {
        const ratio = v.text.length / mid;
        if (ratio < SHORT_RATIO || ratio > LONG_RATIO) {
          flags.push({ chunk_id: chunk._id, style: v.style, reason: "length_outlier" });
        }
      }
    }

    for (const v of variants) {
      for (const [term, rendering] of Object.entries(glossary)) {
        if (chunk.original.includes(term) && v.text.includes(term) && !v.text.includes(rendering)) {
          flags.push({
            chunk_id: chunk._id,
            style: v.style,
            reason: `untranslated_term:${term}`,
          });
        }
      }
    }
  }
  return flags;
}
```

- [ ] **Step 4: Run the tests**

Run: `npx vitest run test/qa.test.js`
Expected: PASS — 5 tests passed.

- [ ] **Step 5: Write the CLI**

Create `tools/pipeline/bin/qa.js`:

```javascript
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { flagTranslations } from "../src/qa.js";

const here = dirname(fileURLToPath(import.meta.url));
const dataDir = join(here, "..", "data");
const read = (name) => JSON.parse(readFileSync(join(dataDir, name), "utf8"));

const flags = flagTranslations({
  chunks: read("chunks.json"),
  translations: read("translations.json"),
  glossary: read("glossary.json"),
});

if (flags.length === 0) {
  console.log("no flags — all translations look healthy");
} else {
  console.log(`${flags.length} flagged:`);
  for (const f of flags) console.log(`  ${f.chunk_id} [${f.style}] ${f.reason}`);
  process.exitCode = 1;
}
```

Run: `npm run qa`
Expected: a clean report, or a list of chunks to review by hand.

- [ ] **Step 6: Commit**

```bash
git add tools/pipeline/src/qa.js tools/pipeline/bin/qa.js test/qa.test.js
git commit -m "feat(pipeline): add translation QA flagging"
```

---

### Task 5: Publish bundle and deploy

**Files:**
- Create: `tools/pipeline/src/publish.js`
- Create: `tools/pipeline/bin/publish.js`
- Create: `tools/pipeline/bin/deploy.sh`
- Test: `test/publish.test.js`
- Modify: `package.json` (add `publish` and `deploy` scripts)
- Modify: `.gitignore` (ignore `tools/pipeline/dist/`)

**Interfaces:**
- Consumes: `sutras.json`, `chunks.json`, `translations.json`.
- Produces: `buildBundle({ sutras, chunks, translations }) -> { manifest, sutras: { [slug]: SutraDoc } }` where
  - `manifest = { schema: 1, sutras: [{ slug, title, order, chunk_count, content_version }] }`
  - `SutraDoc = { slug, content_version, chunks: [{ id, seq, original, translations: { literal?, plain?, gloss? } }] }`

This replaces the superseded plan's CloudBase seeding. The same emitted files serve two consumers: rsync to EC2, and a copy into the app's assets as the offline seed.

- [ ] **Step 1: Write the failing test**

Create `test/publish.test.js`:

```javascript
import { describe, it, expect } from "vitest";
import { buildBundle } from "../tools/pipeline/src/publish.js";

const sutras = [
  { slug: "x", title: "测试经", cbeta_id: "T00n0000", order: 1, content_version: 3 },
];
const chunks = [
  { _id: "x-0000", sutra_slug: "x", seq: 0, original: "甲。" },
  { _id: "x-0001", sutra_slug: "x", seq: 1, original: "乙。" },
];
const translations = [
  { chunk_id: "x-0000", style: "literal", text: "A" },
  { chunk_id: "x-0000", style: "plain", text: "B" },
  { chunk_id: "x-0000", style: "gloss", text: "C" },
  { chunk_id: "x-0001", style: "plain", text: "D" },
];

describe("buildBundle", () => {
  it("emits a manifest with per-sutra chunk counts and versions", () => {
    const { manifest } = buildBundle({ sutras, chunks, translations });
    expect(manifest.schema).toBe(1);
    expect(manifest.sutras).toEqual([
      { slug: "x", title: "测试经", order: 1, chunk_count: 2, content_version: 3 },
    ]);
  });

  it("nests translations under their chunk keyed by style", () => {
    const { sutras: docs } = buildBundle({ sutras, chunks, translations });
    expect(docs.x.chunks[0]).toEqual({
      id: "x-0000",
      seq: 0,
      original: "甲。",
      translations: { literal: "A", plain: "B", gloss: "C" },
    });
  });

  it("omits absent styles rather than emitting nulls", () => {
    const { sutras: docs } = buildBundle({ sutras, chunks, translations });
    expect(docs.x.chunks[1].translations).toEqual({ plain: "D" });
  });

  it("orders chunks by seq", () => {
    const shuffled = [chunks[1], chunks[0]];
    const { sutras: docs } = buildBundle({ sutras, chunks: shuffled, translations });
    expect(docs.x.chunks.map((c) => c.seq)).toEqual([0, 1]);
  });

  it("carries content_version onto the sutra document", () => {
    const { sutras: docs } = buildBundle({ sutras, chunks, translations });
    expect(docs.x.content_version).toBe(3);
  });

  it("ignores translations whose chunk is not in the corpus", () => {
    const stray = [...translations, { chunk_id: "x-9999", style: "plain", text: "Z" }];
    const { sutras: docs } = buildBundle({ sutras, chunks, translations: stray });
    expect(docs.x.chunks).toHaveLength(2);
  });
});
```

- [ ] **Step 2: Run it to verify it fails**

Run: `npx vitest run test/publish.test.js`
Expected: FAIL — `Failed to resolve import "../tools/pipeline/src/publish.js"`.

- [ ] **Step 3: Write the implementation**

Create `tools/pipeline/src/publish.js`:

```javascript
export const SCHEMA_VERSION = 1;

export function buildBundle({ sutras, chunks, translations }) {
  const byChunk = new Map();
  for (const tr of translations) {
    if (!byChunk.has(tr.chunk_id)) byChunk.set(tr.chunk_id, {});
    byChunk.get(tr.chunk_id)[tr.style] = tr.text;
  }

  const chunksBySutra = new Map();
  for (const chunk of chunks) {
    if (!chunksBySutra.has(chunk.sutra_slug)) chunksBySutra.set(chunk.sutra_slug, []);
    chunksBySutra.get(chunk.sutra_slug).push(chunk);
  }

  const docs = {};
  const manifestEntries = [];

  for (const sutra of sutras) {
    const list = [...(chunksBySutra.get(sutra.slug) ?? [])].sort((a, b) => a.seq - b.seq);

    docs[sutra.slug] = {
      slug: sutra.slug,
      content_version: sutra.content_version,
      chunks: list.map((chunk) => ({
        id: chunk._id,
        seq: chunk.seq,
        original: chunk.original,
        translations: byChunk.get(chunk._id) ?? {},
      })),
    };

    manifestEntries.push({
      slug: sutra.slug,
      title: sutra.title,
      order: sutra.order,
      chunk_count: list.length,
      content_version: sutra.content_version,
    });
  }

  return {
    manifest: { schema: SCHEMA_VERSION, sutras: manifestEntries },
    sutras: docs,
  };
}
```

- [ ] **Step 4: Run the tests**

Run: `npx vitest run test/publish.test.js`
Expected: PASS — 6 tests passed.

- [ ] **Step 5: Write the CLI**

Create `tools/pipeline/bin/publish.js`:

```javascript
import { mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { buildBundle } from "../src/publish.js";

const here = dirname(fileURLToPath(import.meta.url));
const dataDir = join(here, "..", "data");
const distDir = join(here, "..", "dist");
const seedDir = join(here, "..", "..", "..", "android", "app", "src", "main", "assets", "seed");

const read = (name) => JSON.parse(readFileSync(join(dataDir, name), "utf8"));

const bundle = buildBundle({
  sutras: read("sutras.json"),
  chunks: read("chunks.json"),
  translations: read("translations.json"),
});

// Write the same bundle to two places: dist/ is rsynced to the server,
// assets/seed/ ships inside the APK so a cold install works offline.
for (const target of [distDir, seedDir]) {
  rmSync(target, { recursive: true, force: true });
  mkdirSync(join(target, "sutras"), { recursive: true });
  writeFileSync(join(target, "manifest.json"), JSON.stringify(bundle.manifest) + "\n");
  for (const [slug, doc] of Object.entries(bundle.sutras)) {
    writeFileSync(join(target, "sutras", `${slug}.json`), JSON.stringify(doc) + "\n");
  }
  console.log(`wrote ${Object.keys(bundle.sutras).length} sutra(s) to ${target}`);
}
```

- [ ] **Step 6: Write the deploy script**

Create `tools/pipeline/bin/deploy.sh`:

```bash
#!/usr/bin/env bash
# Publish the content bundle to the EC2 host.
#
# Required environment:
#   FOJING_DEPLOY_HOST   ssh target, e.g. ubuntu@fojing.example.com
#   FOJING_DEPLOY_PATH   document root on the host, e.g. /var/www/fojing
#
# The host must serve that directory over HTTPS. Android blocks cleartext
# HTTP by default, so a plain http:// origin will fail at runtime.
set -euo pipefail

: "${FOJING_DEPLOY_HOST:?set FOJING_DEPLOY_HOST}"
: "${FOJING_DEPLOY_PATH:?set FOJING_DEPLOY_PATH}"

DIST="$(cd "$(dirname "$0")/.." && pwd)/dist"
[ -d "$DIST" ] || { echo "no dist/ — run 'npm run publish' first" >&2; exit 1; }

rsync -avz --delete "$DIST/" "$FOJING_DEPLOY_HOST:$FOJING_DEPLOY_PATH/"
echo "deployed to $FOJING_DEPLOY_HOST:$FOJING_DEPLOY_PATH"
```

Run: `chmod +x tools/pipeline/bin/deploy.sh`

- [ ] **Step 7: Wire up the scripts and gitignore**

In `package.json`, add to `scripts`:

```json
    "publish": "node tools/pipeline/bin/publish.js",
    "deploy": "bash tools/pipeline/bin/deploy.sh"
```

Append to `.gitignore`:

```
tools/pipeline/dist/
```

Note: `android/app/src/main/assets/seed/` is generated but **is** committed — it ships in the APK and must be present for a clean checkout to build.

- [ ] **Step 8: Run the publish step**

Run: `npm run publish`
Expected: writes `manifest.json` and `sutras/xinjing.json` into both `tools/pipeline/dist/` and `android/app/src/main/assets/seed/`. The android path will not exist until Task 6 — if this runs before Task 6, the directory is created anyway, which is fine.

- [ ] **Step 9: Commit**

```bash
git add tools/pipeline/src/publish.js tools/pipeline/bin/publish.js tools/pipeline/bin/deploy.sh test/publish.test.js package.json .gitignore
git commit -m "feat(pipeline): publish content bundle and deploy to EC2"
```

---

### Task 6: Android toolchain and Gradle scaffold

**Files:**
- Create: `android/settings.gradle.kts`, `android/build.gradle.kts`, `android/gradle.properties`
- Create: `android/app/build.gradle.kts`
- Create: `android/app/src/main/AndroidManifest.xml`
- Create: `android/app/src/main/java/com/fojing/reader/MainActivity.kt`
- Create: `android/app/src/main/java/com/fojing/reader/ui/theme/Theme.kt`
- Create: `android/app/src/test/java/com/fojing/reader/SmokeTest.kt`
- Modify: `.gitignore`

**Interfaces:**
- Consumes: nothing.
- Produces: a buildable, testable Android project. `./gradlew test` and `./gradlew assembleDebug` both succeed headlessly. Every later Android task depends on this.

- [ ] **Step 1: Install the toolchain — no sudo, no global config changes**

This machine has `mise` (already managing Node) but no JDK and no Gradle. Install both through mise, scoped to this project, rather than system-wide with `pacman` — no root required, and removing `mise.toml` fully reverts it.

Create `mise.toml` at the repository root:

```toml
[tools]
java = "temurin-17"
gradle = "8.11.1"
```

Then, from the repository root:

```bash
mise install
mise exec -- java -version   # expect openjdk 17.x
mise exec -- gradle --version
```

Next install the Android SDK command-line tools. These live outside the repo (they are ~1GB and machine-scoped, not project-scoped):

```bash
mkdir -p ~/android-sdk/cmdline-tools
cd ~/android-sdk/cmdline-tools
curl -fsSL -o tools.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
unzip -q tools.zip && rm tools.zip && mv cmdline-tools latest
cd -
export ANDROID_HOME="$HOME/android-sdk"
yes | mise exec -- "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --licenses
mise exec -- "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" \
  "platform-tools" "platforms;android-35" "build-tools;35.0.0"
```

**Do not modify `~/.bashrc` or any other file outside this repository.** Gradle finds the SDK through `android/local.properties`, which is the idiomatic mechanism and is already gitignored:

```bash
mkdir -p android
printf 'sdk.dir=%s/android-sdk\n' "$HOME" > android/local.properties
```

Verify: `mise exec -- "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --list_installed`
Expected: lists `platform-tools`, `platforms;android-35`, `build-tools;35.0.0`.

Every later Gradle command in this plan runs under mise, e.g. `mise exec -- ./gradlew test`.

- [ ] **Step 2: Write the Gradle configuration**

Create `android/settings.gradle.kts`:

```kotlin
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "fojing"
include(":app")
```

Create `android/build.gradle.kts`:

```kotlin
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21" apply false
    id("com.google.devtools.ksp") version "2.0.21-1.0.28" apply false
}
```

Create `android/gradle.properties`:

```properties
org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
android.useAndroidX=true
kotlin.code.style=official
```

Create `android/app/build.gradle.kts`:

```kotlin
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.fojing.reader"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.fojing.reader"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
```

- [ ] **Step 3: Write the app shell**

Create `android/app/src/main/AndroidManifest.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <uses-permission android:name="android.permission.INTERNET" />

    <application
        android:label="佛典白话"
        android:supportsRtl="false"
        android:theme="@style/Theme.Fojing">
        <activity
            android:name=".MainActivity"
            android:exported="true"
            android:theme="@style/Theme.Fojing">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
```

Create `android/app/src/main/res/values/themes.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <style name="Theme.Fojing" parent="android:Theme.Material.Light.NoActionBar" />
</resources>
```

Create `android/app/src/main/java/com/fojing/reader/ui/theme/Theme.kt`:

```kotlin
package com.fojing.reader.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Paper = Color(0xFFF7F5F0)
private val Ink = Color(0xFF23201B)
private val Accent = Color(0xFFB5854B)
private val Muted = Color(0xFF8A7F6D)

private val FojingColors = lightColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    background = Paper,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    onSurfaceVariant = Muted,
)

@Composable
fun FojingTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = FojingColors, content = content)
}
```

Create `android/app/src/main/java/com/fojing/reader/MainActivity.kt`:

```kotlin
package com.fojing.reader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.fojing.reader.ui.theme.FojingTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            FojingTheme {
                Surface {
                    Text("佛典白话")
                }
            }
        }
    }
}
```

- [ ] **Step 4: Write the smoke test**

Create `android/app/src/test/java/com/fojing/reader/SmokeTest.kt`:

```kotlin
package com.fojing.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class SmokeTest {
    @Test
    fun jvmTestHarnessRuns() {
        assertEquals(2, 1 + 1)
    }
}
```

- [ ] **Step 5: Generate the Gradle wrapper and build**

From `android/`:

```bash
mise exec -- gradle wrapper --gradle-version 8.11.1
mise exec -- ./gradlew test
mise exec -- ./gradlew assembleDebug
```

`gradle` itself comes from mise (Step 1) and is used only to generate the wrapper; every command after that goes through `./gradlew`.

Expected: `test` passes 1 test; `assembleDebug` produces `app/build/outputs/apk/debug/app-debug.apk`.

- [ ] **Step 6: Update .gitignore**

Append:

```
android/.gradle/
android/build/
android/app/build/
android/local.properties
*.apk
```

The Gradle wrapper files (`gradlew`, `gradlew.bat`, `gradle/wrapper/`) **are** committed.

- [ ] **Step 7: Commit**

```bash
git add android .gitignore
git commit -m "feat(android): scaffold Compose app with JVM test harness"
```

---

### Task 7: Wire-format models and parser

**Files:**
- Create: `android/app/src/main/java/com/fojing/reader/data/model/Wire.kt`
- Test: `android/app/src/test/java/com/fojing/reader/data/model/WireTest.kt`

**Interfaces:**
- Consumes: nothing.
- Produces:
  - `@Serializable data class Manifest(val schema: Int, val sutras: List<ManifestEntry>)`
  - `@Serializable data class ManifestEntry(val slug: String, val title: String, val order: Int, val chunkCount: Int, val contentVersion: Int)`
  - `@Serializable data class SutraDoc(val slug: String, val contentVersion: Int, val chunks: List<WireChunk>)`
  - `@Serializable data class WireChunk(val id: String, val seq: Int, val original: String, val translations: Map<String, String>)`
  - `object WireFormat { fun parseManifest(json: String): Manifest; fun parseSutra(json: String): SutraDoc }`

Both the bundled seed and the remote host emit this exact format, so one parser serves both sources. The JSON uses snake_case; Kotlin properties are camelCase, bridged with `@SerialName`.

- [ ] **Step 1: Write the failing test**

Create `android/app/src/test/java/com/fojing/reader/data/model/WireTest.kt`:

```kotlin
package com.fojing.reader.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WireTest {

    private val manifestJson = """
        {"schema":1,"sutras":[
          {"slug":"xinjing","title":"般若波罗蜜多心经","order":1,
           "chunk_count":12,"content_version":3}
        ]}
    """.trimIndent()

    private val sutraJson = """
        {"slug":"xinjing","content_version":3,"chunks":[
          {"id":"xinjing-0000","seq":0,"original":"甲。",
           "translations":{"literal":"A","plain":"B","gloss":"C"}},
          {"id":"xinjing-0001","seq":1,"original":"乙。",
           "translations":{"plain":"D"}}
        ]}
    """.trimIndent()

    @Test
    fun parsesManifestWithSnakeCaseFields() {
        val manifest = WireFormat.parseManifest(manifestJson)
        assertEquals(1, manifest.schema)
        assertEquals(1, manifest.sutras.size)
        val entry = manifest.sutras.first()
        assertEquals("xinjing", entry.slug)
        assertEquals("般若波罗蜜多心经", entry.title)
        assertEquals(12, entry.chunkCount)
        assertEquals(3, entry.contentVersion)
    }

    @Test
    fun parsesSutraDocumentAndItsChunks() {
        val doc = WireFormat.parseSutra(sutraJson)
        assertEquals("xinjing", doc.slug)
        assertEquals(3, doc.contentVersion)
        assertEquals(2, doc.chunks.size)
        assertEquals("xinjing-0000", doc.chunks[0].id)
        assertEquals("甲。", doc.chunks[0].original)
    }

    @Test
    fun keepsAllThreeStyleKeys() {
        val doc = WireFormat.parseSutra(sutraJson)
        assertEquals(mapOf("literal" to "A", "plain" to "B", "gloss" to "C"), doc.chunks[0].translations)
    }

    @Test
    fun toleratesAChunkMissingSomeStyles() {
        val doc = WireFormat.parseSutra(sutraJson)
        assertEquals(mapOf("plain" to "D"), doc.chunks[1].translations)
    }

    @Test
    fun ignoresUnknownFieldsSoTheServerCanAddThemLater() {
        val forwardCompatible = """
            {"schema":1,"generated_at":"2026-08-07T00:00:00Z","sutras":[
              {"slug":"x","title":"T","order":1,"chunk_count":0,
               "content_version":1,"future_field":42}
            ]}
        """.trimIndent()
        val manifest = WireFormat.parseManifest(forwardCompatible)
        assertEquals("x", manifest.sutras.first().slug)
    }

    @Test
    fun rejectsMalformedJson() {
        var threw = false
        try {
            WireFormat.parseManifest("{not json")
        } catch (e: Exception) {
            threw = true
        }
        assertTrue(threw)
    }
}
```

- [ ] **Step 2: Run it to verify it fails**

From `android/`: `./gradlew test --tests '*WireTest*'`
Expected: FAIL — unresolved reference `WireFormat`.

- [ ] **Step 3: Write the implementation**

Create `android/app/src/main/java/com/fojing/reader/data/model/Wire.kt`:

```kotlin
package com.fojing.reader.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Manifest(
    val schema: Int,
    val sutras: List<ManifestEntry>,
)

@Serializable
data class ManifestEntry(
    val slug: String,
    val title: String,
    val order: Int,
    @SerialName("chunk_count") val chunkCount: Int,
    @SerialName("content_version") val contentVersion: Int,
)

@Serializable
data class SutraDoc(
    val slug: String,
    @SerialName("content_version") val contentVersion: Int,
    val chunks: List<WireChunk>,
)

@Serializable
data class WireChunk(
    val id: String,
    val seq: Int,
    val original: String,
    val translations: Map<String, String> = emptyMap(),
)

object WireFormat {
    // ignoreUnknownKeys lets the server add fields without breaking older installs.
    private val json = Json { ignoreUnknownKeys = true }

    fun parseManifest(text: String): Manifest = json.decodeFromString(text)

    fun parseSutra(text: String): SutraDoc = json.decodeFromString(text)
}
```

- [ ] **Step 4: Run the tests**

From `android/`: `./gradlew test --tests '*WireTest*'`
Expected: PASS — 6 tests.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/fojing/reader/data/model android/app/src/test/java/com/fojing/reader/data/model
git commit -m "feat(android): add wire-format models and parser"
```

---

### Task 8: Room database

**Files:**
- Create: `android/app/src/main/java/com/fojing/reader/data/local/Entities.kt`
- Create: `android/app/src/main/java/com/fojing/reader/data/local/Daos.kt`
- Create: `android/app/src/main/java/com/fojing/reader/data/local/FojingDatabase.kt`
- Modify: `android/app/build.gradle.kts` (add Room test dependencies)
- Test: `android/app/src/test/java/com/fojing/reader/data/local/DaoTest.kt`

**Interfaces:**
- Consumes: `SutraDoc`, `WireChunk` (Task 7).
- Produces:
  - Entities `SutraEntity(slug, title, order, chunkCount, contentVersion)`, `ChunkEntity(id, sutraSlug, seq, original)`, `TranslationEntity(chunkId, style, text)` (composite PK `chunkId`+`style`), `VariantChoiceEntity(chunkId, style)`
  - `ContentDao` with `observeSutras()`, `getContentVersion(slug)`, `replaceSutra(sutra, chunks, translations)`, `getChunks(slug)`, `getTranslations(slug)`
  - `ChoiceDao` with `observeChoices()`, `setChoice(chunkId, style)`, `clearChoices()`
  - `FojingDatabase` (version 1)

`replaceSutra` is a `@Transaction` so a partially downloaded sutra can never half-replace a good one.

- [ ] **Step 1: Add Room test dependencies**

In `android/app/build.gradle.kts`, add to `dependencies`:

```kotlin
    testImplementation("androidx.room:room-testing:2.6.1")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test:core:1.6.1")
```

And inside the `android { }` block:

```kotlin
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
```

- [ ] **Step 2: Write the failing test**

Create `android/app/src/test/java/com/fojing/reader/data/local/DaoTest.kt`:

```kotlin
package com.fojing.reader.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DaoTest {

    private lateinit var db: FojingDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            FojingDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun sutra(version: Int) =
        SutraEntity(slug = "x", title = "测试经", order = 1, chunkCount = 2, contentVersion = version)

    private val chunks = listOf(
        ChunkEntity(id = "x-0000", sutraSlug = "x", seq = 0, original = "甲。"),
        ChunkEntity(id = "x-0001", sutraSlug = "x", seq = 1, original = "乙。"),
    )

    private val translations = listOf(
        TranslationEntity(chunkId = "x-0000", style = "literal", text = "A"),
        TranslationEntity(chunkId = "x-0000", style = "plain", text = "B"),
        TranslationEntity(chunkId = "x-0001", style = "plain", text = "D"),
    )

    @Test
    fun replaceSutraStoresContentAndItIsReadBack() = runTest {
        db.contentDao().replaceSutra(sutra(1), chunks, translations)

        assertEquals(1, db.contentDao().getContentVersion("x"))
        assertEquals(listOf("x-0000", "x-0001"), db.contentDao().getChunks("x").map { it.id })
        assertEquals(3, db.contentDao().getTranslations("x").size)
    }

    @Test
    fun getContentVersionIsNullForAnUnknownSutra() = runTest {
        assertNull(db.contentDao().getContentVersion("nope"))
    }

    @Test
    fun getChunksComeBackOrderedBySeq() = runTest {
        db.contentDao().replaceSutra(sutra(1), chunks.reversed(), translations)
        assertEquals(listOf(0, 1), db.contentDao().getChunks("x").map { it.seq })
    }

    @Test
    fun replaceSutraRemovesChunksThatNoLongerExist() = runTest {
        db.contentDao().replaceSutra(sutra(1), chunks, translations)
        db.contentDao().replaceSutra(sutra(2), listOf(chunks[0]), listOf(translations[0]))

        assertEquals(2, db.contentDao().getContentVersion("x"))
        assertEquals(listOf("x-0000"), db.contentDao().getChunks("x").map { it.id })
        assertEquals(1, db.contentDao().getTranslations("x").size)
    }

    @Test
    fun observeSutrasEmitsInOrderColumnOrder() = runTest {
        db.contentDao().replaceSutra(
            SutraEntity("b", "乙经", order = 2, chunkCount = 0, contentVersion = 1),
            emptyList(), emptyList(),
        )
        db.contentDao().replaceSutra(
            SutraEntity("a", "甲经", order = 1, chunkCount = 0, contentVersion = 1),
            emptyList(), emptyList(),
        )
        assertEquals(listOf("a", "b"), db.contentDao().observeSutras().first().map { it.slug })
    }

    @Test
    fun choicesRoundTripAndClear() = runTest {
        db.choiceDao().setChoice("x-0000", "gloss")
        assertEquals(mapOf("x-0000" to "gloss"), db.choiceDao().observeChoices().first().associate { it.chunkId to it.style })

        db.choiceDao().setChoice("x-0000", "plain")
        assertEquals(mapOf("x-0000" to "plain"), db.choiceDao().observeChoices().first().associate { it.chunkId to it.style })

        db.choiceDao().clearChoices()
        assertEquals(emptyList<VariantChoiceEntity>(), db.choiceDao().observeChoices().first())
    }
}
```

- [ ] **Step 3: Run it to verify it fails**

From `android/`: `./gradlew test --tests '*DaoTest*'`
Expected: FAIL — unresolved references to the entities and database.

- [ ] **Step 4: Write the entities**

Create `android/app/src/main/java/com/fojing/reader/data/local/Entities.kt`:

```kotlin
package com.fojing.reader.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sutra")
data class SutraEntity(
    @PrimaryKey val slug: String,
    val title: String,
    val order: Int,
    val chunkCount: Int,
    val contentVersion: Int,
)

@Entity(tableName = "chunk")
data class ChunkEntity(
    @PrimaryKey val id: String,
    val sutraSlug: String,
    val seq: Int,
    val original: String,
)

@Entity(tableName = "translation", primaryKeys = ["chunkId", "style"])
data class TranslationEntity(
    val chunkId: String,
    val style: String,
    val text: String,
)

@Entity(tableName = "variant_choice")
data class VariantChoiceEntity(
    @PrimaryKey val chunkId: String,
    val style: String,
)
```

- [ ] **Step 5: Write the DAOs and database**

Create `android/app/src/main/java/com/fojing/reader/data/local/Daos.kt`:

```kotlin
package com.fojing.reader.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ContentDao {

    @Query("SELECT * FROM sutra ORDER BY `order` ASC")
    fun observeSutras(): Flow<List<SutraEntity>>

    @Query("SELECT contentVersion FROM sutra WHERE slug = :slug")
    suspend fun getContentVersion(slug: String): Int?

    @Query("SELECT * FROM chunk WHERE sutraSlug = :slug ORDER BY seq ASC")
    suspend fun getChunks(slug: String): List<ChunkEntity>

    @Query(
        "SELECT t.* FROM translation t " +
            "INNER JOIN chunk c ON c.id = t.chunkId WHERE c.sutraSlug = :slug"
    )
    suspend fun getTranslations(slug: String): List<TranslationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSutra(sutra: SutraEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChunks(chunks: List<ChunkEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTranslations(translations: List<TranslationEntity>)

    @Query("DELETE FROM translation WHERE chunkId IN (SELECT id FROM chunk WHERE sutraSlug = :slug)")
    suspend fun deleteTranslationsFor(slug: String)

    @Query("DELETE FROM chunk WHERE sutraSlug = :slug")
    suspend fun deleteChunksFor(slug: String)

    /**
     * Swaps a sutra's content wholesale. Runs in one transaction so a failed
     * download can never leave half of the old version and half of the new.
     */
    @Transaction
    suspend fun replaceSutra(
        sutra: SutraEntity,
        chunks: List<ChunkEntity>,
        translations: List<TranslationEntity>,
    ) {
        deleteTranslationsFor(sutra.slug)
        deleteChunksFor(sutra.slug)
        upsertSutra(sutra)
        insertChunks(chunks)
        insertTranslations(translations)
    }
}

@Dao
interface ChoiceDao {

    @Query("SELECT * FROM variant_choice")
    fun observeChoices(): Flow<List<VariantChoiceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setChoice(choice: VariantChoiceEntity)

    suspend fun setChoice(chunkId: String, style: String) =
        setChoice(VariantChoiceEntity(chunkId, style))

    @Query("DELETE FROM variant_choice")
    suspend fun clearChoices()
}
```

Create `android/app/src/main/java/com/fojing/reader/data/local/FojingDatabase.kt`:

```kotlin
package com.fojing.reader.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        SutraEntity::class,
        ChunkEntity::class,
        TranslationEntity::class,
        VariantChoiceEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class FojingDatabase : RoomDatabase() {

    abstract fun contentDao(): ContentDao
    abstract fun choiceDao(): ChoiceDao

    companion object {
        @Volatile private var instance: FojingDatabase? = null

        fun get(context: Context): FojingDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                FojingDatabase::class.java,
                "fojing.db",
            ).build().also { instance = it }
        }
    }
}
```

- [ ] **Step 6: Run the tests**

From `android/`: `./gradlew test --tests '*DaoTest*'`
Expected: PASS — 6 tests.

- [ ] **Step 7: Commit**

```bash
git add android/app/src/main/java/com/fojing/reader/data/local android/app/src/test/java/com/fojing/reader/data/local android/app/build.gradle.kts
git commit -m "feat(android): add Room database for content and variant choices"
```

---

### Task 9: Reader preferences (DataStore)

**Files:**
- Create: `android/app/src/main/java/com/fojing/reader/data/local/ReaderPreferences.kt`
- Test: `android/app/src/test/java/com/fojing/reader/data/local/ReaderPreferencesTest.kt`

**Interfaces:**
- Consumes: nothing.
- Produces:
  - `data class Settings(val fontSizeStep: Int = 2, val defaultStyle: String = "plain")`
  - `class ReaderPreferences(private val dataStore: DataStore<Preferences>)` with `observeSettings(): Flow<Settings>`, `setFontSizeStep(step: Int)`, `setDefaultStyle(style: String)`, `observeProgress(slug): Flow<Int>`, `setProgress(slug, seq)`, `clearProgress()`
  - `object Styles { const val LITERAL = "literal"; const val PLAIN = "plain"; const val GLOSS = "gloss"; val ALL = listOf(LITERAL, PLAIN, GLOSS); fun displayName(style: String): String }`

`fontSizeStep` is 1..4. `clearProgress()` clears reading positions only — settings survive, matching the settings screen's promise.

- [ ] **Step 1: Write the failing test**

Create `android/app/src/test/java/com/fojing/reader/data/local/ReaderPreferencesTest.kt`:

```kotlin
package com.fojing.reader.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReaderPreferencesTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun prefs(): ReaderPreferences {
        val store: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            produceFile = { File(tmp.newFolder(), "test.preferences_pb") },
        )
        return ReaderPreferences(store)
    }

    @Test
    fun defaultsAreReturnedWhenNothingIsStored() = runTest {
        val settings = prefs().observeSettings().first()
        assertEquals(2, settings.fontSizeStep)
        assertEquals(Styles.PLAIN, settings.defaultStyle)
    }

    @Test
    fun fontSizeRoundTrips() = runTest {
        val p = prefs()
        p.setFontSizeStep(4)
        assertEquals(4, p.observeSettings().first().fontSizeStep)
    }

    @Test
    fun defaultStyleRoundTripsIndependentlyOfFontSize() = runTest {
        val p = prefs()
        p.setDefaultStyle(Styles.GLOSS)
        val settings = p.observeSettings().first()
        assertEquals(Styles.GLOSS, settings.defaultStyle)
        assertEquals(2, settings.fontSizeStep)
    }

    @Test
    fun progressIsZeroForAnUnreadSutra() = runTest {
        assertEquals(0, prefs().observeProgress("xinjing").first())
    }

    @Test
    fun progressIsKeptSeparatelyPerSutra() = runTest {
        val p = prefs()
        p.setProgress("xinjing", 3)
        p.setProgress("jingang", 11)
        assertEquals(3, p.observeProgress("xinjing").first())
        assertEquals(11, p.observeProgress("jingang").first())
    }

    @Test
    fun clearProgressWipesPositionsButKeepsSettings() = runTest {
        val p = prefs()
        p.setProgress("xinjing", 5)
        p.setFontSizeStep(4)

        p.clearProgress()

        assertEquals(0, p.observeProgress("xinjing").first())
        assertEquals(4, p.observeSettings().first().fontSizeStep)
    }
}
```

- [ ] **Step 2: Run it to verify it fails**

From `android/`: `./gradlew test --tests '*ReaderPreferencesTest*'`
Expected: FAIL — unresolved reference `ReaderPreferences`.

- [ ] **Step 3: Write the implementation**

Create `android/app/src/main/java/com/fojing/reader/data/local/ReaderPreferences.kt`:

```kotlin
package com.fojing.reader.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

object Styles {
    const val LITERAL = "literal"
    const val PLAIN = "plain"
    const val GLOSS = "gloss"

    val ALL = listOf(LITERAL, PLAIN, GLOSS)

    fun displayName(style: String): String = when (style) {
        LITERAL -> "直译严谨"
        PLAIN -> "白话流畅"
        GLOSS -> "解释加注"
        else -> style
    }
}

data class Settings(
    val fontSizeStep: Int = 2,
    val defaultStyle: String = Styles.PLAIN,
)

class ReaderPreferences(private val dataStore: DataStore<Preferences>) {

    private val fontSizeKey = intPreferencesKey("font_size_step")
    private val defaultStyleKey = stringPreferencesKey("default_style")

    private fun progressKey(slug: String) = intPreferencesKey("progress_$slug")

    fun observeSettings(): Flow<Settings> = dataStore.data.map { prefs ->
        Settings(
            fontSizeStep = prefs[fontSizeKey] ?: 2,
            defaultStyle = prefs[defaultStyleKey] ?: Styles.PLAIN,
        )
    }

    suspend fun setFontSizeStep(step: Int) {
        dataStore.edit { it[fontSizeKey] = step.coerceIn(1, 4) }
    }

    suspend fun setDefaultStyle(style: String) {
        dataStore.edit { it[defaultStyleKey] = style }
    }

    fun observeProgress(slug: String): Flow<Int> =
        dataStore.data.map { it[progressKey(slug)] ?: 0 }

    suspend fun setProgress(slug: String, seq: Int) {
        dataStore.edit { it[progressKey(slug)] = seq }
    }

    /** Clears reading positions only — font size and default style survive. */
    suspend fun clearProgress() {
        dataStore.edit { prefs ->
            prefs.asMap().keys
                .filter { it.name.startsWith("progress_") }
                .forEach { prefs.remove(it) }
        }
    }
}
```

- [ ] **Step 4: Run the tests**

From `android/`: `./gradlew test --tests '*ReaderPreferencesTest*'`
Expected: PASS — 6 tests.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/fojing/reader/data/local/ReaderPreferences.kt android/app/src/test/java/com/fojing/reader/data/local/ReaderPreferencesTest.kt
git commit -m "feat(android): add DataStore-backed reader preferences"
```

---

### Task 10: Content sources and repository

**Files:**
- Create: `android/app/src/main/java/com/fojing/reader/data/ContentSource.kt`
- Create: `android/app/src/main/java/com/fojing/reader/data/remote/RemoteContentSource.kt`
- Create: `android/app/src/main/java/com/fojing/reader/data/seed/SeedContentSource.kt`
- Create: `android/app/src/main/java/com/fojing/reader/data/ScriptureRepository.kt`
- Test: `android/app/src/test/java/com/fojing/reader/data/ScriptureRepositoryTest.kt`

**Interfaces:**
- Consumes: `WireFormat`, `Manifest`, `SutraDoc` (Task 7); `ContentDao`, entities (Task 8).
- Produces:
  - `interface ContentSource { suspend fun manifest(): Manifest; suspend fun sutra(slug: String): SutraDoc }`
  - `class ScriptureRepository(dao, seed, remote)` with `observeSutras(): Flow<List<SutraEntity>>`, `suspend fun seedIfEmpty()`, `suspend fun sync(): SyncResult`, `suspend fun loadSutra(slug): LoadedSutra`
  - `data class SyncResult(val updated: List<String>, val failed: Boolean)`
  - `data class LoadedSutra(val chunks: List<ChunkEntity>, val translations: Map<String, Map<String, String>>)`

This is the seam the UI talks to. The sync policy lives here: seed on first run, then per-sutra version comparison against the remote manifest. A failed sync is non-fatal — existing content stays.

- [ ] **Step 1: Write the failing test**

Create `android/app/src/test/java/com/fojing/reader/data/ScriptureRepositoryTest.kt`:

```kotlin
package com.fojing.reader.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.fojing.reader.data.local.FojingDatabase
import com.fojing.reader.data.model.Manifest
import com.fojing.reader.data.model.ManifestEntry
import com.fojing.reader.data.model.SutraDoc
import com.fojing.reader.data.model.WireChunk
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private class FakeSource(
    // Named `manifestDoc`, not `manifest`, so it does not shadow the interface method.
    var manifestDoc: Manifest,
    var docs: Map<String, SutraDoc>,
    var failing: Boolean = false,
) : ContentSource {
    var manifestCalls = 0
    var sutraCalls = mutableListOf<String>()

    override suspend fun manifest(): Manifest {
        manifestCalls++
        if (failing) throw RuntimeException("network down")
        return manifestDoc
    }

    override suspend fun sutra(slug: String): SutraDoc {
        sutraCalls += slug
        if (failing) throw RuntimeException("network down")
        return docs.getValue(slug)
    }
}

private fun manifestOf(vararg entries: Pair<String, Int>) = Manifest(
    schema = 1,
    sutras = entries.mapIndexed { i, (slug, version) ->
        ManifestEntry(slug = slug, title = "T-$slug", order = i + 1, chunkCount = 1, contentVersion = version)
    },
)

private fun docOf(slug: String, version: Int, text: String) = SutraDoc(
    slug = slug,
    contentVersion = version,
    chunks = listOf(
        WireChunk(id = "$slug-0000", seq = 0, original = "原文", translations = mapOf("plain" to text)),
    ),
)

@RunWith(RobolectricTestRunner::class)
class ScriptureRepositoryTest {

    private lateinit var db: FojingDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            FojingDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun repo(seed: FakeSource, remote: FakeSource) =
        ScriptureRepository(db.contentDao(), seed, remote)

    @Test
    fun seedIfEmptyLoadsBundledContentOnFirstRun() = runTest {
        val seed = FakeSource(manifestOf("x" to 1), mapOf("x" to docOf("x", 1, "seeded")))
        val repo = repo(seed, FakeSource(manifestOf(), emptyMap()))

        repo.seedIfEmpty()

        assertEquals(1, db.contentDao().getContentVersion("x"))
        assertEquals("seeded", repo.loadSutra("x").translations.getValue("x-0000").getValue("plain"))
    }

    @Test
    fun seedIfEmptyIsANoOpWhenContentAlreadyExists() = runTest {
        val seed = FakeSource(manifestOf("x" to 1), mapOf("x" to docOf("x", 1, "seeded")))
        val repo = repo(seed, FakeSource(manifestOf(), emptyMap()))

        repo.seedIfEmpty()
        val callsAfterFirst = seed.manifestCalls
        repo.seedIfEmpty()

        assertEquals(callsAfterFirst, seed.manifestCalls)
    }

    @Test
    fun syncDownloadsOnlySutrasWhoseVersionAdvanced() = runTest {
        val seed = FakeSource(manifestOf("x" to 1, "y" to 1), mapOf(
            "x" to docOf("x", 1, "old-x"), "y" to docOf("y", 1, "old-y"),
        ))
        val remote = FakeSource(manifestOf("x" to 2, "y" to 1), mapOf(
            "x" to docOf("x", 2, "new-x"), "y" to docOf("y", 1, "old-y"),
        ))
        val repo = repo(seed, remote)
        repo.seedIfEmpty()

        val result = repo.sync()

        assertEquals(listOf("x"), result.updated)
        assertEquals(listOf("x"), remote.sutraCalls)
        assertEquals(2, db.contentDao().getContentVersion("x"))
        assertEquals("new-x", repo.loadSutra("x").translations.getValue("x-0000").getValue("plain"))
    }

    @Test
    fun syncAddsSutrasThatAreNewOnTheServer() = runTest {
        val seed = FakeSource(manifestOf("x" to 1), mapOf("x" to docOf("x", 1, "old-x")))
        val remote = FakeSource(manifestOf("x" to 1, "z" to 1), mapOf(
            "x" to docOf("x", 1, "old-x"), "z" to docOf("z", 1, "brand-new"),
        ))
        val repo = repo(seed, remote)
        repo.seedIfEmpty()

        val result = repo.sync()

        assertEquals(listOf("z"), result.updated)
        assertEquals(1, db.contentDao().getContentVersion("z"))
    }

    @Test
    fun aFailedSyncLeavesExistingContentIntact() = runTest {
        val seed = FakeSource(manifestOf("x" to 1), mapOf("x" to docOf("x", 1, "seeded")))
        val remote = FakeSource(manifestOf("x" to 5), emptyMap(), failing = true)
        val repo = repo(seed, remote)
        repo.seedIfEmpty()

        val result = repo.sync()

        assertTrue(result.failed)
        assertEquals(emptyList<String>(), result.updated)
        assertEquals(1, db.contentDao().getContentVersion("x"))
        assertEquals("seeded", repo.loadSutra("x").translations.getValue("x-0000").getValue("plain"))
    }

    @Test
    fun loadSutraReturnsChunksInSeqOrderWithTranslationsKeyedByChunkThenStyle() = runTest {
        val doc = SutraDoc(
            slug = "x",
            contentVersion = 1,
            chunks = listOf(
                WireChunk("x-0001", 1, "乙。", mapOf("plain" to "B")),
                WireChunk("x-0000", 0, "甲。", mapOf("literal" to "A", "plain" to "A2")),
            ),
        )
        val seed = FakeSource(manifestOf("x" to 1), mapOf("x" to doc))
        val repo = repo(seed, FakeSource(manifestOf(), emptyMap()))
        repo.seedIfEmpty()

        val loaded = repo.loadSutra("x")

        assertEquals(listOf(0, 1), loaded.chunks.map { it.seq })
        assertEquals(mapOf("literal" to "A", "plain" to "A2"), loaded.translations.getValue("x-0000"))
    }
}
```

- [ ] **Step 2: Run it to verify it fails**

From `android/`: `./gradlew test --tests '*ScriptureRepositoryTest*'`
Expected: FAIL — unresolved references `ContentSource`, `ScriptureRepository`.

- [ ] **Step 3: Write the source interface and implementations**

Create `android/app/src/main/java/com/fojing/reader/data/ContentSource.kt`:

```kotlin
package com.fojing.reader.data

import com.fojing.reader.data.model.Manifest
import com.fojing.reader.data.model.SutraDoc

/**
 * A place content can come from. The bundled seed and the remote host emit the
 * same wire format, so both implement this and the repository treats them alike.
 */
interface ContentSource {
    suspend fun manifest(): Manifest
    suspend fun sutra(slug: String): SutraDoc
}
```

Create `android/app/src/main/java/com/fojing/reader/data/seed/SeedContentSource.kt`:

```kotlin
package com.fojing.reader.data.seed

import android.content.Context
import com.fojing.reader.data.ContentSource
import com.fojing.reader.data.model.Manifest
import com.fojing.reader.data.model.SutraDoc
import com.fojing.reader.data.model.WireFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reads the copy of the content bundle that ships inside the APK. */
class SeedContentSource(private val context: Context) : ContentSource {

    private suspend fun read(path: String): String = withContext(Dispatchers.IO) {
        context.assets.open(path).bufferedReader().use { it.readText() }
    }

    override suspend fun manifest(): Manifest =
        WireFormat.parseManifest(read("seed/manifest.json"))

    override suspend fun sutra(slug: String): SutraDoc =
        WireFormat.parseSutra(read("seed/sutras/$slug.json"))
}
```

Create `android/app/src/main/java/com/fojing/reader/data/remote/RemoteContentSource.kt`:

```kotlin
package com.fojing.reader.data.remote

import com.fojing.reader.data.ContentSource
import com.fojing.reader.data.model.Manifest
import com.fojing.reader.data.model.SutraDoc
import com.fojing.reader.data.model.WireFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Fetches the content bundle from the static host. HTTPS only — Android blocks
 * cleartext by default and this app does not opt out.
 */
class RemoteContentSource(
    private val baseUrl: String,
    private val client: OkHttpClient = OkHttpClient(),
) : ContentSource {

    private suspend fun get(path: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("${baseUrl.trimEnd('/')}/$path").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $path")
            response.body?.string() ?: throw IOException("empty body for $path")
        }
    }

    override suspend fun manifest(): Manifest = WireFormat.parseManifest(get("manifest.json"))

    override suspend fun sutra(slug: String): SutraDoc = WireFormat.parseSutra(get("sutras/$slug.json"))
}
```

- [ ] **Step 4: Write the repository**

Create `android/app/src/main/java/com/fojing/reader/data/ScriptureRepository.kt`:

```kotlin
package com.fojing.reader.data

import com.fojing.reader.data.local.ChunkEntity
import com.fojing.reader.data.local.ContentDao
import com.fojing.reader.data.local.SutraEntity
import com.fojing.reader.data.local.TranslationEntity
import com.fojing.reader.data.model.ManifestEntry
import com.fojing.reader.data.model.SutraDoc
import kotlinx.coroutines.flow.Flow

data class SyncResult(val updated: List<String>, val failed: Boolean)

data class LoadedSutra(
    val chunks: List<ChunkEntity>,
    /** chunk id → (style → text) */
    val translations: Map<String, Map<String, String>>,
)

class ScriptureRepository(
    private val dao: ContentDao,
    private val seed: ContentSource,
    private val remote: ContentSource,
) {

    fun observeSutras(): Flow<List<SutraEntity>> = dao.observeSutras()

    /** First run only: load the bundled copy so the app is useful with no network. */
    suspend fun seedIfEmpty() {
        val manifest = seed.manifest()
        for (entry in manifest.sutras) {
            if (dao.getContentVersion(entry.slug) != null) continue
            store(entry, seed.sutra(entry.slug))
        }
    }

    /**
     * Compares the remote manifest against stored versions and downloads only what
     * advanced. Any failure is swallowed — the reader keeps whatever it already has.
     */
    suspend fun sync(): SyncResult {
        val updated = mutableListOf<String>()
        return try {
            val manifest = remote.manifest()
            for (entry in manifest.sutras) {
                val current = dao.getContentVersion(entry.slug)
                if (current != null && current >= entry.contentVersion) continue
                store(entry, remote.sutra(entry.slug))
                updated += entry.slug
            }
            SyncResult(updated, failed = false)
        } catch (e: Exception) {
            SyncResult(updated, failed = true)
        }
    }

    suspend fun loadSutra(slug: String): LoadedSutra {
        val chunks = dao.getChunks(slug)
        val translations = dao.getTranslations(slug)
            .groupBy { it.chunkId }
            .mapValues { (_, rows) -> rows.associate { it.style to it.text } }
        return LoadedSutra(chunks, translations)
    }

    private suspend fun store(entry: ManifestEntry, doc: SutraDoc) {
        val chunks = doc.chunks.map {
            ChunkEntity(id = it.id, sutraSlug = doc.slug, seq = it.seq, original = it.original)
        }
        val translations = doc.chunks.flatMap { chunk ->
            chunk.translations.map { (style, text) ->
                TranslationEntity(chunkId = chunk.id, style = style, text = text)
            }
        }
        dao.replaceSutra(
            SutraEntity(
                slug = doc.slug,
                title = entry.title,
                order = entry.order,
                chunkCount = doc.chunks.size,
                contentVersion = doc.contentVersion,
            ),
            chunks,
            translations,
        )
    }
}
```

- [ ] **Step 5: Run the tests**

From `android/`: `./gradlew test`
Expected: PASS — the full JVM suite, including 6 new repository tests.

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/fojing/reader/data android/app/src/test/java/com/fojing/reader/data
git commit -m "feat(android): add content sources and scripture repository"
```

---

### Task 11: Application wiring and shelf screen

**Files:**
- Create: `android/app/src/main/java/com/fojing/reader/FojingApp.kt`
- Create: `android/app/src/main/java/com/fojing/reader/AppContainer.kt`
- Create: `android/app/src/main/java/com/fojing/reader/ui/shelf/ShelfViewModel.kt`
- Create: `android/app/src/main/java/com/fojing/reader/ui/shelf/ShelfScreen.kt`
- Modify: `android/app/src/main/java/com/fojing/reader/MainActivity.kt`
- Modify: `android/app/src/main/AndroidManifest.xml` (register the Application class)

**Interfaces:**
- Consumes: `ScriptureRepository`, `ReaderPreferences`, `FojingDatabase` (Tasks 8–10).
- Produces:
  - `AppContainer` — manual dependency graph exposing `repository`, `preferences`, `choiceDao`
  - `ShelfViewModel` with `uiState: StateFlow<ShelfUiState>` and `refresh()`
  - `ShelfScreen(onOpenSutra: (slug: String, seq: Int) -> Unit, onOpenSettings: () -> Unit)`

Manual DI, not Hilt — the graph is four objects and a build-time annotation processor is not worth it.

- [ ] **Step 1: Write the container and application**

Create `android/app/src/main/java/com/fojing/reader/AppContainer.kt`:

```kotlin
package com.fojing.reader

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.datastore.core.DataStore
import com.fojing.reader.data.ScriptureRepository
import com.fojing.reader.data.local.FojingDatabase
import com.fojing.reader.data.local.ReaderPreferences
import com.fojing.reader.data.remote.RemoteContentSource
import com.fojing.reader.data.seed.SeedContentSource

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "reader")

/**
 * Base URL of the static content host. Must be HTTPS — Android blocks cleartext
 * by default and this app does not opt out.
 */
const val CONTENT_BASE_URL = "https://REPLACE_ME.example.com/"

class AppContainer(context: Context) {

    private val db = FojingDatabase.get(context)

    val repository = ScriptureRepository(
        dao = db.contentDao(),
        seed = SeedContentSource(context),
        remote = RemoteContentSource(CONTENT_BASE_URL),
    )

    val choiceDao = db.choiceDao()

    val preferences = ReaderPreferences(context.dataStore)
}
```

Create `android/app/src/main/java/com/fojing/reader/FojingApp.kt`:

```kotlin
package com.fojing.reader

import android.app.Application

class FojingApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
```

In `AndroidManifest.xml`, add `android:name=".FojingApp"` to the `<application>` element.

- [ ] **Step 2: Write the ViewModel**

Create `android/app/src/main/java/com/fojing/reader/ui/shelf/ShelfViewModel.kt`:

```kotlin
package com.fojing.reader.ui.shelf

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fojing.reader.data.ScriptureRepository
import com.fojing.reader.data.local.ReaderPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class ShelfRow(
    val slug: String,
    val title: String,
    val chunkCount: Int,
    val seq: Int,
    val started: Boolean,
) {
    val percent: Int = if (chunkCount == 0) 0 else ((seq + 1) * 100) / chunkCount
}

data class ShelfUiState(
    val rows: List<ShelfRow> = emptyList(),
    val loading: Boolean = true,
    val syncFailed: Boolean = false,
)

class ShelfViewModel(
    private val repository: ScriptureRepository,
    private val preferences: ReaderPreferences,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ShelfUiState())
    val uiState: StateFlow<ShelfUiState> = _uiState.asStateFlow()

    init {
        observeShelf()
        refresh()
    }

    private fun observeShelf() {
        viewModelScope.launch {
            repository.observeSutras().collect { sutras ->
                val rows = sutras.map { sutra ->
                    val seq = preferences.observeProgress(sutra.slug).first()
                    ShelfRow(
                        slug = sutra.slug,
                        title = sutra.title,
                        chunkCount = sutra.chunkCount,
                        seq = seq,
                        started = seq > 0,
                    )
                }
                _uiState.value = _uiState.value.copy(rows = rows, loading = false)
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            repository.seedIfEmpty()
            val result = repository.sync()
            _uiState.value = _uiState.value.copy(loading = false, syncFailed = result.failed)
        }
    }
}
```

- [ ] **Step 3: Write the screen**

Create `android/app/src/main/java/com/fojing/reader/ui/shelf/ShelfScreen.kt`:

```kotlin
package com.fojing.reader.ui.shelf

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun ShelfScreen(
    viewModel: ShelfViewModel,
    onOpenSutra: (String, Int) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("佛典白话", style = MaterialTheme.typography.headlineSmall)
            Text(
                "设置",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clickable(onClick = onOpenSettings),
            )
        }

        if (state.rows.isEmpty()) {
            Text(
                if (state.loading) "加载中…" else "暂无经文,请检查网络后重试",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(state.rows, key = { it.slug }) { row ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenSutra(row.slug, 0) },
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(row.title, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "共 ${row.chunkCount} 段",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        LinearProgressIndicator(
                            progress = { row.percent / 100f },
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        )
                        if (row.started) {
                            Text(
                                "继续阅读 · 第 ${row.seq + 1} 段",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .padding(top = 12.dp)
                                    .clickable { onOpenSutra(row.slug, row.seq) },
                            )
                        }
                    }
                }
            }
        }
    }
}
```

- [ ] **Step 4: Wire MainActivity to the shelf**

Replace `android/app/src/main/java/com/fojing/reader/MainActivity.kt`:

```kotlin
package com.fojing.reader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fojing.reader.ui.shelf.ShelfScreen
import com.fojing.reader.ui.shelf.ShelfViewModel
import com.fojing.reader.ui.theme.FojingTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as FojingApp).container

        setContent {
            FojingTheme {
                Surface {
                    val factory = remember {
                        object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                                ShelfViewModel(container.repository, container.preferences) as T
                        }
                    }
                    ShelfScreen(
                        viewModel = viewModel(factory = factory),
                        onOpenSutra = { _, _ -> },
                        onOpenSettings = { },
                    )
                }
            }
        }
    }
}
```

Navigation is stubbed here deliberately — Task 14 wires the real destinations once the reader and settings screens exist.

- [ ] **Step 5: Build and verify**

From `android/`: `./gradlew test assembleDebug`
Expected: the JVM suite still passes and the APK builds.

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/fojing/reader android/app/src/main/AndroidManifest.xml
git commit -m "feat(android): add app container and shelf screen"
```

---

### Task 12: Reader screen and variant sheet

**Files:**
- Create: `android/app/src/main/java/com/fojing/reader/ui/reader/ReaderViewModel.kt`
- Create: `android/app/src/main/java/com/fojing/reader/ui/reader/ReaderScreen.kt`
- Create: `android/app/src/main/java/com/fojing/reader/ui/reader/VariantSheet.kt`
- Test: `android/app/src/test/java/com/fojing/reader/ui/reader/VariantResolutionTest.kt`

**Interfaces:**
- Consumes: `ScriptureRepository`, `ChoiceDao`, `ReaderPreferences`, `Styles` (Tasks 8–10).
- Produces:
  - `fun resolveStyle(saved: String?, default: String, available: Set<String>): String` — pure, unit-tested
  - `ReaderViewModel` with `uiState: StateFlow<ReaderUiState>`, `chooseVariant(chunkId, style)`, `onVisibleChunkChanged(seq)`
  - `ReaderScreen(viewModel, onBack)`

The variant-resolution rule is pure and gets real tests. The Compose layer is verified by build plus hand testing on a device.

- [ ] **Step 1: Write the failing test**

Create `android/app/src/test/java/com/fojing/reader/ui/reader/VariantResolutionTest.kt`:

```kotlin
package com.fojing.reader.ui.reader

import com.fojing.reader.data.local.Styles
import org.junit.Assert.assertEquals
import org.junit.Test

class VariantResolutionTest {

    private val all = setOf(Styles.LITERAL, Styles.PLAIN, Styles.GLOSS)

    @Test
    fun savedChoiceWinsOverTheDefault() {
        assertEquals(Styles.GLOSS, resolveStyle(saved = Styles.GLOSS, default = Styles.PLAIN, available = all))
    }

    @Test
    fun defaultAppliesWhenNothingIsSaved() {
        assertEquals(Styles.PLAIN, resolveStyle(saved = null, default = Styles.PLAIN, available = all))
    }

    @Test
    fun fallsBackToTheDefaultWhenTheSavedStyleIsNotAvailable() {
        assertEquals(
            Styles.PLAIN,
            resolveStyle(saved = Styles.GLOSS, default = Styles.PLAIN, available = setOf(Styles.LITERAL, Styles.PLAIN)),
        )
    }

    @Test
    fun fallsBackToAnyAvailableStyleWhenNeitherSavedNorDefaultExists() {
        assertEquals(
            Styles.LITERAL,
            resolveStyle(saved = null, default = Styles.PLAIN, available = setOf(Styles.LITERAL)),
        )
    }

    @Test
    fun returnsTheDefaultWhenNothingIsAvailableAtAll() {
        assertEquals(Styles.PLAIN, resolveStyle(saved = null, default = Styles.PLAIN, available = emptySet()))
    }
}
```

- [ ] **Step 2: Run it to verify it fails**

From `android/`: `./gradlew test --tests '*VariantResolutionTest*'`
Expected: FAIL — unresolved reference `resolveStyle`.

- [ ] **Step 3: Write the ViewModel**

Create `android/app/src/main/java/com/fojing/reader/ui/reader/ReaderViewModel.kt`:

```kotlin
package com.fojing.reader.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fojing.reader.data.ScriptureRepository
import com.fojing.reader.data.local.ChoiceDao
import com.fojing.reader.data.local.ReaderPreferences
import com.fojing.reader.data.local.Styles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Which rendering a chunk shows: the reader's saved choice for that chunk, else
 * the global default, else whatever exists. Pure so it can be tested directly.
 */
fun resolveStyle(saved: String?, default: String, available: Set<String>): String = when {
    saved != null && saved in available -> saved
    default in available -> default
    else -> available.firstOrNull() ?: default
}

data class ReaderRow(
    val id: String,
    val seq: Int,
    val original: String,
    val text: String,
    val style: String,
    val modified: Boolean,
    val variants: Map<String, String>,
)

data class ReaderUiState(
    val title: String = "",
    val rows: List<ReaderRow> = emptyList(),
    val fontSizeSp: Int = 17,
    val startIndex: Int = 0,
    val currentSeq: Int = 0,
    val loading: Boolean = true,
)

private val FONT_STEPS_SP = listOf(15, 17, 19, 22)

class ReaderViewModel(
    private val slug: String,
    private val startSeq: Int,
    private val repository: ScriptureRepository,
    private val choiceDao: ChoiceDao,
    private val preferences: ReaderPreferences,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val settings = preferences.observeSettings().first()
            val loaded = repository.loadSutra(slug)
            val title = repository.observeSutras().first().firstOrNull { it.slug == slug }?.title ?: ""

            choiceDao.observeChoices().collect { choices ->
                val savedByChunk = choices.associate { it.chunkId to it.style }
                val rows = loaded.chunks.map { chunk ->
                    val variants = loaded.translations[chunk.id] ?: emptyMap()
                    val style = resolveStyle(
                        saved = savedByChunk[chunk.id],
                        default = settings.defaultStyle,
                        available = variants.keys,
                    )
                    ReaderRow(
                        id = chunk.id,
                        seq = chunk.seq,
                        original = chunk.original,
                        text = variants[style] ?: "(暂无译文)",
                        style = style,
                        modified = style != settings.defaultStyle,
                        variants = variants,
                    )
                }
                _uiState.value = ReaderUiState(
                    title = title,
                    rows = rows,
                    fontSizeSp = FONT_STEPS_SP.getOrElse(settings.fontSizeStep - 1) { 17 },
                    startIndex = startSeq,
                    currentSeq = startSeq,
                    loading = false,
                )
            }
        }
    }

    fun chooseVariant(chunkId: String, style: String) {
        viewModelScope.launch { choiceDao.setChoice(chunkId, style) }
    }

    fun onVisibleChunkChanged(seq: Int) {
        if (seq == _uiState.value.currentSeq) return
        _uiState.value = _uiState.value.copy(currentSeq = seq)
        viewModelScope.launch { preferences.setProgress(slug, seq) }
    }
}
```

- [ ] **Step 4: Write the variant sheet**

Create `android/app/src/main/java/com/fojing/reader/ui/reader/VariantSheet.kt`:

```kotlin
package com.fojing.reader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.fojing.reader.data.local.Styles

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VariantSheet(
    row: ReaderRow,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text("换个说法", style = MaterialTheme.typography.titleMedium)

            Text(
                "原文",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp),
            )
            Text(
                row.original,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            // Only styles that actually exist for this chunk are offered.
            Styles.ALL.filter { row.variants.containsKey(it) }.forEach { style ->
                val selected = style == row.style
                Column(
                    modifier = Modifier
                        .padding(top = 16.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable { onPick(style) }
                        .padding(12.dp),
                ) {
                    Text(
                        buildString {
                            append(if (selected) "● " else "○ ")
                            append(Styles.displayName(style))
                            if (selected) append("   (当前)")
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        row.variants.getValue(style),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }
}
```

- [ ] **Step 5: Write the reader screen**

Create `android/app/src/main/java/com/fojing/reader/ui/reader/ReaderScreen.kt`:

```kotlin
package com.fojing.reader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun ReaderScreen(viewModel: ReaderViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    var expandedOriginals by remember { mutableStateOf(setOf<String>()) }
    var sheetRowId by remember { mutableStateOf<String?>(null) }

    // Restore the saved position once the rows are in.
    LaunchedEffect(state.rows.isNotEmpty()) {
        if (state.rows.isNotEmpty() && state.startIndex > 0) {
            listState.scrollToItem(state.startIndex)
        }
    }

    // Report the topmost visible chunk so progress persists.
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .collect { index -> state.rows.getOrNull(index)?.let { viewModel.onVisibleChunkChanged(it.seq) } }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            ReaderHeader(title = state.title, onBack = onBack)

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
            ) {
                items(state.rows, key = { it.id }) { row ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp)
                            .then(
                                if (row.modified) Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(8.dp)
                                else Modifier
                            ),
                    ) {
                        Text(
                            row.text,
                            fontSize = state.fontSizeSp.sp,
                            lineHeight = (state.fontSizeSp * 1.9).sp,
                            modifier = Modifier.clickable { sheetRowId = row.id },
                        )

                        Text(
                            if (row.id in expandedOriginals) "⌃ 收起原文" else "⌄ 原文",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(top = 8.dp)
                                .clickable {
                                    expandedOriginals =
                                        if (row.id in expandedOriginals) expandedOriginals - row.id
                                        else expandedOriginals + row.id
                                },
                        )

                        if (row.id in expandedOriginals) {
                            Text(
                                row.original,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                }
            }
        }

        Text(
            "第 ${state.currentSeq + 1} / ${state.rows.size} 段",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
        )
    }

    sheetRowId?.let { id ->
        state.rows.firstOrNull { it.id == id }?.let { row ->
            VariantSheet(
                row = row,
                onPick = { style ->
                    viewModel.chooseVariant(row.id, style)
                    sheetRowId = null
                },
                onDismiss = { sheetRowId = null },
            )
        }
    }
}

@Composable
private fun ReaderHeader(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("‹", modifier = Modifier.clickable(onClick = onBack).padding(end = 12.dp))
        Text(title, fontWeight = FontWeight.SemiBold)
    }
}
```

- [ ] **Step 6: Run the tests and build**

From `android/`: `./gradlew test assembleDebug`
Expected: the full JVM suite passes (including 5 new resolution tests) and the APK builds.

- [ ] **Step 7: Commit**

```bash
git add android/app/src/main/java/com/fojing/reader/ui/reader android/app/src/test/java/com/fojing/reader/ui/reader
git commit -m "feat(android): add reader screen with per-chunk variant sheet"
```

---

### Task 13: Settings screen

**Files:**
- Create: `android/app/src/main/java/com/fojing/reader/ui/settings/SettingsViewModel.kt`
- Create: `android/app/src/main/java/com/fojing/reader/ui/settings/SettingsScreen.kt`

**Interfaces:**
- Consumes: `ReaderPreferences`, `Styles`, `ChoiceDao` (Tasks 8–9).
- Produces: `SettingsViewModel` with `settings: StateFlow<Settings>`, `setFontSize(step)`, `setDefaultStyle(style)`, `clearReadingData()`; `SettingsScreen(viewModel, onBack)`.

`clearReadingData()` clears reading positions **and** per-chunk variant choices, but leaves font size and default style — that is what the confirmation dialog promises.

- [ ] **Step 1: Write the ViewModel**

Create `android/app/src/main/java/com/fojing/reader/ui/settings/SettingsViewModel.kt`:

```kotlin
package com.fojing.reader.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fojing.reader.data.local.ChoiceDao
import com.fojing.reader.data.local.ReaderPreferences
import com.fojing.reader.data.local.Settings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val preferences: ReaderPreferences,
    private val choiceDao: ChoiceDao,
) : ViewModel() {

    val settings: StateFlow<Settings> = preferences.observeSettings()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings())

    fun setFontSize(step: Int) {
        viewModelScope.launch { preferences.setFontSizeStep(step) }
    }

    fun setDefaultStyle(style: String) {
        viewModelScope.launch { preferences.setDefaultStyle(style) }
    }

    /** Clears positions and per-chunk choices. Font size and default style survive. */
    fun clearReadingData() {
        viewModelScope.launch {
            preferences.clearProgress()
            choiceDao.clearChoices()
        }
    }
}
```

- [ ] **Step 2: Write the screen**

Create `android/app/src/main/java/com/fojing/reader/ui/settings/SettingsScreen.kt`:

```kotlin
package com.fojing.reader.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fojing.reader.data.local.Styles

@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("‹", modifier = Modifier.clickable(onClick = onBack).padding(end = 12.dp))
            Text("设置", style = MaterialTheme.typography.titleLarge)
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("字号", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    (1..4).forEach { step ->
                        val on = settings.fontSizeStep == step
                        Text(
                            step.toString(),
                            textAlign = TextAlign.Center,
                            color = if (on) Color.White else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (on) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.background
                                )
                                .clickable { viewModel.setFontSize(step) }
                                .padding(top = 12.dp),
                        )
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("默认译文风格", style = MaterialTheme.typography.titleMedium)
                Text(
                    "未单独选择的段落使用此风格",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Styles.ALL.forEach { style ->
                    val on = settings.defaultStyle == style
                    Text(
                        (if (on) "● " else "○ ") + Styles.displayName(style),
                        color = if (on) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.setDefaultStyle(style) }
                            .padding(vertical = 10.dp),
                    )
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
            Text(
                "清除阅读记录",
                color = Color(0xFFC0392B),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { confirming = true }
                    .padding(16.dp),
            )
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("清除阅读记录") },
            text = { Text("将清除全部阅读进度与逐段译文选择。字号与默认风格保留。") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearReadingData()
                    confirming = false
                }) { Text("清除", color = Color(0xFFC0392B)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text("取消") }
            },
        )
    }
}
```

- [ ] **Step 3: Build**

From `android/`: `./gradlew test assembleDebug`
Expected: suite passes, APK builds.

- [ ] **Step 4: Commit**

```bash
git add android/app/src/main/java/com/fojing/reader/ui/settings
git commit -m "feat(android): add settings screen"
```

---

### Task 14: Navigation and end-to-end APK verification

**Files:**
- Modify: `android/app/src/main/java/com/fojing/reader/MainActivity.kt`
- Modify: `android/app/build.gradle.kts` (add navigation-compose)

**Interfaces:**
- Consumes: all three screens and their ViewModels (Tasks 11–13).
- Produces: a navigable app — shelf → reader (with `slug` and `seq` arguments) → back, and shelf → settings → back.

- [ ] **Step 1: Add the navigation dependency**

In `android/app/build.gradle.kts`, add to `dependencies`:

```kotlin
    implementation("androidx.navigation:navigation-compose:2.8.4")
```

- [ ] **Step 2: Wire the graph**

Replace `android/app/src/main/java/com/fojing/reader/MainActivity.kt`:

```kotlin
package com.fojing.reader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.fojing.reader.ui.reader.ReaderScreen
import com.fojing.reader.ui.reader.ReaderViewModel
import com.fojing.reader.ui.settings.SettingsScreen
import com.fojing.reader.ui.settings.SettingsViewModel
import com.fojing.reader.ui.shelf.ShelfScreen
import com.fojing.reader.ui.shelf.ShelfViewModel
import com.fojing.reader.ui.theme.FojingTheme

/** Minimal factory so ViewModels can take constructor arguments without Hilt. */
private fun <VM : ViewModel> factoryOf(create: () -> VM) = object : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as FojingApp).container

        setContent {
            FojingTheme {
                Surface(modifier = Modifier) {
                    FojingNavHost(container)
                }
            }
        }
    }
}

@Composable
private fun FojingNavHost(container: AppContainer) {
    val nav = rememberNavController()

    NavHost(navController = nav, startDestination = "shelf") {

        composable("shelf") {
            ShelfScreen(
                viewModel = viewModel(
                    factory = factoryOf { ShelfViewModel(container.repository, container.preferences) },
                ),
                onOpenSutra = { slug, seq -> nav.navigate("reader/$slug/$seq") },
                onOpenSettings = { nav.navigate("settings") },
            )
        }

        composable(
            route = "reader/{slug}/{seq}",
            arguments = listOf(
                navArgument("slug") { type = NavType.StringType },
                navArgument("seq") { type = NavType.IntType },
            ),
        ) { entry ->
            val slug = entry.arguments?.getString("slug").orEmpty()
            val seq = entry.arguments?.getInt("seq") ?: 0
            ReaderScreen(
                viewModel = viewModel(
                    key = "reader-$slug",
                    factory = factoryOf {
                        ReaderViewModel(
                            slug = slug,
                            startSeq = seq,
                            repository = container.repository,
                            choiceDao = container.choiceDao,
                            preferences = container.preferences,
                        )
                    },
                ),
                onBack = { nav.popBackStack() },
            )
        }

        composable("settings") {
            SettingsScreen(
                viewModel = viewModel(
                    factory = factoryOf { SettingsViewModel(container.preferences, container.choiceDao) },
                ),
                onBack = { nav.popBackStack() },
            )
        }
    }
}
```

- [ ] **Step 3: Build the APK**

From `android/`: `./gradlew test assembleDebug`
Expected: suite passes; `app/build/outputs/apk/debug/app-debug.apk` exists.

- [ ] **Step 4: Install and verify on a device**

Connect a phone with USB debugging enabled (or use `adb connect` over the network), then:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Verify by hand:
- The shelf lists 心经 with a chunk count, on a device with no network (proves the bundled seed works).
- Opening it renders modern Chinese in one scroll; tapping `⌄ 原文` reveals the classical text for that chunk only.
- Tapping a passage opens the sheet with the original and every available variant; picking one changes that passage and marks it.
- Scrolling, backing out, and reopening resumes at the same passage.
- Settings: font size changes the reader's type size; changing 默认译文风格 changes passages with no explicit choice but leaves chosen ones alone; 清除阅读记录 resets progress and choices while keeping the font size.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/fojing/reader/MainActivity.kt android/app/build.gradle.kts
git commit -m "feat(android): wire navigation between shelf, reader, and settings"
```

---

### Task 15: Full corpus, deployment, and README

**Files:**
- Modify: `tools/pipeline/data/sutras.json`, `data/raw/<slug>.txt`
- Modify: `tools/pipeline/data/chunks.json`, `translations.json` (regenerated)
- Modify: `android/app/src/main/java/com/fojing/reader/AppContainer.kt` (real base URL)
- Create: `README.md`

**Interfaces:**
- Consumes: every pipeline CLI (Tasks 1, 3, 4, 5) and the built app.
- Produces: the shipping corpus, a live content host, and the operating instructions.

Do this only after the 心经 translations have been read and judged good (Task 3, Step 4).

- [ ] **Step 1: Add the remaining sutras**

Append entries to `tools/pipeline/data/sutras.json` and place matching CBETA source files in `tools/pipeline/data/raw/`. Keep `content_version: 1` for new sutras; bump it only when re-publishing changed content for a sutra already live.

- [ ] **Step 2: Chunk and verify nothing shifted**

Run: `npm run chunk`
Then: `git diff tools/pipeline/data/chunks.json | grep '^-' | grep '"_id"'`
Expected: no output. Any removed `_id` means existing chunks shifted, which orphans published translations and readers' saved choices — stop and fix before continuing.

- [ ] **Step 3: Translate, QA, publish**

```bash
npm run translate      # ~900 codex invocations; ~20 min at the default 6-way concurrency
npm run qa             # review every flagged chunk by hand
npm run publish        # writes dist/ and android/app/src/main/assets/seed/
```

`translate` is resumable and idempotent: if it dies partway, or reports failures at
the end, run it again and it picks up only what is missing.

- [ ] **Step 4: Set up the host and deploy**

On the EC2 box: install nginx, point a server block's root at the deploy path, and obtain a TLS certificate for the domain (`certbot --nginx`). **HTTPS is required** — Android blocks cleartext by default, so a bare `http://<ip>/` origin will fail at runtime with an opaque network error.

Then from the build machine:

```bash
export FOJING_DEPLOY_HOST=ubuntu@your.domain
export FOJING_DEPLOY_PATH=/var/www/fojing
npm run deploy
curl -fsS https://your.domain/manifest.json | head -c 200
```

Expected: the manifest comes back over HTTPS.

- [ ] **Step 5: Point the app at the host**

In `android/app/src/main/java/com/fojing/reader/AppContainer.kt`, replace `CONTENT_BASE_URL` with the real `https://your.domain/`.

Rebuild, reinstall, and verify the app picks up a content change: bump a sutra's `content_version` in `sutras.json`, edit one translation in `translations.json`, `npm run publish && npm run deploy`, then relaunch the app and confirm the passage updated without reinstalling.

- [ ] **Step 6: Write the README**

Create `README.md`:

````markdown
# 佛典白话 — Android

Buddhist scriptures rendered into modern Chinese, with three translation
variants per passage that readers can switch between.

Design: `docs/superpowers/specs/2026-08-07-android-reader-design.md`

## Layout

- `tools/pipeline/` — offline Node pipeline: clean → chunk → translate → QA → publish
- `android/` — the Android app (Kotlin + Jetpack Compose)
- `test/` — Vitest tests for the pipeline

## Pipeline

```bash
npm install
npm test

npm run chunk              # raw text → data/chunks.json (FROZEN once published)
npm run translate          # chunks → translations.json via the Codex CLI
npm run translate xinjing  # ...or one sutra at a time
npm run qa                 # flag suspicious translations for review
npm run publish            # → tools/pipeline/dist/ and the app's assets/seed/
npm run deploy             # rsync dist/ to the EC2 host
```

Translation shells out to the locally installed **Codex CLI** (`gpt-5.6-sol`),
authenticated by your existing ChatGPT login — there is no API key. Each passage
is one invocation of roughly 7 seconds, run six at a time; override with
`FOJING_CONCURRENCY`. The step is resumable: it skips anything already in
`translations.json`, so an interrupted run continues rather than restarting.

Environment: `FOJING_DEPLOY_HOST` and `FOJING_DEPLOY_PATH` for `deploy`.

**Chunk IDs are frozen.** Once published, chunk boundaries never change — they
are the join key for translations and readers' saved per-passage choices.
Re-chunking means a new sutra version, never an in-place edit.

## App

```bash
cd android
./gradlew test            # JVM unit tests — runs headless
./gradlew assembleDebug   # → app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Requires JDK 17 and an Android SDK with `platforms;android-35` and
`build-tools;35.0.0`. Set `ANDROID_HOME`.

The app ships a copy of the content bundle in `assets/seed/`, so a fresh
install works with no network, then syncs anything newer from the host.
Content is fetched over HTTPS only.

## Adding a sutra

1. Add an entry to `tools/pipeline/data/sutras.json`
2. Place the CBETA text at `tools/pipeline/data/raw/<slug>.txt`
3. `npm run chunk` — confirm no existing `_id` disappears from the diff
4. `npm run translate <slug> && npm run qa`
5. Review flagged chunks, then `npm run publish && npm run deploy`
6. Rebuild the APK so the bundled seed includes it

## Publishing a fixed translation

Bump that sutra's `content_version` in `sutras.json`, edit the text, then
`npm run publish && npm run deploy`. Installed apps pick it up on next launch —
no new APK required.
````

- [ ] **Step 7: Commit**

```bash
git add README.md tools/pipeline/data android/app/src/main/assets/seed android/app/src/main/java/com/fojing/reader/AppContainer.kt
git commit -m "feat: publish full corpus and document the project"
```

---

## Self-Review Notes

**Spec coverage.** Wire format → Tasks 5, 7. Room + DataStore storage → Tasks 8, 9. Seed-then-sync policy and the repository seam → Task 10. Shelf / reader / variant sheet / settings → Tasks 11–13. Navigation and device verification → Task 14. Pipeline (clean, chunk, personas, glossary, batch translation, QA, publish, deploy) → Tasks 1–5. Error-handling table → Task 10 (silent sync failure, transactional replace), Task 11 (empty state), Task 12 (missing variants filtered from the sheet), Task 9 (best-effort preference writes). Testing section → Tasks 4, 5 (Vitest), 6–10, 12 (JVM/Robolectric). TLS requirement → Tasks 5, 10, 15.

**Deliberately not covered by a task.** The spec's open questions — CBETA license terms, the host's domain, which sutras ship, and whether the seed carries the full corpus — are decisions rather than code. They gate Task 15 rather than being implemented by it.

**Compose UI has no automated tests.** Instrumented Compose tests need a device or emulator, which the build machine does not have. The pure logic underneath (variant resolution, sync policy, preferences, DAOs) is unit-tested; the Compose layer is verified by a successful build plus the hand checks in Task 14 Step 4. That is a deliberate trade, not an oversight.
