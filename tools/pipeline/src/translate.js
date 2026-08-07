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
  onRecord = null,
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
          const record = {
            _id: job.id,
            chunk_id: job.chunkId,
            style: job.style,
            text,
            model: MODEL,
            prompt_version: PROMPT_VERSION,
            created_at: now(),
          };
          translations.push(record);
          if (onRecord) onRecord(record);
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
