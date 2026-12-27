const HEADING_RE = /(?:分|品)第[一二三四五六七八九十百]+$/;

const MAX_SENTENCES = 5;
const MIN_SENTENCES = 3;
const MIN_CHARS = 120;

// Split on 。!? (both half- and full-width), keeping the terminator and any
// trailing closing quote with the sentence it ends.
function splitSentences(paragraph) {
  const matches = paragraph.match(/[^。!?！？]*[。!?！？]+[」』"']*/g);
  if (!matches) return paragraph.trim() ? [paragraph] : [];
  const consumed = matches.join("").length;
  const tail = paragraph.slice(consumed);
  return tail.trim() ? [...matches, tail] : matches;
}

// For sutras read line by line: each non-empty line of the source is one chunk,
// so the line breaks in data/raw/<slug>.txt are the hand-checked boundaries.
export function chunkLines({ slug, text }) {
  return text
    .split("\n")
    .filter((line) => line.trim())
    .map((original, seq) => ({
      _id: `${slug}-${String(seq).padStart(4, "0")}`,
      sutra_slug: slug,
      seq,
      original,
    }));
}

export function chunkText({ slug, text }) {
  const chunks = [];
  let buffer = [];
  let pendingHeading = null;

  const flush = () => {
    if (buffer.length === 0 && !pendingHeading) return;
    const body = buffer.join("");
    const original = pendingHeading
      ? body
        ? `${pendingHeading}\n${body}`
        : pendingHeading
      : body;
    chunks.push({
      _id: `${slug}-${String(chunks.length).padStart(4, "0")}`,
      sutra_slug: slug,
      seq: chunks.length,
      original,
    });
    buffer = [];
    pendingHeading = null;
  };

  for (const line of text.split("\n")) {
    if (HEADING_RE.test(line)) {
      flush();
      pendingHeading = line;
      continue;
    }
    let firstOnLine = true;
    for (const s of splitSentences(line)) {
      const prefixed = firstOnLine && buffer.length > 0 ? `\n${s}` : s;
      firstOnLine = false;
      buffer.push(prefixed);
      const chars = buffer.join("").length;
      if (
        buffer.length >= MAX_SENTENCES ||
        (buffer.length >= MIN_SENTENCES && chars >= MIN_CHARS)
      ) {
        flush();
      }
    }
  }
  flush();
  return chunks;
}
