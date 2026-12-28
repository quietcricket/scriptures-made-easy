import { existsSync, readFileSync, renameSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";
import { buildBatches, translateAll } from "../src/translate.js";
import { chooseTranslator, CommandNotFound, runCommand } from "../src/translators.js";
import { buildWorksheet, readWorksheet } from "../src/worksheet.js";

const USAGE = `npm run translate -- [slug] [options]

  --with <tool>        codex (default), claude, or any command that reads a prompt
                       on stdin and prints the answer, e.g. "ollama run qwen3"
  --model <name>       which model to use; for your own command, the name to record
  --limit <n>          stop after n requests, for a trial
  --worksheet <file>   write the untranslated lines to a file, to fill in by hand
  --import <file>      add the filled lines (recorded as "human" unless --model is given)

Lines that already have a translation are always left alone.`;

function fail(message) {
  console.error(message);
  process.exit(1);
}

let args;
try {
  args = parseArgs({
    allowPositionals: true,
    options: {
      with: { type: "string" },
      model: { type: "string" },
      limit: { type: "string" },
      worksheet: { type: "string" },
      import: { type: "string" },
      help: { type: "boolean" },
    },
  });
} catch (error) {
  fail(`${error.message}\n\n${USAGE}`);
}
const { values: options, positionals } = args;
if (options.help) {
  console.log(USAGE);
  process.exit(0);
}

const here = dirname(fileURLToPath(import.meta.url));
const dataDir = join(here, "..", "data");
const translationsPath = join(dataDir, "translations.json");

const onlySlug = positionals[0] ?? null;

const read = (name) => JSON.parse(readFileSync(join(dataDir, name), "utf8"));

let existing = [];
try {
  existing = JSON.parse(readFileSync(translationsPath, "utf8"));
} catch (error) {
  // Absent on a first run. Anything else, such as a damaged file, must not be taken for empty and overwritten.
  if (error.code !== "ENOENT") fail(`cannot read translations.json: ${error.message}`);
}

let chunks = read("chunks.json");
if (onlySlug) chunks = chunks.filter((c) => c.sutra_slug === onlySlug);
if (chunks.length === 0) fail(`no lines for "${onlySlug}": add it to sutras.json and run npm run chunk first`);

if (options.worksheet) {
  if (existsSync(options.worksheet)) fail(`${options.worksheet} already exists`);
  const rows = buildWorksheet({ chunks, existing });
  writeFileSync(options.worksheet, JSON.stringify(rows, null, 2) + "\n");
  console.log(`wrote ${rows.length} untranslated lines to ${options.worksheet}`);
  process.exit(0);
}

if (options.import) {
  try {
    const rows = JSON.parse(readFileSync(options.import, "utf8"));
    const { records, skipped } = readWorksheet({ rows, chunks, existing, model: options.model });
    flush([...existing, ...records]);
    console.log(`added ${records.length} translations`);
    if (skipped.length > 0) console.log(`already translated, left alone: ${skipped.join(", ")}`);
  } catch (error) {
    fail(`nothing imported: ${error.message}`);
  }
  process.exit(0);
}

let translator;
try {
  translator = chooseTranslator({ using: options.with, model: options.model });
} catch (error) {
  fail(error.message);
}

// data/glossary.<slug>.json, where there is one, adds terms and guidance for that text alone.
const extras = {};
for (const slug of new Set(chunks.map((c) => c.sutra_slug))) {
  if (existsSync(join(dataDir, `glossary.${slug}.json`))) extras[slug] = read(`glossary.${slug}.json`);
}

const jobs = buildBatches({
  chunks,
  glossary: read("glossary.json"),
  existing,
  extras,
  size: Number(process.env.FOJING_BATCH ?? 8),
}).slice(0, Number(options.limit ?? Infinity));
const remaining = jobs.reduce((sum, job) => sum + job.items.length, 0);
console.log(`${chunks.length} chunks — ${remaining} to translate in ${jobs.length} requests to ${translator.model}`);

// Writes atomically: a kill mid-write must never leave translations.json truncated
// or corrupt, since the next run loads it straight back in as `existing`.
function flush(records) {
  const sorted = [...records].sort((a, b) => a._id.localeCompare(b._id));
  const tmpPath = `${translationsPath}.tmp-${process.pid}`;
  writeFileSync(tmpPath, JSON.stringify(sorted, null, 2) + "\n");
  renameSync(tmpPath, translationsPath);
}

// Persisted incrementally so a run killed partway through (roughly 20 minutes for
// the full corpus) doesn't lose everything it already completed. Flushed every 10
// successful translations rather than after every single one to avoid rewriting a
// (potentially large) file hundreds of times.
const persisted = [...existing];
let sinceFlush = 0;

const result = await translateAll({
  jobs,
  existing,
  model: translator.model,
  run: (prompt) => runCommand(translator.command, prompt),
  concurrency: Number(process.env.FOJING_CONCURRENCY ?? 6),
  onProgress: (done, total) => {
    if (done % 10 === 0 || done === total) console.log(`  ${done}/${total}`);
  },
  onRecord: (record) => {
    persisted.push(record);
    sinceFlush++;
    if (sinceFlush >= 10) {
      flush(persisted);
      sinceFlush = 0;
    }
  },
}).catch((error) => {
  if (!(error instanceof CommandNotFound)) throw error;
  fail(`${error.message}\nInstall it, or choose another tool with --with. See npm run translate -- --help`);
});
const { translations, failures } = result;

// Sorted so re-runs produce a stable diff rather than reordering the whole file.
translations.sort((a, b) => a._id.localeCompare(b._id));
flush(translations);
console.log(`wrote ${translations.length} translations`);

if (failures.length > 0) {
  console.error(`${failures.length} failed — re-run to retry just these:`);
  for (const f of failures) console.error(`  ${f.id}: ${f.error}`);
  process.exitCode = 1;
}
