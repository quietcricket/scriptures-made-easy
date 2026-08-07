# 佛典白话阅读器 — WeChat Mini App (v1 Design)

**Date:** 2026-08-06
**Status:** SUPERSEDED by `2026-08-07-android-reader-design.md`

> The WeChat mini app was abandoned: the 类目 approval needed for religious content is
> not obtainable by an individual, and the overseas-主体 workaround existed only to route
> around that. The target is now an Android APK. The translation pipeline, the chunk-ID
> contract, and the reader UX design in this document all carry over unchanged; the
> mini-app architecture, CloudBase storage, and compliance sections do not.

## Summary

A WeChat mini app that presents Buddhist scriptures in easier-to-understand modern
Chinese. Each chunk of scripture has three pre-generated LLM translations in
distinct styles; readers switch between them per chunk when a translation doesn't
work for them. The app also functions as a basic ebook reader: reading progress,
font size, and the classical original on demand.

v1 ships the reader and the three variants only. Voting and user-submitted
translations are deliberately deferred to v2/v3, but the data model and the
variant-switching UI are shaped so they slot in without rework.

## Goals

- Make classical Buddhist scripture readable to a modern Chinese reader.
- When a translation reads badly, let the reader fix that specific passage by
  switching to another rendering — not abandon the text.
- Behave like a competent ebook reader: remember where I was, let me set type size.

## Non-goals (v1)

Voting, user-submitted translations, accounts UI, full-text search, audio,
night mode, cross-device progress sync.

## Scope

- **Corpus:** 1–3 short sutras (e.g. 心经, 金刚经, 坛经).
- **Source text:** CBETA 电子佛典. License terms for mini-app use to be confirmed
  before publication.
- **Translations:** pre-generated offline in batch; the app never calls an LLM.

## Architecture

No cloud functions in v1. Collections are set to 所有用户可读 and the client queries
the CloudBase database directly via the mini-app SDK. Reading progress is local
only, so nothing writes to the cloud.

```
Build time (developer machine)              Runtime (mini app)
┌──────────────────────────┐                ┌─────────────────┐
│ CBETA text               │                │ 书架 shelf      │
│   ↓ chunker (3-5 sent)   │                │   ↓             │
│ chunks.json (frozen IDs) │                │ 阅读 reader     │
│   ↓ LLM × 3 styles       │   seed script  │   ↓ fetch once  │
│ translations.json        │ ─────────────→ │ wx.storage cache│
│   ↓ manual QA            │   CloudBase DB │   ↓             │
└──────────────────────────┘                │ 设置 settings   │
                                            └─────────────────┘
```

### Data model

Three CloudBase collections:

```js
sutras       { _id, slug, title, cbeta_id, chunk_count, order, content_version }
chunks       { _id: "xinjing-0007", sutra_slug, seq, original }
translations { _id, chunk_id, style: "literal"|"plain"|"gloss",
               text, model, prompt_version, created_at }
```

`chunks._id` is the join key for translations, local variant choices, and future
votes. **Chunk IDs are frozen once generated.** Re-chunking produces a new sutra
version; chunk documents are never mutated in place, because doing so orphans
every translation, saved variant choice, and (later) vote that references them.

### Local storage (`wx.setStorage`)

```js
progress  { [sutra_slug]: { seq, updated_at } }
variants  { [chunk_id]: "plain" }        // per-chunk sticky choice
settings  { font_size, theme, default_style }
cache     { [sutra_slug]: { content_version, chunks[], translations{} } }
```

The client compares the sutra's `content_version` against its cached copy and
refetches only when it has been bumped.

### Module boundaries

Each module has one job and can be swapped without touching the others:

- `data/repo.js` — the only module that knows CloudBase exists. Returns sutras,
  chunks, and translations. Swapping to static JSON touches this file alone.
- `data/local.js` — progress, variant choices, settings. A pure `wx.storage` wrapper.
- `pages/reader/` — rendering and gestures. Talks only to the two modules above.
- `tools/pipeline/` — a separate Node project; not shipped in the app bundle.

## Reader UX

Three pages: 书架 (shelf) → 阅读 (reader) → 设置 (settings).

**Shelf.** Lists the sutras, each with a progress bar and a 继续阅读 action that
jumps to the saved chunk. Tapping the title starts from the beginning.

**Reader.** Modern translation only, one continuous vertical scroll (three short
sutras all fit; no pagination). Each chunk carries a collapsed `⌄ 原文` control
that expands the classical text inline, independent of which variant is selected.

```
┌─────────────────────────┐
│ ‹  心经          Aa  ⋯  │
├─────────────────────────┤
│ 观自在菩萨在深入修行智慧 │
│ 的时候,看清了构成身心的│
│ 五种要素都是空的,因此渡│
│ 过了一切苦难。          │
│                         │
│  ⌄ 原文                 │
│                         │
│ 舍利子啊,物质现象与空性│
│ 并没有分别...           │
├─────────────────────────┤
│        第 3 / 24 段     │
└─────────────────────────┘
```

A chunk whose variant differs from the default gets a subtle left border, so the
reader can see what they changed.

**Variant sheet.** Tapping a chunk body opens a bottom sheet showing the original
plus the full text of all three translations, current one marked. Tapping one
applies it, closes the sheet, and saves the choice to `variants[chunk_id]`.
Showing all three in full is the point — comparison is the feature.

```
┌─────────────────────────┐
│ 换个说法            ✕   │
├─────────────────────────┤
│ 原文                    │
│ 观自在菩萨行深般若波罗蜜│
│ 多时,照见五蕴皆空...   │
├─────────────────────────┤
│ ● 直译严谨      (当前)  │
│   观自在菩萨修行深般若..│
├─────────────────────────┤
│ ○ 白话流畅              │
│   观世音菩萨在深入修行..│
├─────────────────────────┤
│ ○ 解释加注              │
│   观自在菩萨(即观世音)..│
└─────────────────────────┘
```

Voting controls and a 我来译 entry point slot into this sheet in v2/v3 with no
layout rework.

**Progress tracking.** An intersection observer identifies the topmost visible
chunk as the current position; writes to storage are debounced (~1s). Restoring
scrolls to that chunk's id via `wx.pageScrollTo`.

**Settings.** Font size (4 steps), 默认译文风格 (which of the three styles is the
default for chunks with no saved choice), 清除阅读记录.

The global default style plus per-chunk override means a reader who prefers
白话流畅 sets it once, and can still override individual bad chunks from the sheet.

## Translation pipeline

A separate Node project under `tools/pipeline/`, not part of the mini-app bundle.

```
CBETA text
  ↓ 1. fetch + clean   strip markup, keep punctuation and 品 boundaries
  ↓ 2. chunk           3-5 sentences, split on 。！？, target 120-200 chars
      → chunks.json    FROZEN, committed to git
  ↓ 3. translate ×3    Claude API via Message Batches
      → translations.json
  ↓ 4. manual QA
  ↓ 5. seed            push to CloudBase collections
```

**Model:** `claude-opus-5`. Classical-to-modern translation is a judgment task and
the quality of the three variants *is* the product. At this corpus size there is no
reason to trade quality for cost.

**Cost:** roughly 300 chunks × 3 variants ≈ 900 requests at ~1.5k input / ~400
output tokens each — about $16 at standard rates, about $8 through the Message
Batches API (50% discount, results within an hour). Cheap enough to re-run the
whole corpus whenever the prompts improve.

**Request shape:**

```
system (identical across all requests for a given style — prompt-cached):
  - role: 佛典白话翻译
  - style persona (one of three)
  - glossary: 般若→智慧, 五蕴→构成身心的五种要素,
    波罗蜜多→到彼岸, 舍利子→(人名,佛弟子), ...
user:
  - previous chunk original   (context only, not translated)
  - THIS chunk original       (translate this)
  - next chunk original       (context only, not translated)
```

The glossary forces term consistency: without it, one chunk renders 般若 as 智慧 and
the next as 般若智, which reads as carelessness. The ±1 chunk of context keeps
pronouns and referents from breaking at chunk boundaries.

**The three styles:**

| style key | 名 | description |
|---|---|---|
| `literal` | 直译严谨 | Close to the source, preserves structure, minimal addition |
| `plain` | 白话流畅 | Natural modern Chinese, readability first |
| `gloss` | 解释加注 | Adds brief inline gloss for terms and allusions |

Same prompt scaffold with a different persona block, so the shared prefix stays
cacheable while the variants remain genuinely distinct.

**QA gate.** A script flags any chunk where one variant is under 50% or over 250%
of the median variant length, or where a glossary term survived untranslated. Those
are reviewed by hand; at 300 chunks, hand review of the whole set is feasible.

## Error handling

| Failure | Behavior |
| --- | --- |
| CloudBase fetch fails, cache present | Serve from cache silently |
| CloudBase fetch fails, no cache | Full-page retry state with a 重试 button |
| A chunk is missing one variant | Sheet lists the available variants; no crash |
| Storage write fails | Silent. Progress is best-effort and never blocks reading |

## Testing

- **Chunker determinism** — the one test that must exist. Same input must produce
  byte-identical chunk IDs and boundaries, because chunker drift corrupts every
  downstream artifact.
- **`data/local.js`** — unit tests for reading, writing, and clearing progress,
  variants, and settings.
- **App** — manual, via mini-app devtools. Automated mini-app UI testing is not
  worth the setup at this size.

## Compliance and market

The app targets an **overseas (境外) 主体**. This removes the ICP 备案 requirement
and the mainland 互联网宗教信息服务许可证 path, and mini apps are not geo-restricted
by default, so mainland users can generally open an overseas-subject mini app.

Two constraints follow:

1. 境外主体 registration supports 企业、个体工商户、政府、学校、其他组织 — **not
   individuals.** A registered non-mainland entity is required.
2. Removing 备案 does not remove 内容审核. Mini apps must declare a service 类目,
   and religious categories require 资质. Whether a Buddhist scripture reader passes
   类目 selection is not answerable from documentation; the only real test is
   attempting 类目 selection in the 小程序后台 once the entity is registered.

**Gate:** confirm 类目 feasibility before spending on the full translation batch.
The translation run is the only meaningful sunk cost, and it is small.

Sources:
[境外主体支持类型](https://developers.weixin.qq.com/community/business/doc/0006eaf7f14ae8155172387406b80d) ·
[境外业务注册认证常见问题](https://developers.weixin.qq.com/community/develop/article/doc/000e64388c0f107faf739efcd66813)

## Risks

1. **类目 review rejection** — highest risk, and not a technical one. Gated before
   translation spend, per above.
2. **Translation quality** — if the three variants aren't actually good, the app
   has no reason to exist. Mitigate by translating 心经 alone first (~10 chunks,
   under $1), reading it, judging it, and only then committing to the rest.
3. **CloudBase availability for 境外主体** — region and quota rules differ from
   mainland subjects; verify early. Fallback is static JSON on any HTTPS host,
   which needs no 备案 for an overseas subject, and is a `data/repo.js`-only change.
4. **Progress loss on reinstall** — accepted v1 tradeoff of local-only storage.
5. **CBETA license terms for mini-app distribution** — confirm before publication.

## Open questions

- CBETA license terms for use in a distributed mini app (attribution form,
  commercial-use restrictions).
- CloudBase resource region and quota rules for 境外主体; whether the static-JSON
  fallback is needed.
- Which specific sutras ship in v1 (心经 is certain; the second and third are not
  yet fixed).
