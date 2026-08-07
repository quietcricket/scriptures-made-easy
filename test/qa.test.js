import { describe, it, expect } from "vitest";
import { flagTranslations } from "../tools/pipeline/src/qa.js";

const chunks = [{ _id: "x-0000", sutra_slug: "x", seq: 0, original: "般若。" }];
const glossary = { 般若: "智慧" };

const t = (style, text) => ({ chunk_id: "x-0000", style, text });

describe("flagTranslations", () => {
  it("flags a variant far shorter than its siblings", () => {
    const flags = flagTranslations({
      chunks,
      glossary,
      translations: [t("literal", "短"), t("plain", "一".repeat(40)), t("gloss", "一".repeat(40))],
    });
    expect(flags).toContainEqual({ chunk_id: "x-0000", style: "literal", reason: "length_outlier" });
  });

  it("flags a variant far longer than its siblings", () => {
    const flags = flagTranslations({
      chunks,
      glossary,
      translations: [t("literal", "一".repeat(10)), t("plain", "一".repeat(10)), t("gloss", "一".repeat(100))],
    });
    expect(flags).toContainEqual({ chunk_id: "x-0000", style: "gloss", reason: "length_outlier" });
  });

  it("flags an untranslated glossary term", () => {
    const flags = flagTranslations({
      chunks,
      glossary,
      translations: [t("literal", "般若"), t("plain", "智慧"), t("gloss", "智慧")],
    });
    expect(flags).toContainEqual({ chunk_id: "x-0000", style: "literal", reason: "untranslated_term:般若" });
  });

  it("flags a chunk missing a variant", () => {
    const flags = flagTranslations({
      chunks,
      glossary,
      translations: [t("literal", "智慧"), t("plain", "智慧")],
    });
    expect(flags).toContainEqual({ chunk_id: "x-0000", style: "gloss", reason: "missing" });
  });

  it("returns no flags for healthy translations", () => {
    const flags = flagTranslations({
      chunks,
      glossary,
      translations: [t("literal", "智慧啊"), t("plain", "智慧呀"), t("gloss", "智慧(般若)")],
    });
    expect(flags).toEqual([]);
  });

  it("does not flag a self-mapping glossary entry even when term appears verbatim", () => {
    const selfMapGlossary = { 舍利子: "舍利子" };
    const selfMapChunks = [{ _id: "x-0000", sutra_slug: "x", seq: 0, original: "舍利子。" }];
    const flags = flagTranslations({
      chunks: selfMapChunks,
      glossary: selfMapGlossary,
      translations: [t("literal", "舍利子"), t("plain", "舍利子"), t("gloss", "舍利子")],
    });
    expect(flags).toEqual([]);
  });

  it("flags all three empty variants as empty", () => {
    const flags = flagTranslations({
      chunks,
      glossary,
      translations: [t("literal", ""), t("plain", ""), t("gloss", "")],
    });
    expect(flags).toContainEqual({ chunk_id: "x-0000", style: "literal", reason: "empty" });
    expect(flags).toContainEqual({ chunk_id: "x-0000", style: "plain", reason: "empty" });
    expect(flags).toContainEqual({ chunk_id: "x-0000", style: "gloss", reason: "empty" });
  });

  it("flags only the empty variant when mixed with healthy ones", () => {
    const flags = flagTranslations({
      chunks,
      glossary,
      translations: [t("literal", ""), t("plain", "智慧呀"), t("gloss", "智慧啊")],
    });
    expect(flags).toContainEqual({ chunk_id: "x-0000", style: "literal", reason: "empty" });
    expect(flags).not.toContainEqual({ chunk_id: "x-0000", style: "plain", reason: "empty" });
    expect(flags).not.toContainEqual({ chunk_id: "x-0000", style: "gloss", reason: "empty" });
  });
});
