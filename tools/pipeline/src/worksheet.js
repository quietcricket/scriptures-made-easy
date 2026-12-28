import { PROMPT_VERSION } from "./translate.js";
import { STYLES } from "./styles.js";

const idOf = (chunk) => `${chunk._id}::${STYLES[0].key}`;

/** The lines still to translate, to fill in by hand or in any chat window. */
export function buildWorksheet({ chunks, existing }) {
  const done = new Set(existing.map((t) => t._id));
  return chunks
    .filter((chunk) => !done.has(idOf(chunk)))
    .map((chunk) => ({ id: chunk._id, original: chunk.original, text: "" }));
}

/** Turns the filled lines into records. Blank lines are left for later; finished ones are never replaced. */
export function readWorksheet({ rows, chunks, existing, model = "human", now = () => new Date().toISOString() }) {
  const byId = new Map(chunks.map((chunk) => [chunk._id, chunk]));
  const done = new Set(existing.map((t) => t._id));
  const records = [];
  const skipped = [];
  for (const row of rows) {
    const chunk = byId.get(row.id);
    if (!chunk) throw new Error(`no such line: ${row.id}`);
    if (chunk.original !== row.original) throw new Error(`the original of ${row.id} does not match this line`);
    if (!row.text?.trim()) continue;
    if (done.has(idOf(chunk))) {
      skipped.push(row.id);
      continue;
    }
    done.add(idOf(chunk));
    records.push({
      _id: idOf(chunk),
      chunk_id: chunk._id,
      style: STYLES[0].key,
      text: row.text.trim(),
      model,
      prompt_version: PROMPT_VERSION,
      created_at: now(),
    });
  }
  return { records, skipped };
}
