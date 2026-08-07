import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { flagTranslations } from "../src/qa.js";

const here = dirname(fileURLToPath(import.meta.url));
const dataDir = join(here, "..", "data");
const read = (name) => JSON.parse(readFileSync(join(dataDir, name), "utf8"));

const flags = flagTranslations({
  chunks: read("chunks.json"),
  translations: read("translations.json"),
  glossary: read("glossary.json"),
});

if (flags.length === 0) {
  console.log("no flags — all translations look healthy");
} else {
  console.log(`${flags.length} flagged:`);
  for (const f of flags) console.log(`  ${f.chunk_id} [${f.style}] ${f.reason}`);
  process.exitCode = 1;
}
