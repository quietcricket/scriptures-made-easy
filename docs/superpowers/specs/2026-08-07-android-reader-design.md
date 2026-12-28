# 佛典白话阅读器 — Android App (v1 Design)

**Date:** 2026-08-07
**Status:** Approved design
**Supersedes:** `2026-08-06-buddhist-scripture-reader-design.md` (WeChat mini app)

## Why this replaces the mini-app design

The mini-app version required an 互联网宗教信息服务许可证 or a 类目 approval that no
individual can obtain, and the whole overseas-主体 workaround existed only to route
around that. An Android APK distributed by direct sideload has no review gate at all.
It also removes the 2MB package limit and the CloudBase dependency, and — practically
important for this project — an Android build runs entirely headless over SSH, so the
app is testable on the same machine as the pipeline.

**What carries over unchanged:** the entire offline translation pipeline (clean → chunk →
three style variants → QA), the chunk-ID contract, and the reader UX design. Those were
never mini-app-specific.

## Summary

An Android app that presents Buddhist scriptures in easier-to-understand modern Chinese.
Each chunk of scripture has three pre-generated LLM translations in distinct styles;
readers switch between them per chunk when a translation doesn't work for them. The app
also functions as a basic ebook reader: reading progress, font size, and the classical
original on demand.

v1 ships the reader and the three variants only. Voting and user-submitted translations
are deferred, but the data model and the variant-switching UI are shaped so they slot in
without rework.

## Goals

- Make classical Buddhist scripture readable to a modern Chinese reader.
- When a translation reads badly, let the reader fix that specific passage by switching
  to another rendering — not abandon the text.
- Behave like a competent ebook reader: remember where I was, let me set type size, work
  with no network.

## Non-goals (v1)

Voting, user-submitted translations, accounts, full-text search, audio, cross-device
sync, iOS, Play Store listing.

## Scope

- **Corpus:** 1–3 short sutras (e.g. 心经, 金刚经, 坛经).
- **Source text:** CBETA 电子佛典. License terms to be confirmed before public distribution.
- **Translations:** pre-generated offline in batch; the app never calls an LLM.
- **Platform:** Android, minSdk 26 (Android 8.0), targetSdk 35.
- **Distribution:** direct APK sideload. No store.

## Architecture

Three pieces: an offline pipeline, a dumb static host, and the app.

```
Build machine (this box)                EC2                      Android device
┌──────────────────────────┐      ┌──────────────┐      ┌──────────────────────┐
│ CBETA text               │      │ nginx (TLS)  │      │ first launch:        │
│   ↓ clean → chunk        │      │              │      │   seed from assets   │
│ chunks.json (frozen IDs) │      │ /manifest.json      │   ↓                  │
│   ↓ LLM × 3 styles       │ rsync│ /sutras/     │ HTTPS│ sync: compare        │
│ translations.json        │ ────→│   xinjing.json ────→│   content_version    │
│   ↓ QA                   │      │   jingang.json      │   ↓ fetch changed    │
│   ↓ build deploy bundle  │      └──────────────┘      │ Room (content)       │
└──────────────────────────┘                            │ DataStore (prefs)    │
   also copied into app/src/main/assets/seed/           └──────────────────────┘
```

The server is a static file host. There is no API, no auth, and no writes — v1 has
nothing to write. When voting arrives it will need a real endpoint; that is a v2
decision, and the app's repository layer is the seam where it lands.

### Wire format

`manifest.json` is the only document the app polls:

```json
{
  "schema": 1,
  "sutras": [
    { "slug": "xinjing", "title": "般若波罗蜜多心经", "order": 1,
      "chunk_count": 12, "content_version": 1 }
  ]
}
```

`sutras/<slug>.json` carries one sutra whole — at this corpus size there is no reason
to page it:

```json
{
  "slug": "xinjing",
  "content_version": 1,
  "chunks": [
    { "id": "xinjing-0000", "seq": 0, "original": "…",
      "translations": { "literal": "…", "plain": "…", "gloss": "…" } }
  ]
}
```

**Chunk IDs are frozen.** Once published, a chunk's `id` and boundaries never change —
they are the join key for translations, saved reader choices, and future votes.
Re-chunking means a new sutra version, never an in-place edit. `content_version` is
bumped whenever a sutra's published content changes; the app compares it and refetches
only that sutra.

### Storage on device

- **Room** — content and per-chunk choices, because they are queried by key and ordered
  by `seq`: tables `sutra`, `chunk`, `translation`, `variant_choice`.
- **DataStore (Preferences)** — reading progress per sutra, font size, default style.
  Small, flat, and read on every screen.

### Module boundaries

- `data/remote/` — the only package that knows the base URL and HTTP exist.
- `data/local/` — Room DAOs and DataStore. No network knowledge.
- `data/seed/` — reads the bundled assets on first run. Same wire format as remote, so
  it goes through the same parser.
- `data/ScriptureRepository` — the single seam the UI talks to. Owns the
  seed-then-sync policy. Swapping the static host for a real API is a change here and in
  `data/remote/` only.
- `ui/shelf`, `ui/reader`, `ui/settings` — Compose screens plus their ViewModels. No
  storage or network knowledge.
- `tools/pipeline/` — the existing Node project, unchanged and unaware of Android.

### Sync policy

On first launch the app loads the bundled seed so it is useful with no network at all.
On every launch it fetches `manifest.json` in the background; for each sutra whose
`content_version` exceeds the stored one, it downloads that sutra and replaces its rows
in one transaction. A failed sync is silent — the reader keeps whatever it has. Content
never disappears because the network is down.

## Reader UX (current, 2026-12-26)

Replaces the shelf, variant sheet and settings screens described in the next section.
Clickable reference: `docs/prototypes/line-reader.html`.

- **The unit is the line.** 心经 is 16 hand-cut lines, one per line of `data/raw/xinjing.txt`
  (`"split": "line"` in `sutras.json`). IDs were re-cut before anything was published; they
  freeze at first publication.
- **Opening screen.** First visit: a famous line and one button. Later: the line last reached.
  Below, every sutra with its subject, length and status. 管理经文 at the bottom hides sutras
  the reader does not want; their progress is kept. 关于 is beside it.
- **Reader.** One translation, 白话. The bottom bar switches 对读 (both texts) / 白话 / 原文;
  in the last two, tapping a line reveals the hidden text. Dotted words open a note from
  `data/terms.json`. The title opens the contents. (Revised 2026-12-27: 字面 and 详解 were
  dropped. Their existing texts stay in `data/translations.json`, unpublished.)
- **About.** Purpose, how to read, AI-translation disclosure, source, privacy, and
  清除阅读记录.
- **Seed.** Bundled content newer than what is stored now replaces it on launch.

## Reader UX (superseded 2026-12-26)

Three screens: shelf → reader → settings.

**Shelf.** A list of sutras, each with title, reading status, and a progress bar once
started. Tapping the card or `继续阅读` resumes at the saved chunk; `从头开始` is a separate,
smaller action. (Revised 2026-12-26: tapping used to restart from the beginning.)

**Reader.** Modern translation only, one `LazyColumn`. Each chunk carries a collapsed
`⌄ 原文` control that expands the classical text inline, independent of which variant is
selected. A chunk whose style differs from the default gets a subtle start-edge accent.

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

Long passages are broken into paragraphs at sentence ends for display only; chunk IDs and
stored text are untouched. `Aa` opens type size and default style without leaving the page.
Colours follow the system light/dark setting.

**Variant sheet.** Tapping a chunk, or the visible `换个说法` button below it, opens a `ModalBottomSheet`
with one tab per available translation, opening on the current one. Flipping tabs previews a
rendering in place; `使用此译文` applies it and persists the choice for that chunk. The
classical original sits below the translation. Comparison is the feature: flipping in place
keeps the same sentence in view. (Revised 2026-12-26: all three used to be stacked in full,
which meant screens of scrolling at real passage lengths.) Voting controls and a 我来译 entry
can slot in beside the apply button later.

```
┌─────────────────────────┐
│ 选择译文                │
│ 直译严谨 白话流畅 解释加注│
│          ────────       │
│ 观自在菩萨深入修行般若..│
│                         │
│ 原文                    │
│ 观自在菩萨,行深般若..   │
├─────────────────────────┤
│      [ 使用此译文 ]     │
└─────────────────────────┘
```

**Progress tracking.** The reader observes the `LazyListState`'s first visible item index
and writes it to DataStore, debounced. Restoring scrolls to that index.

**Settings.** Font size (4 steps), 默认译文风格 (which style applies to chunks with no
saved choice), 清除阅读记录.

A global default plus per-chunk override means a reader who prefers 白话流畅 sets it
once and can still override individual bad chunks.

## Translation pipeline

Unchanged from the superseded design and already partly built. A Node project under
`tools/pipeline/`:

```
CBETA text
  ↓ clean            strip markup, keep punctuation and 品 boundaries
  ↓ chunk            3-5 sentences, frozen zero-padded IDs
  ↓ translate ×3     Codex CLI, gpt-5.6-sol, resumable, 6-way concurrent
  ↓ QA               flag length outliers, untranslated glossary terms, missing variants
  ↓ publish          emit manifest.json + sutras/<slug>.json, rsync to EC2,
                     and copy the same files into app/src/main/assets/seed/
```

The publish step replaces the superseded design's CloudBase seeding. It is the only
pipeline stage that changed.

> **Updated 2026-12-28.** Translation no longer depends on Codex or on one model. Lines can come
> from a filled-in worksheet or from any command that reads a prompt and prints an answer
> (`codex` and `claude` are built in), eight lines to a request. Only `plain` is translated, and
> each record names its model. See "Ways to translate" in `README.en.md`. The rest of this
> section describes the first run.

**Model:** `gpt-5.6-sol`, driven through the locally installed Codex CLI
(`codex exec`), authenticated by the developer's existing ChatGPT login. There is no API
key and no per-token billing. Classical-to-modern translation is a judgment task and the
quality of the three variants *is* the product.

**Throughput, not cost.** Codex has no batch endpoint, so each of the ~900 passage-style
pairs is its own invocation of roughly 7 seconds: about two hours serial, about twenty
minutes six-way concurrent. Two properties follow and are requirements rather than
niceties — the runner is **resumable** (a run that dies at job 600 skips the first 599 on
restart) and **retried** (one flaky invocation cannot poison a long run; persistent
failures are reported at the end and never abort it).

**The three styles** (keys are exact, and are used as JSON keys, Room column values, and
DataStore values — they must match everywhere): `literal` 直译严谨, `plain` 白话流畅,
`gloss` 解释加注.

A shared glossary (般若→智慧, 五蕴→构成身心的五种要素, …) is injected into every system
prompt so terminology stays consistent across chunks, and each request carries the
previous and next chunk as untranslated context so pronouns don't break at boundaries.

## Error handling

| Failure | Behavior |
| --- | --- |
| Manifest fetch fails | Silent. Reader keeps existing content |
| Sutra download fails mid-way | Transaction rolls back; the old version stays intact |
| No content at all (seed missing and network down) | Shelf shows an empty state with 重试 |
| A chunk is missing one variant | Sheet lists the variants that exist; no crash |
| DataStore write fails | Silent. Progress is best-effort and never blocks reading |
| Cleartext HTTP attempted | Blocked by default network security config — this is intended |

## Testing

Everything below runs headless over SSH on the build machine.

- **Chunker determinism** (JS, Vitest) — the one test that must exist. Already built:
  same input yields byte-identical chunk IDs and boundaries.
- **Pipeline units** (JS, Vitest) — cleaner, chunker, QA flagging, publish bundle shape.
- **App units** (Kotlin, JVM `./gradlew test`) — sync version-comparison logic, wire-format
  parsing, repository seed-then-sync policy, variant resolution (saved choice vs default).
- **Room DAOs** — in-memory database tests.
- **Compose UI tests** — instrumented, require a device or emulator. Deferred; the app is
  verified by hand on a real phone via `adb install`.

## Distribution

Direct APK sideload. `./gradlew assembleDebug` produces the APK on the build machine;
`adb install` or a file transfer puts it on the phone. No store account, no review, no
privacy policy required at this stage.

The APK is unsigned-for-release in v1 (debug-signed). A release keystore is needed before
distributing to anyone else, and must not be committed.

## Risks

1. **Translation quality** — now the top risk, since the compliance risk is gone. If the
   three variants aren't meaningfully different and genuinely good, the app has no reason
   to exist. Mitigate by translating 心经 alone first (~10 chunks, under $1), reading it,
   and only then committing to the rest.
2. **TLS on the EC2 host** — Android blocks cleartext HTTP by default. The host needs a
   real domain and certificate. A bare `http://<ip>/` will fail with a non-obvious network
   error rather than an explicit refusal.
3. **CBETA license terms** for redistribution inside an APK — confirm before sharing the
   build with anyone.
4. **Chunk-ID drift** — the standing structural risk. Any change to the chunker after
   content is published orphans translations and saved reader choices.
5. **Android SDK toolchain on the build box** — must be installed and licensed before the
   first Gradle build; a one-time setup cost.

## Open questions

- CBETA license terms for redistribution in a compiled app.
- The EC2 host's domain name and TLS setup (needed before the app can sync at all).
- Which specific sutras ship in v1 (心经 is certain; the second and third are not fixed).
- Whether the seed bundled in assets should be the full corpus or only 心经, trading APK
  size against first-launch completeness.
