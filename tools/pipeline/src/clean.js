// A 品 heading is a short line ending in 分第N / 品第N — these are structural
// boundaries and must survive cleaning as standalone lines.
const HEADING_RE = /(?:分|品)第[一二三四五六七八九十百]+$/;

export function cleanText(raw) {
  const lines = raw
    .split("\n")
    .map((line) =>
      line
        .replace(/^[A-Z]\d+n\d+[_a-z0-9]*[║|]/, "") // CBETA line markers
        .replace(/\[[^\]]*\]/g, "") // editorial notes
        .replace(/[　﻿]/g, "") // full-width space, BOM
        .trim(),
    )
    .filter((line) => line.length > 0);

  const out = [];
  for (const line of lines) {
    if (HEADING_RE.test(line) || out.length === 0) {
      out.push(line);
    } else if (HEADING_RE.test(out[out.length - 1])) {
      out.push(line);
    } else {
      out[out.length - 1] += line;
    }
  }
  return out.join("\n");
}
