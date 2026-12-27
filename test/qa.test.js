import { describe, it, expect } from "vitest";
import { flagTranslations } from "../tools/pipeline/src/qa.js";

const chunks = [{ _id: "x-0000", sutra_slug: "x", seq: 0, original: "般若。" }];
const glossary = { 般若: "智慧" };

const t = (style, text) => ({ chunk_id: "x-0000", style, text });
const flag = (reason) => ({ chunk_id: "x-0000", style: "plain", reason });

describe("flagTranslations", () => {
  it("flags an untranslated glossary term", () => {
    expect(flagTranslations({ chunks, glossary, translations: [t("plain", "般若")] })).toEqual([
      flag("untranslated_term:般若"),
    ]);
  });

  it("flags a chunk with no translation", () => {
    expect(flagTranslations({ chunks, glossary, translations: [] })).toEqual([flag("missing")]);
  });

  it("flags an empty translation", () => {
    expect(flagTranslations({ chunks, glossary, translations: [t("plain", " ")] })).toEqual([flag("empty")]);
  });

  it("ignores styles that are no longer published", () => {
    const translations = [t("literal", "般若"), t("gloss", ""), t("plain", "智慧")];
    expect(flagTranslations({ chunks, glossary, translations })).toEqual([]);
  });

  it("does not flag a self-mapping glossary entry even when term appears verbatim", () => {
    const flags = flagTranslations({
      chunks: [{ _id: "x-0000", sutra_slug: "x", seq: 0, original: "舍利子。" }],
      glossary: { 舍利子: "舍利子" },
      translations: [t("plain", "舍利子")],
    });
    expect(flags).toEqual([]);
  });
});
