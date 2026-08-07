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

    // Flag empty variants before length checks
    for (const v of variants) {
      if (!v.text.trim()) {
        flags.push({ chunk_id: chunk._id, style: v.style, reason: "empty" });
      }
    }

    if (variants.length >= 2) {
      const mid = median(variants.map((v) => v.text.length));
      if (mid > 0 && isFinite(mid)) {
        for (const v of variants) {
          const ratio = v.text.length / mid;
          if (ratio < SHORT_RATIO || ratio > LONG_RATIO) {
            flags.push({ chunk_id: chunk._id, style: v.style, reason: "length_outlier" });
          }
        }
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
