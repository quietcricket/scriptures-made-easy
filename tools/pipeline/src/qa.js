import { STYLES } from "./styles.js";

export function flagTranslations({ chunks, translations, glossary }) {
  const flags = [];
  const byChunk = new Map();
  const checked = new Set(STYLES.map((s) => s.key));
  for (const tr of translations) {
    if (!checked.has(tr.style)) continue;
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

    for (const v of variants) {
      if (!v.text.trim()) {
        flags.push({ chunk_id: chunk._id, style: v.style, reason: "empty" });
      }
    }

    for (const v of variants) {
      for (const [term, rendering] of Object.entries(glossary)) {
        // Skip self-mapping entries: they pin a term rather than translate it,
        // so there is nothing to detect as untranslated.
        if (term === rendering) continue;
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
