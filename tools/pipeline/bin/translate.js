import { spawn } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { buildJobs, translateAll, MODEL } from "../src/translate.js";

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
