import { mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { buildBundle } from "../src/publish.js";

const here = dirname(fileURLToPath(import.meta.url));
const dataDir = join(here, "..", "data");
const distDir = join(here, "..", "dist");
const seedDir = join(here, "..", "..", "..", "android", "app", "src", "main", "assets", "seed");

const read = (name) => JSON.parse(readFileSync(join(dataDir, name), "utf8"));

const bundle = buildBundle({
  sutras: read("sutras.json"),
  chunks: read("chunks.json"),
  translations: read("translations.json"),
});

// Write the same bundle to two places: dist/ is rsynced to the server,
// assets/seed/ ships inside the APK so a cold install works offline.
for (const target of [distDir, seedDir]) {
  rmSync(target, { recursive: true, force: true });
  mkdirSync(join(target, "sutras"), { recursive: true });
  writeFileSync(join(target, "manifest.json"), JSON.stringify(bundle.manifest) + "\n");
  for (const [slug, doc] of Object.entries(bundle.sutras)) {
    writeFileSync(join(target, "sutras", `${slug}.json`), JSON.stringify(doc) + "\n");
  }
  console.log(`wrote ${Object.keys(bundle.sutras).length} sutra(s) to ${target}`);
}
