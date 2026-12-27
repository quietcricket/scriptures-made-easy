import { spawn } from "node:child_process";
import { existsSync, mkdtempSync, readFileSync, renameSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { buildBatches, translateAll, MODEL } from "../src/translate.js";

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

// data/glossary.<slug>.json, where there is one, adds terms and guidance for that text alone.
const extras = {};
for (const slug of new Set(chunks.map((c) => c.sutra_slug))) {
  if (existsSync(join(dataDir, `glossary.${slug}.json`))) extras[slug] = read(`glossary.${slug}.json`);
}

const jobs = buildBatches({
  chunks,
  glossary: read("glossary.json"),
  existing,
  extras,
  size: Number(process.env.FOJING_BATCH ?? 8),
}).slice(0, Number(process.env.FOJING_LIMIT ?? Infinity));
const remaining = jobs.reduce((sum, job) => sum + job.items.length, 0);
console.log(`${chunks.length} chunks — ${remaining} to translate in ${jobs.length} requests`);

const CODEX_TIMEOUT_MS = 180_000;

/**
 * One `codex exec` per job. The reply is read from -o rather than parsed out of stdout.
 *
 * stdio MUST be ["ignore", "pipe", "pipe"] here. If Node is allowed to give the child
 * an open stdin *pipe* (the default when spawning, and what `promisify(execFile)` also
 * does), `codex exec` detects the piped stdin and blocks forever waiting to
 * "read additional input from stdin" that this caller never sends and never closes.
 * Every invocation hangs indefinitely — it looks like a rate-limit or concurrency
 * problem but is actually just an unread, unclosed pipe. Ignoring stdin outright is
 * what makes codex treat the run as non-interactive and proceed immediately.
 */
function runCodex(prompt) {
  const dir = mkdtempSync(join(tmpdir(), "fojing-"));
  const outFile = join(dir, "out.txt");

  return new Promise((resolve, reject) => {
    const child = spawn(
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
      { stdio: ["ignore", "pipe", "pipe"] },
    );

    let stderr = "";
    child.stderr.on("data", (chunk) => {
      stderr += chunk;
    });
    // stdout is not consumed for its content (the reply comes from -o), but it must
    // still be drained so the child cannot block on a full pipe buffer.
    child.stdout.on("data", () => {});

    const timer = setTimeout(() => {
      child.kill("SIGKILL");
      reject(new Error(`codex exec timed out after ${CODEX_TIMEOUT_MS}ms`));
    }, CODEX_TIMEOUT_MS);
    timer.unref?.();

    child.on("error", (error) => {
      clearTimeout(timer);
      reject(error);
    });

    child.on("close", (code) => {
      clearTimeout(timer);
      if (code === 0) {
        try {
          resolve(readFileSync(outFile, "utf8"));
        } catch (error) {
          reject(error);
        }
      } else {
        reject(new Error(`codex exec exited ${code}: ${stderr.trim()}`));
      }
    });
  }).finally(() => {
    rmSync(dir, { recursive: true, force: true });
  });
}

// Writes atomically: a kill mid-write must never leave translations.json truncated
// or corrupt, since the next run loads it straight back in as `existing`.
function flush(records) {
  const sorted = [...records].sort((a, b) => a._id.localeCompare(b._id));
  const tmpPath = `${translationsPath}.tmp-${process.pid}`;
  writeFileSync(tmpPath, JSON.stringify(sorted, null, 2) + "\n");
  renameSync(tmpPath, translationsPath);
}

// Persisted incrementally so a run killed partway through (roughly 20 minutes for
// the full corpus) doesn't lose everything it already completed. Flushed every 10
// successful translations rather than after every single one to avoid rewriting a
// (potentially large) file hundreds of times.
const persisted = [...existing];
let sinceFlush = 0;

const { translations, failures } = await translateAll({
  jobs,
  existing,
  run: runCodex,
  concurrency: Number(process.env.FOJING_CONCURRENCY ?? 6),
  onProgress: (done, total) => {
    if (done % 10 === 0 || done === total) console.log(`  ${done}/${total}`);
  },
  onRecord: (record) => {
    persisted.push(record);
    sinceFlush++;
    if (sinceFlush >= 10) {
      flush(persisted);
      sinceFlush = 0;
    }
  },
});

// Sorted so re-runs produce a stable diff rather than reordering the whole file.
translations.sort((a, b) => a._id.localeCompare(b._id));
flush(translations);
console.log(`wrote ${translations.length} translations`);

if (failures.length > 0) {
  console.error(`${failures.length} failed — re-run to retry just these:`);
  for (const f of failures) console.error(`  ${f.id}: ${f.error}`);
  process.exitCode = 1;
}
