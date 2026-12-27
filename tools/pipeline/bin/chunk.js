import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { cleanText } from "../src/clean.js";
import { chunkLines, chunkText } from "../src/chunk.js";

const here = dirname(fileURLToPath(import.meta.url));
const dataDir = join(here, "..", "data");

const sutras = JSON.parse(readFileSync(join(dataDir, "sutras.json"), "utf8"));

const all = [];
for (const sutra of sutras) {
  const raw = readFileSync(join(dataDir, "raw", `${sutra.slug}.txt`), "utf8");
  // cleanText joins wrapped lines, so line-split sources are cleaned one line at a time.
  const chunks =
    sutra.split === "line"
      ? chunkLines({ slug: sutra.slug, text: raw.split("\n").map(cleanText).join("\n") })
      : chunkText({ slug: sutra.slug, text: cleanText(raw) });
  console.log(`${sutra.slug}: ${chunks.length} chunks`);
  all.push(...chunks);
}

writeFileSync(join(dataDir, "chunks.json"), JSON.stringify(all, null, 2) + "\n");
console.log(`wrote ${all.length} chunks to data/chunks.json`);
