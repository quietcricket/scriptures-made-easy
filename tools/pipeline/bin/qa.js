import { existsSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { flagTranslations } from "../src/qa.js";

const here = dirname(fileURLToPath(import.meta.url));
const dataDir = join(here, "..", "data");
const read = (name) => JSON.parse(readFileSync(join(dataDir, name), "utf8"));

const chunks = read("chunks.json");
const translations = read("translations.json");
const glossary = read("glossary.json");

const flags = [...new Set(chunks.map((c) => c.sutra_slug))].flatMap((slug) => {
  const own = existsSync(join(dataDir, `glossary.${slug}.json`)) ? read(`glossary.${slug}.json`).terms : {};
  return flagTranslations({
    chunks: chunks.filter((c) => c.sutra_slug === slug),
    translations,
    glossary: { ...glossary, ...own },
  });
});

if (flags.length === 0) {
  console.log("no flags — all translations look healthy");
} else {
  console.log(`${flags.length} flagged:`);
  for (const f of flags) console.log(`  ${f.chunk_id} [${f.style}] ${f.reason}`);
  process.exitCode = 1;
}
