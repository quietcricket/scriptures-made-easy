import { STYLES } from "./styles.js";

export const SCHEMA_VERSION = 1;

export function buildBundle({ sutras, chunks, translations }) {
  const published = new Set(STYLES.map((s) => s.key));
  const byChunk = new Map();
  for (const tr of translations) {
    if (!published.has(tr.style)) continue;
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
        section: sutra.sections?.[chunk.seq],
        translations: byChunk.get(chunk._id) ?? {},
      })),
    };

    manifestEntries.push({
      slug: sutra.slug,
      title: sutra.title,
      short_title: sutra.short_title,
      description: sutra.description,
      length_note: sutra.length_note,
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
