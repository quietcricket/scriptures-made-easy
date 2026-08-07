# 佛典白话阅读器 Implementation Plan

> **SUPERSEDED by `2026-08-07-android-reader.md`.** The WeChat mini app was
> abandoned (类目 approval unobtainable); the target is now an Android APK.
> Tasks 1–3 of this plan (project scaffold, CBETA cleaner, deterministic
> chunker) were completed and remain valid — the successor plan carries them
> forward. Tasks 8–15 are void.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a WeChat mini app that reads Buddhist scriptures in modern Chinese, where every chunk has three pre-generated translation variants the reader can switch between, plus an offline Node pipeline that produces those translations.

**Architecture:** Two separate halves. An offline Node pipeline (`tools/pipeline/`) cleans CBETA source text, chunks it into frozen-ID units, calls the Claude Message Batches API three times per chunk with three style personas, and seeds the results into CloudBase. A native WeChat mini app (`miniprogram/`) reads those collections directly (collections are public-read; no cloud functions), caches them in `wx.storage`, and stores reading progress and per-chunk variant choices locally.

**Tech Stack:** Node 20+ (ESM), Vitest, `@anthropic-ai/sdk`, WeChat 云开发 (CloudBase), native mini-app framework (no Taro/uni-app).

## Global Constraints

- Node 20 or newer. All JavaScript is ESM (`"type": "module"` in `package.json`). No TypeScript.
- Model for all translation calls: `claude-opus-5`. Exact string, no date suffix.
- **Chunk IDs are frozen.** Once `chunks.json` is committed, chunk `_id` values and boundaries are never changed. Re-chunking means a new sutra version, never an in-place edit.
- Chunk ID format: `` `${sutra_slug}-${String(seq).padStart(4, "0")}` `` — e.g. `xinjing-0007`. `seq` is 0-indexed.
- The three style keys are exactly `literal`, `plain`, `gloss`. Used as object keys, CloudBase field values, and `wx.storage` values — they must match everywhere.
- The mini app never calls an LLM API. No API keys ship in the mini-app bundle.
- CloudBase collections `sutras`, `chunks`, `translations` are configured 所有用户可读 in the 云开发控制台. No cloud functions in v1.
- Reading progress, variant choices, and settings are **local only** (`wx.storage`). Nothing in the app writes to CloudBase.
- All Chinese UI copy in the app uses Simplified Chinese.
- `ANTHROPIC_API_KEY` is read from the environment. Never write a key into a file.

---

## File Structure

```
package.json                          root: vitest + shared deps, ESM
vitest.config.js
tools/pipeline/
  src/clean.js                        CBETA text → clean plain text
  src/chunk.js                        clean text → frozen-ID chunk records
  src/styles.js                       the three style personas + shared prompt scaffold
  src/translate.js                    chunk records → Message Batches requests → translations
  src/qa.js                           flag suspicious translations for human review
  src/seed.js                         push chunks + translations to CloudBase
  bin/chunk.js                        CLI: raw → chunks.json
  bin/translate.js                    CLI: chunks.json → translations.json
  bin/qa.js                           CLI: report flagged chunks
  bin/seed.js                         CLI: push to CloudBase
  data/raw/<slug>.txt                 hand-placed CBETA source text
  data/glossary.json                  term → preferred rendering
  data/sutras.json                    sutra metadata (slug, title, cbeta_id, order)
  data/chunks.json                    GENERATED, committed, frozen
  data/translations.json              GENERATED, committed
miniprogram/
  app.js  app.json  app.wxss
  data/local.js                       wx.storage wrapper: progress, variants, settings, cache
  data/repo.js                        the only module that knows CloudBase exists
  pages/shelf/                        index.js/.json/.wxml/.wxss
  pages/reader/
  pages/settings/
  components/variant-sheet/           bottom sheet listing all three variants
project.config.json                   WeChat devtools project config
test/
  clean.test.js  chunk.test.js  qa.test.js  local.test.js
```

Boundaries that matter: `repo.js` is the single point that knows CloudBase exists, so swapping to static JSON is a one-file change. `local.js` is a pure `wx.storage` wrapper with no UI knowledge, which is what makes it unit-testable under Vitest with a fake `wx`. The pipeline never imports from `miniprogram/`, and vice versa.

---

### Task 1: Project scaffold and test harness

**Files:**
- Create: `package.json`
- Create: `vitest.config.js`
- Create: `test/smoke.test.js`

**Interfaces:**
- Consumes: nothing.
- Produces: a working `npm test` (Vitest, ESM) that every later task's tests run under.

- [ ] **Step 1: Write the failing test**

Create `test/smoke.test.js`:

```javascript
import { describe, it, expect } from "vitest";

describe("test harness", () => {
  it("runs ESM tests", () => {
    expect(1 + 1).toBe(2);
  });
});
```

- [ ] **Step 2: Run it to verify it fails**

Run: `npm test`
Expected: FAIL — `npm` reports a missing `package.json` / missing `test` script.

- [ ] **Step 3: Create the package manifest and Vitest config**

Create `package.json`:

```json
{
  "name": "friendly-scripts",
  "version": "0.1.0",
  "private": true,
  "type": "module",
  "engines": { "node": ">=20" },
  "scripts": {
    "test": "vitest run",
    "test:watch": "vitest",
    "chunk": "node tools/pipeline/bin/chunk.js",
    "translate": "node tools/pipeline/bin/translate.js",
    "qa": "node tools/pipeline/bin/qa.js",
    "seed": "node tools/pipeline/bin/seed.js"
  },
  "devDependencies": {
    "vitest": "^2.1.0"
  },
  "dependencies": {
    "@anthropic-ai/sdk": "^0.65.0"
  }
}
```

Create `vitest.config.js`:

```javascript
import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: ["test/**/*.test.js"],
    environment: "node",
  },
});
```

- [ ] **Step 4: Install and run the tests**

Run: `npm install && npm test`
Expected: PASS — 1 test passed.

- [ ] **Step 5: Commit**

```bash
git add package.json package-lock.json vitest.config.js test/smoke.test.js
git commit -m "chore: scaffold ESM project with vitest harness"
```

---

### Task 2: CBETA text cleaner

**Files:**
- Create: `tools/pipeline/src/clean.js`
- Test: `test/clean.test.js`

**Interfaces:**
- Consumes: nothing.
- Produces: `cleanText(raw: string) -> string` — strips CBETA markup and normalizes whitespace, preserving sentence punctuation and 品 headings.

CBETA plain-text exports carry line-number markers (`T08n0235_p0748c17║`), inline `[note]` brackets, full-width spaces, and hard line wraps mid-sentence. The cleaner removes all of that and joins wrapped lines, but must not join across a 品 heading — headings stay on their own line so the chunker can treat them as hard boundaries.

- [ ] **Step 1: Write the failing test**

Create `test/clean.test.js`:

```javascript
import { describe, it, expect } from "vitest";
import { cleanText } from "../tools/pipeline/src/clean.js";

describe("cleanText", () => {
  it("strips CBETA line-number markers", () => {
    const raw = "T08n0235_p0748c17║如是我闻。";
    expect(cleanText(raw)).toBe("如是我闻。");
  });

  it("strips bracketed editorial notes", () => {
    expect(cleanText("色不异空[1]。")).toBe("色不异空。");
  });

  it("joins hard-wrapped lines within a passage", () => {
    const raw = "观自在菩萨行深般若波罗蜜多时,\n照见五蕴皆空。";
    expect(cleanText(raw)).toBe("观自在菩萨行深般若波罗蜜多时,照见五蕴皆空。");
  });

  it("keeps 品 headings on their own line", () => {
    const raw = "法会因由分第一\n如是我闻。";
    expect(cleanText(raw)).toBe("法会因由分第一\n如是我闻。");
  });

  it("normalizes full-width spaces and collapses blank lines", () => {
    const raw = "如是我闻。\n\n\n一时佛在。";
    expect(cleanText(raw)).toBe("如是我闻。一时佛在。");
  });
});
```

- [ ] **Step 2: Run it to verify it fails**

Run: `npx vitest run test/clean.test.js`
Expected: FAIL — `Failed to resolve import "../tools/pipeline/src/clean.js"`.

- [ ] **Step 3: Write the implementation**

Create `tools/pipeline/src/clean.js`:

```javascript
// A 品 heading is a short line ending in 分第N / 品第N — these are structural
// boundaries and must survive cleaning as standalone lines.
const HEADING_RE = /(?:分|品)第[一二三四五六七八九十百]+$/;

export function cleanText(raw) {
  const lines = raw
    .split("\n")
    .map((line) =>
      line
        .replace(/^[A-Z]\d+n\d+[_a-z0-9]*[║|]/, "") // CBETA line markers
        .replace(/\[[^\]]*\]/g, "") // editorial notes
        .replace(/[　﻿]/g, "") // full-width space, BOM
        .trim(),
    )
    .filter((line) => line.length > 0);

  const out = [];
  for (const line of lines) {
    if (HEADING_RE.test(line) || out.length === 0) {
      out.push(line);
    } else if (HEADING_RE.test(out[out.length - 1])) {
      out.push(line);
    } else {
      out[out.length - 1] += line;
    }
  }
  return out.join("\n");
}
```

- [ ] **Step 4: Run the tests**

Run: `npx vitest run test/clean.test.js`
Expected: PASS — 5 tests passed.

- [ ] **Step 5: Commit**

```bash
git add tools/pipeline/src/clean.js test/clean.test.js
git commit -m "feat(pipeline): add CBETA text cleaner"
```

---

### Task 3: Deterministic chunker

**Files:**
- Create: `tools/pipeline/src/chunk.js`
- Test: `test/chunk.test.js`

**Interfaces:**
- Consumes: `cleanText` output (a string).
- Produces: `chunkText({ slug, text }) -> Array<{ _id, sutra_slug, seq, original }>`. `_id` is `` `${slug}-${String(seq).padStart(4,"0")}` ``, `seq` is 0-indexed and contiguous.

This is the single most important test in the project. Chunk boundaries are the join key for every translation, saved variant choice, and future vote — drift here silently corrupts everything downstream. The chunker must be pure and deterministic: same input string, byte-identical output.

Grouping rule: split into sentences on `。！？` (keeping the punctuation, plus any trailing closing quote). Then greedily accumulate sentences into a chunk, closing it when either the chunk holds 5 sentences, or it holds at least 3 sentences and at least 120 characters. A 品 heading is a hard boundary: it closes the current chunk and starts a new one, and is prefixed to that new chunk.

- [ ] **Step 1: Write the failing test**

Create `test/chunk.test.js`:

```javascript
import { describe, it, expect } from "vitest";
import { chunkText } from "../tools/pipeline/src/chunk.js";

// ~44 chars each, so three of them clear the 120-character threshold
// while two do not — that is what the threshold test below depends on.
const sentence = (n) =>
  `这是第${n}句话,内容较长,用来测试分块逻辑是否会在满三句且超过一百二十个字符时正确断开。`;

describe("chunkText", () => {
  it("assigns zero-padded contiguous ids", () => {
    const text = Array.from({ length: 12 }, (_, i) => sentence(i)).join("");
    const chunks = chunkText({ slug: "xinjing", text });
    expect(chunks[0]._id).toBe("xinjing-0000");
    expect(chunks[0].seq).toBe(0);
    expect(chunks[1]._id).toBe("xinjing-0001");
    expect(chunks.map((c) => c.seq)).toEqual(chunks.map((_, i) => i));
  });

  it("sets sutra_slug on every chunk", () => {
    const chunks = chunkText({ slug: "xinjing", text: sentence(1) });
    expect(chunks[0].sutra_slug).toBe("xinjing");
  });

  it("keeps sentence-ending punctuation with the sentence", () => {
    const chunks = chunkText({ slug: "x", text: "甲。乙!丙?" });
    expect(chunks[0].original).toBe("甲。乙!丙?");
  });

  it("closes a chunk at 5 sentences even when short", () => {
    const chunks = chunkText({ slug: "x", text: "甲。乙。丙。丁。戊。己。" });
    expect(chunks[0].original).toBe("甲。乙。丙。丁。戊。");
    expect(chunks[1].original).toBe("己。");
  });

  it("closes a chunk at 3 sentences once it passes 120 characters", () => {
    const text = [sentence(1), sentence(2), sentence(3), sentence(4)].join("");
    const chunks = chunkText({ slug: "x", text });
    expect(chunks[0].original).toBe([sentence(1), sentence(2), sentence(3)].join(""));
  });

  it("treats a 品 heading as a hard boundary and prefixes it to the next chunk", () => {
    const text = `甲。乙。\n法会因由分第一\n丙。丁。`;
    const chunks = chunkText({ slug: "x", text });
    expect(chunks[0].original).toBe("甲。乙。");
    expect(chunks[1].original).toBe("法会因由分第一\n丙。丁。");
  });

  it("is deterministic across repeated runs", () => {
    const text = Array.from({ length: 30 }, (_, i) => sentence(i)).join("");
    const a = chunkText({ slug: "x", text });
    const b = chunkText({ slug: "x", text });
    expect(JSON.stringify(a)).toBe(JSON.stringify(b));
  });

  it("returns an empty array for empty input", () => {
    expect(chunkText({ slug: "x", text: "" })).toEqual([]);
  });
});
```

- [ ] **Step 2: Run it to verify it fails**

Run: `npx vitest run test/chunk.test.js`
Expected: FAIL — `Failed to resolve import "../tools/pipeline/src/chunk.js"`.

- [ ] **Step 3: Write the implementation**

Create `tools/pipeline/src/chunk.js`:

```javascript
const HEADING_RE = /(?:分|品)第[一二三四五六七八九十百]+$/;

const MAX_SENTENCES = 5;
const MIN_SENTENCES = 3;
const MIN_CHARS = 120;

// Split on 。!? (both half- and full-width), keeping the terminator and any
// trailing closing quote with the sentence it ends.
function splitSentences(paragraph) {
  const matches = paragraph.match(/[^。!?！？]*[。!?！？]+[」』"']*/g);
  if (!matches) return paragraph.trim() ? [paragraph] : [];
  const consumed = matches.join("").length;
  const tail = paragraph.slice(consumed);
  return tail.trim() ? [...matches, tail] : matches;
}

export function chunkText({ slug, text }) {
  const chunks = [];
  let buffer = [];
  let pendingHeading = null;

  const flush = () => {
    if (buffer.length === 0) return;
    const body = buffer.join("");
    const original = pendingHeading ? `${pendingHeading}\n${body}` : body;
    chunks.push({
      _id: `${slug}-${String(chunks.length).padStart(4, "0")}`,
      sutra_slug: slug,
      seq: chunks.length,
      original,
    });
    buffer = [];
    pendingHeading = null;
  };

  for (const line of text.split("\n")) {
    if (HEADING_RE.test(line)) {
      flush();
      pendingHeading = line;
      continue;
    }
    for (const s of splitSentences(line)) {
      buffer.push(s);
      const chars = buffer.join("").length;
      if (
        buffer.length >= MAX_SENTENCES ||
        (buffer.length >= MIN_SENTENCES && chars >= MIN_CHARS)
      ) {
        flush();
      }
    }
  }
  flush();
  return chunks;
}
```

- [ ] **Step 4: Run the tests**

Run: `npx vitest run test/chunk.test.js`
Expected: PASS — 8 tests passed.

- [ ] **Step 5: Commit**

```bash
git add tools/pipeline/src/chunk.js test/chunk.test.js
git commit -m "feat(pipeline): add deterministic sentence chunker"
```

---

### Task 4: Chunk CLI and frozen chunks.json

**Files:**
- Create: `tools/pipeline/data/sutras.json`
- Create: `tools/pipeline/data/raw/xinjing.txt`
- Create: `tools/pipeline/bin/chunk.js`
- Create: `tools/pipeline/data/chunks.json` (generated by running the CLI)

**Interfaces:**
- Consumes: `cleanText` (Task 2), `chunkText` (Task 3).
- Produces: `tools/pipeline/data/chunks.json` — a flat array of chunk records across all sutras, committed to git and treated as frozen from this point on.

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

Create `tools/pipeline/data/raw/xinjing.txt` with the CBETA text of 心经. Paste the source text; the file is plain UTF-8 with no markup requirements — the cleaner handles CBETA markers if present.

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
Expected: exit code 0 — re-running produces byte-identical output. If this fails, stop and fix the chunker; do not proceed.

- [ ] **Step 5: Commit**

```bash
git add tools/pipeline/bin/chunk.js tools/pipeline/data/
git commit -m "feat(pipeline): add chunk CLI and freeze xinjing chunks"
```

---

### Task 5: Style personas and prompt scaffold

**Files:**
- Create: `tools/pipeline/src/styles.js`
- Create: `tools/pipeline/data/glossary.json`

**Interfaces:**
- Consumes: nothing.
- Produces:
  - `STYLES: Array<{ key: "literal"|"plain"|"gloss", name: string, persona: string }>`
  - `buildSystemPrompt(style, glossary) -> string`
  - `buildUserPrompt({ prev, current, next }) -> string`

The system prompt is identical for every chunk within a given style, which makes it a stable cacheable prefix. The glossary is what keeps terminology consistent across chunks — without it, one chunk renders 般若 as 智慧 and the next as 般若智.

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

### Task 6: Batch translation runner

**Files:**
- Create: `tools/pipeline/src/translate.js`
- Create: `tools/pipeline/bin/translate.js`

**Interfaces:**
- Consumes: `STYLES`, `buildSystemPrompt`, `buildUserPrompt` (Task 5); `chunks.json` (Task 4).
- Produces:
  - `buildBatchRequests({ chunks, glossary }) -> Array<{ custom_id, params }>` — `custom_id` is `` `${chunk._id}::${style.key}` ``.
  - `parseBatchResults(results) -> Array<{ chunk_id, style, text }>`
  - CLI writing `tools/pipeline/data/translations.json`.

Uses the Message Batches API — 50% cheaper than standard rates, results within an hour. At ~300 chunks × 3 styles the whole corpus costs roughly $8.

- [ ] **Step 1: Write the request builder and result parser**

Create `tools/pipeline/src/translate.js`:

```javascript
import { STYLES, buildSystemPrompt, buildUserPrompt } from "./styles.js";

export const MODEL = "claude-opus-5";
export const PROMPT_VERSION = 1;

export function buildBatchRequests({ chunks, glossary }) {
  const bySutra = new Map();
  for (const chunk of chunks) {
    if (!bySutra.has(chunk.sutra_slug)) bySutra.set(chunk.sutra_slug, []);
    bySutra.get(chunk.sutra_slug).push(chunk);
  }

  const requests = [];
  for (const style of STYLES) {
    const system = buildSystemPrompt(style, glossary);
    for (const list of bySutra.values()) {
      list.forEach((chunk, i) => {
        requests.push({
          custom_id: `${chunk._id}::${style.key}`,
          params: {
            model: MODEL,
            max_tokens: 4000,
            system: [
              { type: "text", text: system, cache_control: { type: "ephemeral" } },
            ],
            messages: [
              {
                role: "user",
                content: buildUserPrompt({
                  prev: list[i - 1]?.original ?? null,
                  current: chunk.original,
                  next: list[i + 1]?.original ?? null,
                }),
              },
            ],
          },
        });
      });
    }
  }
  return requests;
}

export function parseBatchResults(results) {
  const out = [];
  for (const result of results) {
    const [chunk_id, style] = result.custom_id.split("::");
    if (result.result.type !== "succeeded") {
      console.error(`FAILED ${result.custom_id}: ${result.result.type}`);
      continue;
    }
    const text = result.result.message.content
      .filter((block) => block.type === "text")
      .map((block) => block.text)
      .join("")
      .trim();
    out.push({
      _id: `${chunk_id}::${style}`,
      chunk_id,
      style,
      text,
      model: MODEL,
      prompt_version: PROMPT_VERSION,
      created_at: new Date().toISOString(),
    });
  }
  return out;
}
```

- [ ] **Step 2: Write the CLI**

Create `tools/pipeline/bin/translate.js`:

```javascript
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import Anthropic from "@anthropic-ai/sdk";
import { buildBatchRequests, parseBatchResults } from "../src/translate.js";

const here = dirname(fileURLToPath(import.meta.url));
const dataDir = join(here, "..", "data");

const onlySlug = process.argv[2] ?? null; // e.g. `npm run translate xinjing`

const glossary = JSON.parse(readFileSync(join(dataDir, "glossary.json"), "utf8"));
let chunks = JSON.parse(readFileSync(join(dataDir, "chunks.json"), "utf8"));
if (onlySlug) chunks = chunks.filter((c) => c.sutra_slug === onlySlug);

const requests = buildBatchRequests({ chunks, glossary });
console.log(`submitting ${requests.length} requests for ${chunks.length} chunks`);

const client = new Anthropic();
const batch = await client.messages.batches.create({ requests });
console.log(`batch ${batch.id} submitted`);

let status = batch;
while (status.processing_status !== "ended") {
  await new Promise((r) => setTimeout(r, 30_000));
  status = await client.messages.batches.retrieve(batch.id);
  console.log(`  ${status.processing_status} — ${status.request_counts.processing} processing`);
}

const results = [];
for await (const result of await client.messages.batches.results(batch.id)) {
  results.push(result);
}

const translations = parseBatchResults(results);
console.log(`parsed ${translations.length} translations`);

writeFileSync(
  join(dataDir, "translations.json"),
  JSON.stringify(translations, null, 2) + "\n",
);
```

- [ ] **Step 3: Run it on 心经 only**

Run: `npm run translate xinjing`
Expected: submits roughly 3× the chunk count of 心经 (tens of requests, well under $1), polls until the batch ends, and writes `tools/pipeline/data/translations.json`.

- [ ] **Step 4: Read the output and judge it**

Open `tools/pipeline/data/translations.json` and read several chunks across all three styles. This is the project's viability gate from the spec: if the three variants are not meaningfully different and not actually good, stop and iterate on `styles.js` and the glossary before translating anything else.

- [ ] **Step 5: Commit**

```bash
git add tools/pipeline/src/translate.js tools/pipeline/bin/translate.js tools/pipeline/data/translations.json
git commit -m "feat(pipeline): add batch translation runner"
```

---

### Task 7: QA flagging script

**Files:**
- Create: `tools/pipeline/src/qa.js`
- Create: `tools/pipeline/bin/qa.js`
- Test: `test/qa.test.js`

**Interfaces:**
- Consumes: `chunks.json`, `translations.json`, `glossary.json`.
- Produces: `flagTranslations({ chunks, translations, glossary }) -> Array<{ chunk_id, style, reason }>`.

Three flags: a variant whose length is under 50% or over 250% of the median variant length for that chunk; a variant where a glossary source term survived untranslated; and a chunk missing one or more of the three variants.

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

Note the last case: `gloss` legitimately contains 般若 inside a parenthetical, but the untranslated-term check only fires when the glossary's *rendering* is absent from the text — so a variant containing both the term and its rendering is clean.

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

- [ ] **Step 5: Write the CLI and run it**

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
Expected: either a clean report, or a list of chunks to review by hand.

- [ ] **Step 6: Commit**

```bash
git add tools/pipeline/src/qa.js tools/pipeline/bin/qa.js test/qa.test.js
git commit -m "feat(pipeline): add translation QA flagging"
```

---

### Task 8: CloudBase seeding

**Files:**
- Create: `tools/pipeline/src/seed.js`
- Create: `tools/pipeline/bin/seed.js`

**Interfaces:**
- Consumes: `sutras.json`, `chunks.json`, `translations.json`.
- Produces: `buildSeedPayload({ sutras, chunks, translations }) -> { sutras, chunks, translations }` — documents shaped exactly as the collections expect, with `chunk_count` filled in per sutra.

Seeding uses the CloudBase Node SDK (`@cloudbase/node-sdk`) with a 云开发 API key. Collections must already exist and be set to 所有用户可读 in the console — the script does not create or configure them.

- [ ] **Step 1: Install the SDK**

Run: `npm install @cloudbase/node-sdk`

- [ ] **Step 2: Write the payload builder**

Create `tools/pipeline/src/seed.js`:

```javascript
export function buildSeedPayload({ sutras, chunks, translations }) {
  const counts = new Map();
  for (const chunk of chunks) {
    counts.set(chunk.sutra_slug, (counts.get(chunk.sutra_slug) ?? 0) + 1);
  }

  return {
    sutras: sutras.map((s) => ({
      _id: s.slug,
      slug: s.slug,
      title: s.title,
      cbeta_id: s.cbeta_id,
      order: s.order,
      content_version: s.content_version,
      chunk_count: counts.get(s.slug) ?? 0,
    })),
    chunks,
    translations,
  };
}
```

- [ ] **Step 3: Write the CLI**

Create `tools/pipeline/bin/seed.js`:

```javascript
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import cloudbase from "@cloudbase/node-sdk";
import { buildSeedPayload } from "../src/seed.js";

const here = dirname(fileURLToPath(import.meta.url));
const dataDir = join(here, "..", "data");
const read = (name) => JSON.parse(readFileSync(join(dataDir, name), "utf8"));

const app = cloudbase.init({
  env: process.env.CLOUDBASE_ENV_ID,
  secretId: process.env.CLOUDBASE_SECRET_ID,
  secretKey: process.env.CLOUDBASE_SECRET_KEY,
});
const db = app.database();

const payload = buildSeedPayload({
  sutras: read("sutras.json"),
  chunks: read("chunks.json"),
  translations: read("translations.json"),
});

for (const [name, docs] of Object.entries(payload)) {
  console.log(`seeding ${name}: ${docs.length} documents`);
  for (const doc of docs) {
    // Upsert by _id so re-seeding is idempotent.
    await db.collection(name).doc(doc._id).set(doc);
  }
}
console.log("done");
```

- [ ] **Step 4: Create the collections and run the seed**

In the 云开发控制台, create the collections `sutras`, `chunks`, and `translations`, and set each one's 权限设置 to 所有用户可读,仅创建者可写.

Then run, with `CLOUDBASE_ENV_ID`, `CLOUDBASE_SECRET_ID`, and `CLOUDBASE_SECRET_KEY` exported:

`npm run seed`
Expected: prints a document count per collection and finishes without error. Verify in the console that `sutras` has one document with a non-zero `chunk_count`.

- [ ] **Step 5: Commit**

```bash
git add tools/pipeline/src/seed.js tools/pipeline/bin/seed.js package.json package-lock.json
git commit -m "feat(pipeline): add CloudBase seeding script"
```

---

### Task 9: Local storage module

**Files:**
- Create: `miniprogram/data/local.js`
- Test: `test/local.test.js`

**Interfaces:**
- Consumes: the global `wx` object (`getStorageSync` / `setStorageSync` / `removeStorageSync`).
- Produces:
  - `getProgress(slug) -> { seq, updated_at } | null`
  - `setProgress(slug, seq) -> void`
  - `getVariant(chunkId) -> string | null`
  - `setVariant(chunkId, style) -> void`
  - `getSettings() -> { font_size, default_style }`
  - `setSettings(partial) -> object` (merged settings)
  - `getCache(slug) -> object | null`
  - `setCache(slug, payload) -> void`
  - `clearProgress() -> void` (clears progress and variants; leaves settings and cache)
  - `DEFAULT_SETTINGS`

This module touches `globalThis.wx` and nothing else, which is exactly what makes it unit-testable under Vitest with a fake.

- [ ] **Step 1: Write the failing test**

Create `test/local.test.js`:

```javascript
import { describe, it, expect, beforeEach } from "vitest";

function installFakeWx() {
  const store = new Map();
  globalThis.wx = {
    getStorageSync: (k) => (store.has(k) ? store.get(k) : ""),
    setStorageSync: (k, v) => store.set(k, v),
    removeStorageSync: (k) => store.delete(k),
  };
  return store;
}

let local;
beforeEach(async () => {
  installFakeWx();
  local = await import("../miniprogram/data/local.js?t=" + Math.random());
});

describe("local storage module", () => {
  it("returns null progress for an unread sutra", () => {
    expect(local.getProgress("xinjing")).toBeNull();
  });

  it("round-trips progress with a timestamp", () => {
    local.setProgress("xinjing", 7);
    const p = local.getProgress("xinjing");
    expect(p.seq).toBe(7);
    expect(typeof p.updated_at).toBe("number");
  });

  it("keeps progress separate per sutra", () => {
    local.setProgress("xinjing", 3);
    local.setProgress("jingang", 11);
    expect(local.getProgress("xinjing").seq).toBe(3);
    expect(local.getProgress("jingang").seq).toBe(11);
  });

  it("round-trips a per-chunk variant choice", () => {
    expect(local.getVariant("xinjing-0007")).toBeNull();
    local.setVariant("xinjing-0007", "gloss");
    expect(local.getVariant("xinjing-0007")).toBe("gloss");
  });

  it("returns defaults when no settings are stored", () => {
    expect(local.getSettings()).toEqual(local.DEFAULT_SETTINGS);
  });

  it("merges partial settings updates", () => {
    local.setSettings({ font_size: 3 });
    const s = local.getSettings();
    expect(s.font_size).toBe(3);
    expect(s.default_style).toBe(local.DEFAULT_SETTINGS.default_style);
  });

  it("round-trips the sutra cache", () => {
    local.setCache("xinjing", { content_version: 1, chunks: [], translations: {} });
    expect(local.getCache("xinjing").content_version).toBe(1);
  });

  it("clearProgress wipes progress and variants but keeps settings and cache", () => {
    local.setProgress("xinjing", 5);
    local.setVariant("xinjing-0001", "plain");
    local.setSettings({ font_size: 4 });
    local.setCache("xinjing", { content_version: 1 });

    local.clearProgress();

    expect(local.getProgress("xinjing")).toBeNull();
    expect(local.getVariant("xinjing-0001")).toBeNull();
    expect(local.getSettings().font_size).toBe(4);
    expect(local.getCache("xinjing").content_version).toBe(1);
  });

  it("never throws when storage writes fail", () => {
    globalThis.wx.setStorageSync = () => {
      throw new Error("quota exceeded");
    };
    expect(() => local.setProgress("xinjing", 1)).not.toThrow();
  });
});
```

- [ ] **Step 2: Run it to verify it fails**

Run: `npx vitest run test/local.test.js`
Expected: FAIL — `Failed to resolve import "../miniprogram/data/local.js"`.

- [ ] **Step 3: Write the implementation**

Create `miniprogram/data/local.js`:

```javascript
const KEY_PROGRESS = "progress";
const KEY_VARIANTS = "variants";
const KEY_SETTINGS = "settings";
const KEY_CACHE_PREFIX = "cache:";

export const DEFAULT_SETTINGS = {
  font_size: 2, // 1..4
  default_style: "plain",
};

function read(key, fallback) {
  try {
    const value = wx.getStorageSync(key);
    return value === "" || value === undefined || value === null ? fallback : value;
  } catch (e) {
    return fallback;
  }
}

// Storage writes are best-effort: progress must never block reading.
function write(key, value) {
  try {
    wx.setStorageSync(key, value);
  } catch (e) {
    // intentionally silent
  }
}

function remove(key) {
  try {
    wx.removeStorageSync(key);
  } catch (e) {
    // intentionally silent
  }
}

export function getProgress(slug) {
  return read(KEY_PROGRESS, {})[slug] ?? null;
}

export function setProgress(slug, seq) {
  const all = read(KEY_PROGRESS, {});
  all[slug] = { seq, updated_at: Date.now() };
  write(KEY_PROGRESS, all);
}

export function getVariant(chunkId) {
  return read(KEY_VARIANTS, {})[chunkId] ?? null;
}

export function setVariant(chunkId, style) {
  const all = read(KEY_VARIANTS, {});
  all[chunkId] = style;
  write(KEY_VARIANTS, all);
}

export function getSettings() {
  return { ...DEFAULT_SETTINGS, ...read(KEY_SETTINGS, {}) };
}

export function setSettings(partial) {
  const merged = { ...getSettings(), ...partial };
  write(KEY_SETTINGS, merged);
  return merged;
}

export function getCache(slug) {
  return read(KEY_CACHE_PREFIX + slug, null);
}

export function setCache(slug, payload) {
  write(KEY_CACHE_PREFIX + slug, payload);
}

export function clearProgress() {
  remove(KEY_PROGRESS);
  remove(KEY_VARIANTS);
}
```

- [ ] **Step 4: Run the tests**

Run: `npx vitest run test/local.test.js`
Expected: PASS — 9 tests passed.

- [ ] **Step 5: Commit**

```bash
git add miniprogram/data/local.js test/local.test.js
git commit -m "feat(app): add local storage module for progress and settings"
```

---

### Task 10: Mini app scaffold and CloudBase repository

**Files:**
- Create: `project.config.json`
- Create: `miniprogram/app.js`, `miniprogram/app.json`, `miniprogram/app.wxss`
- Create: `miniprogram/data/repo.js`

**Interfaces:**
- Consumes: `local.getCache` / `local.setCache` (Task 9).
- Produces:
  - `listSutras() -> Promise<Array<{ slug, title, chunk_count, content_version, order }>>`
  - `loadSutra(slug) -> Promise<{ sutra, chunks: Array<chunk>, translations: { [chunkId]: { literal, plain, gloss } } }>`

`loadSutra` returns cached content when the cached `content_version` matches the sutra document's, and refetches otherwise. It is the only module in the app that references `wx.cloud`.

- [ ] **Step 1: Write the app shell**

Create `project.config.json`:

```json
{
  "miniprogramRoot": "miniprogram/",
  "projectname": "fojing-reader",
  "appid": "touristappid",
  "setting": { "urlCheck": false, "es6": true, "minified": false },
  "compileType": "miniprogram"
}
```

Create `miniprogram/app.json`:

```json
{
  "pages": ["pages/shelf/index", "pages/reader/index", "pages/settings/index"],
  "window": {
    "navigationBarTitleText": "佛典白话",
    "navigationBarBackgroundColor": "#ffffff",
    "navigationBarTextStyle": "black",
    "backgroundColor": "#f7f5f0"
  },
  "style": "v2",
  "sitemapLocation": "sitemap.json"
}
```

Create `miniprogram/sitemap.json`:

```json
{ "rules": [{ "action": "allow", "page": "*" }] }
```

Create `miniprogram/app.js`:

```javascript
App({
  onLaunch() {
    wx.cloud.init({ env: "REPLACE_WITH_ENV_ID", traceUser: false });
  },
});
```

Create `miniprogram/app.wxss`:

```css
page {
  background: #f7f5f0;
  color: #23201b;
  font-family: -apple-system, "PingFang SC", "Noto Sans CJK SC", sans-serif;
}
```

- [ ] **Step 2: Write the repository module**

Create `miniprogram/data/repo.js`:

```javascript
import { getCache, setCache } from "./local.js";

const STYLE_KEYS = ["literal", "plain", "gloss"];

function db() {
  return wx.cloud.database();
}

export async function listSutras() {
  const res = await db().collection("sutras").orderBy("order", "asc").get();
  return res.data;
}

// Fetches every document in a collection matching `where`, paging past the
// mini-app SDK's 20-document-per-request limit.
async function getAll(collection, where) {
  const PAGE = 20;
  const out = [];
  for (let skip = 0; ; skip += PAGE) {
    const res = await db().collection(collection).where(where).skip(skip).limit(PAGE).get();
    out.push(...res.data);
    if (res.data.length < PAGE) return out;
  }
}

export async function loadSutra(slug) {
  const res = await db().collection("sutras").doc(slug).get();
  const sutra = res.data;

  const cached = getCache(slug);
  if (cached && cached.content_version === sutra.content_version) {
    return { sutra, chunks: cached.chunks, translations: cached.translations };
  }

  const chunks = (await getAll("chunks", { sutra_slug: slug })).sort((a, b) => a.seq - b.seq);

  const chunkIds = new Set(chunks.map((c) => c._id));
  const rows = await getAll("translations", {
    chunk_id: db().command.in([...chunkIds]),
  });

  const translations = {};
  for (const row of rows) {
    if (!translations[row.chunk_id]) translations[row.chunk_id] = {};
    if (STYLE_KEYS.includes(row.style)) {
      translations[row.chunk_id][row.style] = row.text;
    }
  }

  setCache(slug, { content_version: sutra.content_version, chunks, translations });
  return { sutra, chunks, translations };
}
```

- [ ] **Step 3: Verify in devtools**

Open the project in 微信开发者工具, replace `REPLACE_WITH_ENV_ID` in `app.js` with the real 云开发环境 ID, and in the console run:

```javascript
require("./data/repo.js").listSutras().then(console.log);
```

Expected: logs an array containing the 心经 document with a non-zero `chunk_count`.

- [ ] **Step 4: Commit**

```bash
git add project.config.json miniprogram/app.js miniprogram/app.json miniprogram/app.wxss miniprogram/sitemap.json miniprogram/data/repo.js
git commit -m "feat(app): add mini app scaffold and CloudBase repository"
```

---

### Task 11: Shelf page

**Files:**
- Create: `miniprogram/pages/shelf/index.js`, `.json`, `.wxml`, `.wxss`

**Interfaces:**
- Consumes: `listSutras()` (Task 10), `getProgress` (Task 9).
- Produces: navigation to `/pages/reader/index?slug=<slug>&seq=<seq>` and to `/pages/settings/index`.

Each row shows the title, a progress bar, and a 继续阅读 action that resumes at the saved chunk. Tapping the title itself starts from chunk 0.

- [ ] **Step 1: Write the page**

Create `miniprogram/pages/shelf/index.json`:

```json
{ "navigationBarTitleText": "佛典白话", "usingComponents": {} }
```

Create `miniprogram/pages/shelf/index.js`:

```javascript
import { listSutras } from "../../data/repo.js";
import { getProgress } from "../../data/local.js";

Page({
  data: { sutras: [], loading: true, error: false },

  onShow() {
    this.load();
  },

  async load() {
    this.setData({ loading: true, error: false });
    try {
      const sutras = await listSutras();
      this.setData({
        loading: false,
        sutras: sutras.map((s) => {
          const progress = getProgress(s.slug);
          const seq = progress ? progress.seq : 0;
          return {
            ...s,
            seq,
            percent: s.chunk_count ? Math.round(((seq + 1) / s.chunk_count) * 100) : 0,
            started: Boolean(progress),
          };
        }),
      });
    } catch (e) {
      this.setData({ loading: false, error: true });
    }
  },

  onOpen(e) {
    const { slug } = e.currentTarget.dataset;
    wx.navigateTo({ url: `/pages/reader/index?slug=${slug}&seq=0` });
  },

  onResume(e) {
    const { slug, seq } = e.currentTarget.dataset;
    wx.navigateTo({ url: `/pages/reader/index?slug=${slug}&seq=${seq}` });
  },

  onSettings() {
    wx.navigateTo({ url: "/pages/settings/index" });
  },
});
```

Create `miniprogram/pages/shelf/index.wxml`:

```xml
<view class="shelf">
  <view class="topbar">
    <text class="topbar-title">佛典白话</text>
    <text class="topbar-action" bindtap="onSettings">设置</text>
  </view>

  <view wx:if="{{loading}}" class="state">加载中…</view>

  <view wx:elif="{{error}}" class="state">
    <text>加载失败</text>
    <button class="retry" size="mini" bindtap="load">重试</button>
  </view>

  <view wx:else>
    <view wx:for="{{sutras}}" wx:key="slug" class="card">
      <view class="card-main" data-slug="{{item.slug}}" bindtap="onOpen">
        <text class="card-title">{{item.title}}</text>
        <text class="card-meta">共 {{item.chunk_count}} 段</text>
        <view class="bar"><view class="bar-fill" style="width:{{item.percent}}%"></view></view>
      </view>
      <text
        wx:if="{{item.started}}"
        class="card-resume"
        data-slug="{{item.slug}}"
        data-seq="{{item.seq}}"
        bindtap="onResume"
      >继续阅读 · 第 {{item.seq + 1}} 段</text>
    </view>
  </view>
</view>
```

Create `miniprogram/pages/shelf/index.wxss`:

```css
.shelf { padding: 24rpx; }
.topbar { display: flex; justify-content: space-between; align-items: baseline; margin-bottom: 32rpx; }
.topbar-title { font-size: 40rpx; font-weight: 600; }
.topbar-action { font-size: 28rpx; color: #8a7f6d; }
.state { padding: 120rpx 0; text-align: center; color: #8a7f6d; }
.retry { margin-top: 24rpx; }
.card { background: #fff; border-radius: 16rpx; padding: 28rpx; margin-bottom: 20rpx; }
.card-title { display: block; font-size: 34rpx; font-weight: 600; }
.card-meta { display: block; font-size: 24rpx; color: #8a7f6d; margin-top: 8rpx; }
.bar { height: 6rpx; background: #ece7dd; border-radius: 3rpx; margin-top: 20rpx; overflow: hidden; }
.bar-fill { height: 100%; background: #b5854b; }
.card-resume { display: block; margin-top: 20rpx; font-size: 26rpx; color: #b5854b; }
```

- [ ] **Step 2: Verify in devtools**

Reload the project. Expected: the shelf lists 心经 with a chunk count and a 0% progress bar, and no 继续阅读 row (nothing read yet).

- [ ] **Step 3: Commit**

```bash
git add miniprogram/pages/shelf/
git commit -m "feat(app): add shelf page with progress and resume"
```

---

### Task 12: Reader page with original reveal and progress tracking

**Files:**
- Create: `miniprogram/pages/reader/index.js`, `.json`, `.wxml`, `.wxss`

**Interfaces:**
- Consumes: `loadSutra()` (Task 10); `getVariant`, `setProgress`, `getSettings` (Task 9).
- Produces: a `rows` array in page data, each `{ _id, seq, original, text, style, showOriginal, modified }`, consumed by Task 13's sheet.

One continuous vertical scroll. Each row shows the modern translation for the chunk's effective style (saved per-chunk choice, else the global default), plus a collapsed `⌄ 原文` toggle. A row whose style differs from the default gets a left border. Progress is tracked with `IntersectionObserver` on the rows and written debounced at ~1s.

- [ ] **Step 1: Write the page**

Create `miniprogram/pages/reader/index.json`:

```json
{ "navigationBarTitleText": "阅读", "usingComponents": {} }
```

Create `miniprogram/pages/reader/index.js`:

```javascript
import { loadSutra } from "../../data/repo.js";
import { getVariant, setProgress, getSettings } from "../../data/local.js";

const FONT_SIZES = [30, 34, 38, 44]; // rpx, indexed by settings.font_size - 1
const PROGRESS_DEBOUNCE_MS = 1000;

Page({
  data: {
    title: "",
    rows: [],
    total: 0,
    currentSeq: 0,
    fontSize: FONT_SIZES[1],
    defaultStyle: "plain",
    loading: true,
    error: false,
  },

  onLoad(query) {
    this.slug = query.slug;
    this.startSeq = Number(query.seq ?? 0);
    this.progressTimer = null;
    this.load();
  },

  onUnload() {
    if (this.observer) this.observer.disconnect();
    if (this.progressTimer) clearTimeout(this.progressTimer);
    this.flushProgress();
  },

  async load() {
    this.setData({ loading: true, error: false });
    try {
      const { sutra, chunks, translations } = await loadSutra(this.slug);
      this.translations = translations;
      const settings = getSettings();

      this.setData(
        {
          loading: false,
          title: sutra.title,
          total: chunks.length,
          defaultStyle: settings.default_style,
          fontSize: FONT_SIZES[settings.font_size - 1] ?? FONT_SIZES[1],
          rows: chunks.map((chunk) => this.buildRow(chunk, settings.default_style)),
        },
        () => {
          this.observeRows();
          if (this.startSeq > 0) {
            wx.pageScrollTo({ selector: `#chunk-${this.startSeq}`, duration: 0 });
          }
        },
      );
    } catch (e) {
      this.setData({ loading: false, error: true });
    }
  },

  buildRow(chunk, defaultStyle) {
    const saved = getVariant(chunk._id);
    const style = saved ?? defaultStyle;
    const variants = this.translations[chunk._id] ?? {};
    const text = variants[style] ?? variants[defaultStyle] ?? "(暂无译文)";
    return {
      _id: chunk._id,
      seq: chunk.seq,
      original: chunk.original,
      text,
      style,
      modified: Boolean(saved) && saved !== defaultStyle,
      showOriginal: false,
    };
  },

  onToggleOriginal(e) {
    const { index } = e.currentTarget.dataset;
    this.setData({ [`rows[${index}].showOriginal`]: !this.data.rows[index].showOriginal });
  },

  observeRows() {
    if (this.observer) this.observer.disconnect();
    this.observer = this.createIntersectionObserver({ observeAll: true });
    this.observer.relativeToViewport({ bottom: -200 }).observe(".chunk", (res) => {
      if (!res.intersectionRatio) return;
      const seq = Number(res.id.replace("chunk-", ""));
      if (seq === this.data.currentSeq) return;
      this.setData({ currentSeq: seq });
      this.queueProgress(seq);
    });
  },

  queueProgress(seq) {
    this.pendingSeq = seq;
    if (this.progressTimer) clearTimeout(this.progressTimer);
    this.progressTimer = setTimeout(() => this.flushProgress(), PROGRESS_DEBOUNCE_MS);
  },

  flushProgress() {
    if (this.pendingSeq === undefined) return;
    setProgress(this.slug, this.pendingSeq);
    this.pendingSeq = undefined;
  },
});
```

Create `miniprogram/pages/reader/index.wxml`:

```xml
<view class="reader">
  <view wx:if="{{loading}}" class="state">加载中…</view>

  <view wx:elif="{{error}}" class="state">
    <text>加载失败,请检查网络</text>
    <button class="retry" size="mini" bindtap="load">重试</button>
  </view>

  <block wx:else>
    <view
      wx:for="{{rows}}"
      wx:key="_id"
      id="chunk-{{item.seq}}"
      class="chunk {{item.modified ? 'chunk-modified' : ''}}"
    >
      <text class="chunk-text" style="font-size:{{fontSize}}rpx">{{item.text}}</text>

      <view class="original-toggle" data-index="{{index}}" bindtap="onToggleOriginal">
        {{item.showOriginal ? '⌃ 收起原文' : '⌄ 原文'}}
      </view>
      <text wx:if="{{item.showOriginal}}" class="original">{{item.original}}</text>
    </view>

    <view class="footer">第 {{currentSeq + 1}} / {{total}} 段</view>
  </block>
</view>
```

Create `miniprogram/pages/reader/index.wxss`:

```css
.reader { padding: 24rpx 32rpx 120rpx; }
.state { padding: 160rpx 0; text-align: center; color: #8a7f6d; }
.retry { margin-top: 24rpx; }
.chunk { padding: 20rpx 0 28rpx; border-left: 6rpx solid transparent; padding-left: 16rpx; }
.chunk-modified { border-left-color: #d9c9a8; }
.chunk-text { display: block; line-height: 1.9; }
.original-toggle { margin-top: 16rpx; font-size: 24rpx; color: #a8977d; }
.original {
  display: block;
  margin-top: 12rpx;
  padding: 16rpx;
  background: #efeae0;
  border-radius: 8rpx;
  font-size: 28rpx;
  line-height: 1.8;
  color: #6b6152;
}
.footer { position: fixed; left: 0; right: 0; bottom: 0; padding: 16rpx; text-align: center;
  font-size: 24rpx; color: #8a7f6d; background: rgba(247,245,240,0.94); }
```

- [ ] **Step 2: Verify in devtools**

Open 心经 from the shelf. Expected: the modern translation renders as one scroll; tapping `⌄ 原文` reveals the classical text inline for that chunk only; the footer段 counter advances as you scroll; returning to the shelf shows a 继续阅读 row at the position you reached.

- [ ] **Step 3: Commit**

```bash
git add miniprogram/pages/reader/
git commit -m "feat(app): add reader page with original reveal and progress tracking"
```

---

### Task 13: Variant bottom sheet

**Files:**
- Create: `miniprogram/components/variant-sheet/index.js`, `.json`, `.wxml`, `.wxss`
- Modify: `miniprogram/pages/reader/index.js` (open the sheet, apply the choice)
- Modify: `miniprogram/pages/reader/index.json` (register the component)
- Modify: `miniprogram/pages/reader/index.wxml` (bind chunk tap, mount the sheet)

**Interfaces:**
- Consumes: `rows` from Task 12; `setVariant` (Task 9).
- Produces: a `variant-sheet` component taking properties `{ visible: Boolean, original: String, variants: Object, current: String }` and emitting `pick` with `detail: { style }` and `close`.

Shows the classical original plus the full text of all three variants. Showing them in full is the point — comparison is the feature. Voting controls and a 我来译 entry slot into this component later with no layout change.

- [ ] **Step 1: Write the component**

Create `miniprogram/components/variant-sheet/index.json`:

```json
{ "component": true, "usingComponents": {} }
```

Create `miniprogram/components/variant-sheet/index.js`:

```javascript
const STYLE_NAMES = { literal: "直译严谨", plain: "白话流畅", gloss: "解释加注" };
const STYLE_ORDER = ["literal", "plain", "gloss"];

Component({
  properties: {
    visible: { type: Boolean, value: false },
    original: { type: String, value: "" },
    variants: { type: Object, value: {} },
    current: { type: String, value: "plain" },
  },

  data: { items: [] },

  observers: {
    "variants, current": function (variants, current) {
      this.setData({
        items: STYLE_ORDER.filter((key) => variants[key]).map((key) => ({
          key,
          name: STYLE_NAMES[key],
          text: variants[key],
          selected: key === current,
        })),
      });
    },
  },

  methods: {
    onPick(e) {
      this.triggerEvent("pick", { style: e.currentTarget.dataset.style });
    },
    onClose() {
      this.triggerEvent("close");
    },
    noop() {},
  },
});
```

Create `miniprogram/components/variant-sheet/index.wxml`:

```xml
<view wx:if="{{visible}}" class="mask" bindtap="onClose">
  <view class="sheet" catchtap="noop">
    <view class="sheet-head">
      <text class="sheet-title">换个说法</text>
      <text class="sheet-close" bindtap="onClose">✕</text>
    </view>

    <view class="section">
      <text class="section-label">原文</text>
      <text class="section-body original">{{original}}</text>
    </view>

    <view
      wx:for="{{items}}"
      wx:key="key"
      class="option {{item.selected ? 'option-selected' : ''}}"
      data-style="{{item.key}}"
      bindtap="onPick"
    >
      <view class="option-head">
        <text class="option-dot">{{item.selected ? '●' : '○'}}</text>
        <text class="option-name">{{item.name}}</text>
        <text wx:if="{{item.selected}}" class="option-tag">当前</text>
      </view>
      <text class="option-text">{{item.text}}</text>
    </view>
  </view>
</view>
```

Create `miniprogram/components/variant-sheet/index.wxss`:

```css
.mask { position: fixed; inset: 0; background: rgba(0,0,0,0.4); z-index: 100; }
.sheet { position: absolute; left: 0; right: 0; bottom: 0; max-height: 80vh; overflow-y: auto;
  background: #f7f5f0; border-radius: 24rpx 24rpx 0 0; padding: 28rpx; }
.sheet-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 24rpx; }
.sheet-title { font-size: 32rpx; font-weight: 600; }
.sheet-close { font-size: 32rpx; color: #8a7f6d; padding: 0 12rpx; }
.section { margin-bottom: 24rpx; }
.section-label { font-size: 24rpx; color: #8a7f6d; }
.section-body { display: block; margin-top: 8rpx; line-height: 1.8; }
.original { color: #6b6152; }
.option { background: #fff; border-radius: 12rpx; padding: 24rpx; margin-bottom: 16rpx;
  border: 2rpx solid transparent; }
.option-selected { border-color: #b5854b; }
.option-head { display: flex; align-items: center; margin-bottom: 12rpx; }
.option-dot { color: #b5854b; margin-right: 12rpx; }
.option-name { font-size: 28rpx; font-weight: 600; }
.option-tag { margin-left: 12rpx; font-size: 22rpx; color: #b5854b; }
.option-text { display: block; font-size: 28rpx; line-height: 1.8; color: #3d372e; }
```

- [ ] **Step 2: Register the component in the reader page**

Replace the contents of `miniprogram/pages/reader/index.json`:

```json
{
  "navigationBarTitleText": "阅读",
  "usingComponents": { "variant-sheet": "/components/variant-sheet/index" }
}
```

- [ ] **Step 3: Wire the sheet into the reader**

In `miniprogram/pages/reader/index.js`, add `sheet` to the initial `data` object:

```javascript
    sheet: { visible: false, index: -1, original: "", variants: {}, current: "plain" },
```

Then add these three methods to the `Page({...})` object, after `onToggleOriginal`:

```javascript
  onOpenSheet(e) {
    const index = Number(e.currentTarget.dataset.index);
    const row = this.data.rows[index];
    this.setData({
      sheet: {
        visible: true,
        index,
        original: row.original,
        variants: this.translations[row._id] ?? {},
        current: row.style,
      },
    });
  },

  onPickVariant(e) {
    const { style } = e.detail;
    const { index } = this.data.sheet;
    const row = this.data.rows[index];
    setVariant(row._id, style);
    const variants = this.translations[row._id] ?? {};
    this.setData({
      [`rows[${index}].style`]: style,
      [`rows[${index}].text`]: variants[style] ?? row.text,
      [`rows[${index}].modified`]: style !== this.data.defaultStyle,
      "sheet.visible": false,
    });
  },

  onCloseSheet() {
    this.setData({ "sheet.visible": false });
  },
```

Update the import line at the top of the file to include `setVariant`:

```javascript
import { getVariant, setVariant, setProgress, getSettings } from "../../data/local.js";
```

- [ ] **Step 4: Bind the tap and mount the sheet in WXML**

In `miniprogram/pages/reader/index.wxml`, change the chunk text line to open the sheet on tap:

```xml
      <text
        class="chunk-text"
        style="font-size:{{fontSize}}rpx"
        data-index="{{index}}"
        bindtap="onOpenSheet"
      >{{item.text}}</text>
```

And add the sheet just before the closing `</block>`, after the footer:

```xml
    <variant-sheet
      visible="{{sheet.visible}}"
      original="{{sheet.original}}"
      variants="{{sheet.variants}}"
      current="{{sheet.current}}"
      bind:pick="onPickVariant"
      bind:close="onCloseSheet"
    />
```

- [ ] **Step 5: Verify in devtools**

Tap a chunk's translation. Expected: the sheet slides up showing the original plus all three variants with the current one marked; tapping another variant replaces that chunk's text, closes the sheet, and gives the chunk a left border; reopening the reader preserves the choice.

- [ ] **Step 6: Commit**

```bash
git add miniprogram/components/variant-sheet/ miniprogram/pages/reader/
git commit -m "feat(app): add variant bottom sheet with per-chunk sticky choice"
```

---

### Task 14: Settings page

**Files:**
- Create: `miniprogram/pages/settings/index.js`, `.json`, `.wxml`, `.wxss`

**Interfaces:**
- Consumes: `getSettings`, `setSettings`, `clearProgress`, `DEFAULT_SETTINGS` (Task 9).
- Produces: nothing consumed by later tasks. The reader reads the updated settings on its next `load()`.

Three controls: font size (4 steps), 默认译文风格 (which style applies to chunks with no saved choice), and 清除阅读记录 behind a confirmation dialog.

- [ ] **Step 1: Write the page**

Create `miniprogram/pages/settings/index.json`:

```json
{ "navigationBarTitleText": "设置", "usingComponents": {} }
```

Create `miniprogram/pages/settings/index.js`:

```javascript
import { getSettings, setSettings, clearProgress } from "../../data/local.js";

const STYLE_OPTIONS = [
  { key: "literal", name: "直译严谨" },
  { key: "plain", name: "白话流畅" },
  { key: "gloss", name: "解释加注" },
];

Page({
  data: { settings: null, styleOptions: STYLE_OPTIONS },

  onLoad() {
    this.setData({ settings: getSettings() });
  },

  onFontSize(e) {
    const font_size = Number(e.currentTarget.dataset.size);
    this.setData({ settings: setSettings({ font_size }) });
  },

  onDefaultStyle(e) {
    const default_style = e.currentTarget.dataset.style;
    this.setData({ settings: setSettings({ default_style }) });
  },

  onClearProgress() {
    wx.showModal({
      title: "清除阅读记录",
      content: "将清除全部阅读进度与逐段译文选择。字号与默认风格保留。",
      confirmText: "清除",
      confirmColor: "#c0392b",
      success: (res) => {
        if (!res.confirm) return;
        clearProgress();
        wx.showToast({ title: "已清除", icon: "success" });
      },
    });
  },
});
```

Create `miniprogram/pages/settings/index.wxml`:

```xml
<view class="settings" wx:if="{{settings}}">
  <view class="group">
    <text class="group-label">字号</text>
    <view class="row">
      <view
        wx:for="{{[1,2,3,4]}}"
        wx:key="*this"
        class="pill {{settings.font_size === item ? 'pill-on' : ''}}"
        data-size="{{item}}"
        bindtap="onFontSize"
      >{{item}}</view>
    </view>
  </view>

  <view class="group">
    <text class="group-label">默认译文风格</text>
    <text class="group-hint">未单独选择的段落使用此风格</text>
    <view
      wx:for="{{styleOptions}}"
      wx:key="key"
      class="option {{settings.default_style === item.key ? 'option-on' : ''}}"
      data-style="{{item.key}}"
      bindtap="onDefaultStyle"
    >
      <text class="option-dot">{{settings.default_style === item.key ? '●' : '○'}}</text>
      <text>{{item.name}}</text>
    </view>
  </view>

  <view class="group">
    <view class="danger" bindtap="onClearProgress">清除阅读记录</view>
  </view>
</view>
```

Create `miniprogram/pages/settings/index.wxss`:

```css
.settings { padding: 24rpx; }
.group { background: #fff; border-radius: 16rpx; padding: 28rpx; margin-bottom: 20rpx; }
.group-label { display: block; font-size: 30rpx; font-weight: 600; }
.group-hint { display: block; font-size: 24rpx; color: #8a7f6d; margin-top: 8rpx; }
.row { display: flex; margin-top: 20rpx; }
.pill { width: 88rpx; height: 64rpx; line-height: 64rpx; text-align: center; margin-right: 16rpx;
  background: #efeae0; border-radius: 12rpx; }
.pill-on { background: #b5854b; color: #fff; }
.option { display: flex; align-items: center; margin-top: 20rpx; font-size: 28rpx; }
.option-dot { color: #b5854b; margin-right: 16rpx; }
.option-on { font-weight: 600; }
.danger { text-align: center; color: #c0392b; font-size: 28rpx; padding: 12rpx; }
```

- [ ] **Step 2: Verify in devtools**

From the shelf, open 设置. Expected: changing the font size and reopening the reader changes the type size; changing 默认译文风格 changes the text of chunks with no saved choice while leaving explicitly-chosen chunks alone; 清除阅读记录 prompts, then resets the shelf progress bar while preserving the font size.

- [ ] **Step 3: Commit**

```bash
git add miniprogram/pages/settings/
git commit -m "feat(app): add settings page for font size, default style, and reset"
```

---

### Task 15: Full-corpus translation and README

**Files:**
- Modify: `tools/pipeline/data/sutras.json` (add the remaining sutras)
- Create: `tools/pipeline/data/raw/<slug>.txt` per added sutra
- Modify: `tools/pipeline/data/chunks.json`, `translations.json` (regenerated)
- Create: `README.md`

**Interfaces:**
- Consumes: every pipeline CLI from Tasks 4, 6, 7, 8.
- Produces: the shipping corpus and the operating instructions for it.

Do this **only after** the 类目 compliance gate from the spec has been cleared, and after the 心经 translations have been read and judged good. Those are the two conditions that make the full batch worth paying for.

- [ ] **Step 1: Add the remaining sutras**

Append entries to `tools/pipeline/data/sutras.json` and place matching CBETA source files in `tools/pipeline/data/raw/`. Keep `content_version: 1` for new sutras; bump it only when re-seeding changed content for a sutra already published.

- [ ] **Step 2: Chunk, verify, and freeze**

Run: `npm run chunk`
Expected: prints counts for every sutra. **Verify existing chunk IDs did not move:**

Run: `git diff tools/pipeline/data/chunks.json | grep '^-' | grep '"_id"'`
Expected: no output. Any removed `_id` line means existing chunks shifted, which orphans already-published translations — stop and fix before continuing.

- [ ] **Step 3: Translate and QA**

Run: `npm run translate && npm run qa`
Expected: the batch completes (roughly $8 for a ~300-chunk corpus) and QA prints flags. Review every flagged chunk by hand; re-run the pipeline or hand-edit `translations.json` for the ones that are genuinely bad.

- [ ] **Step 4: Seed and verify in the app**

Run: `npm run seed`
Then open the app in devtools and read through each sutra end to end, opening the variant sheet in several places.

- [ ] **Step 5: Write the README**

Create `README.md`:

````markdown
# 佛典白话 — WeChat Mini App

Buddhist scriptures rendered into modern Chinese, with three translation
variants per passage that readers can switch between.

Design: `docs/superpowers/specs/2026-08-06-buddhist-scripture-reader-design.md`

## Layout

- `tools/pipeline/` — offline Node pipeline: clean → chunk → translate → QA → seed
- `miniprogram/` — the WeChat mini app (native framework, no build step)
- `test/` — Vitest tests for the pipeline and the app's data modules

## Pipeline

```bash
npm install
npm test

npm run chunk              # raw text → data/chunks.json (FROZEN once committed)
npm run translate          # chunks → translations.json via Message Batches
npm run translate xinjing  # ...or one sutra at a time
npm run qa                 # flag suspicious translations for review
npm run seed               # push to CloudBase
```

Environment: `ANTHROPIC_API_KEY` for `translate`; `CLOUDBASE_ENV_ID`,
`CLOUDBASE_SECRET_ID`, `CLOUDBASE_SECRET_KEY` for `seed`.

**Chunk IDs are frozen.** Once `chunks.json` is committed, chunk boundaries
never change — they are the join key for translations, saved reader choices,
and future votes. Re-chunking means a new sutra version, never an in-place edit.

## Mini app

Open the repo root in 微信开发者工具. Set the 云开发环境 ID in
`miniprogram/app.js`. The collections `sutras`, `chunks`, and `translations`
must exist with 所有用户可读 permission. The app makes no LLM calls and ships
no API keys.

## Adding a sutra

1. Add an entry to `tools/pipeline/data/sutras.json`
2. Place the CBETA text at `tools/pipeline/data/raw/<slug>.txt`
3. `npm run chunk` — confirm no existing `_id` lines disappear from the diff
4. `npm run translate <slug> && npm run qa`
5. Review the flagged chunks, then `npm run seed`
````

- [ ] **Step 6: Commit**

```bash
git add README.md tools/pipeline/data/
git commit -m "feat: translate full v1 corpus and document the pipeline"
```

---

## Self-Review Notes

**Spec coverage.** Architecture and data model → Tasks 8, 9, 10. Reader UX (shelf, layout-A reader, original reveal, variant sheet, progress, settings) → Tasks 11–14. Translation pipeline (clean, chunk, three personas, glossary, context window, batch API, QA gate) → Tasks 2–8. Error handling table → Tasks 9 (silent write failures), 11 and 12 (retry states), 13 (missing variants filtered out of the sheet). Testing section → Tasks 1, 3 (chunker determinism, plus the CLI-level determinism check in Task 4), 9. Risk 2 (translation quality) is gated in Task 6 Step 4; risk 1 (类目) is gated at Task 15's opening; risk 3 (CloudBase for 境外主体) surfaces at Task 8 Step 4, where `repo.js` remains the single swap point.

**Not covered by any task, by design.** The spec's open questions — CBETA license terms, CloudBase region rules for 境外主体, and which second and third sutras ship — are decisions, not code. They gate Task 15 rather than being implemented by it.
