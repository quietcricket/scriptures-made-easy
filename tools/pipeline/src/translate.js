import { STYLES, buildSystemPrompt, buildUserPrompt, buildBatchPrompt } from "./styles.js";
import { CommandNotFound } from "./translators.js";

export const PROMPT_VERSION = 1;

/**
 * One job per (chunk, style). The prompt is a single string, so the system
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
 * Like buildJobs, but asks for several consecutive missing lines at once. A long
 * text then needs far fewer requests, and its wording stays steadier line to line.
 * `extras` holds per-sutra { guidance, terms } laid over the shared glossary.
 */
export function buildBatches({ chunks, glossary, existing = [], extras = {}, size = 8, context = 2 }) {
  const done = new Set(existing.map((t) => t._id));
  const batches = [];
  for (const style of STYLES) {
    const systems = new Map();
    let batch = null;
    chunks.forEach((chunk, i) => {
      const id = `${chunk._id}::${style.key}`;
      if (done.has(id)) return;
      const slug = chunk.sutra_slug;
      if (!batch || batch.slug !== slug || batch.end !== i || batch.items.length >= size) {
        batch = { slug, start: i, end: i, style: style.key, items: [] };
        batches.push(batch);
      }
      batch.items.push({ id, chunkId: chunk._id, original: chunk.original });
      batch.end = i + 1;
      if (!systems.has(slug)) {
        const extra = extras[slug] ?? {};
        const system = buildSystemPrompt(style, { ...glossary, ...extra.terms });
        systems.set(slug, extra.guidance ? `${system}\n\n${extra.guidance}` : system);
      }
      batch.system = systems.get(slug);
    });
  }
  return batches.map(({ slug, start, end, style, items, system }) => {
    const near = (from, to) =>
      chunks.slice(Math.max(0, from), to).filter((c) => c.sutra_slug === slug).map((c) => c.original).join("\n");
    return {
      id: items[0].id,
      style,
      items,
      prompt: `${system}\n\n---\n\n${buildBatchPrompt({
        prev: near(start - context, start),
        lines: items.map((item) => item.original),
        next: near(end, end + context),
      })}`,
    };
  });
}

/** Reads a batch reply. Anything but one non-empty text per line is an error, so the batch is retried whole. */
export function parseBatch(reply, count) {
  const found = JSON.parse(reply.slice(reply.indexOf("{"), reply.lastIndexOf("}") + 1));
  const texts = Array.from({ length: count }, (_, i) => found[i + 1]);
  if (Object.keys(found).length !== count || texts.some((t) => typeof t !== "string" || !t.trim())) {
    throw new Error(`expected ${count} lines in the reply`);
  }
  return texts.map((t) => t.trim());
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
  model,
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
          const reply = (await run(job.prompt, job)).trim();
          if (!reply) throw new Error("empty response");
          const items = job.items ?? [job];
          const texts = job.items ? parseBatch(reply, items.length) : [reply];
          items.forEach((item, i) => {
            const record = {
              _id: item.id,
              chunk_id: item.chunkId,
              style: job.style,
              text: texts[i],
              model,
              prompt_version: PROMPT_VERSION,
              created_at: now(),
            };
            translations.push(record);
            if (onRecord) onRecord(record);
          });
          lastError = null;
          break;
        } catch (error) {
          lastError = error;
          if (error instanceof CommandNotFound) throw error;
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
