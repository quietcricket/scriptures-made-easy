import { describe, it, expect } from "vitest";
import { buildBundle } from "../tools/pipeline/src/publish.js";

const sutras = [
  { slug: "x", title: "测试经", cbeta_id: "T00n0000", order: 1, content_version: 3 },
];
const chunks = [
  { _id: "x-0000", sutra_slug: "x", seq: 0, original: "甲。" },
  { _id: "x-0001", sutra_slug: "x", seq: 1, original: "乙。" },
];
const translations = [
  { chunk_id: "x-0000", style: "literal", text: "A" },
  { chunk_id: "x-0000", style: "plain", text: "B" },
  { chunk_id: "x-0000", style: "gloss", text: "C" },
  { chunk_id: "x-0001", style: "plain", text: "D" },
];

describe("buildBundle", () => {
  it("emits a manifest with per-sutra chunk counts and versions", () => {
    const { manifest } = buildBundle({ sutras, chunks, translations });
    expect(manifest.schema).toBe(1);
    expect(manifest.sutras).toEqual([
      { slug: "x", title: "测试经", order: 1, chunk_count: 2, content_version: 3 },
    ]);
  });

  it("nests translations under their chunk keyed by style", () => {
    const { sutras: docs } = buildBundle({ sutras, chunks, translations });
    expect(docs.x.chunks[0]).toEqual({
      id: "x-0000",
      seq: 0,
      original: "甲。",
      translations: { literal: "A", plain: "B", gloss: "C" },
    });
  });

  it("carries reader-facing metadata and section names when present", () => {
    const described = [
      { ...sutras[0], short_title: "短", description: "讲什么", length_note: "几字", sections: { 1: "乙段" } },
    ];
    const { manifest, sutras: docs } = buildBundle({ sutras: described, chunks, translations });
    expect(manifest.sutras[0]).toMatchObject({ short_title: "短", description: "讲什么", length_note: "几字" });
    expect(docs.x.chunks.map((c) => c.section)).toEqual([undefined, "乙段"]);
  });

  it("omits absent styles rather than emitting nulls", () => {
    const { sutras: docs } = buildBundle({ sutras, chunks, translations });
    expect(docs.x.chunks[1].translations).toEqual({ plain: "D" });
  });

  it("orders chunks by seq", () => {
    const shuffled = [chunks[1], chunks[0]];
    const { sutras: docs } = buildBundle({ sutras, chunks: shuffled, translations });
    expect(docs.x.chunks.map((c) => c.seq)).toEqual([0, 1]);
  });

  it("carries content_version onto the sutra document", () => {
    const { sutras: docs } = buildBundle({ sutras, chunks, translations });
    expect(docs.x.content_version).toBe(3);
  });

  it("ignores translations whose chunk is not in the corpus", () => {
    const stray = [...translations, { chunk_id: "x-9999", style: "plain", text: "Z" }];
    const { sutras: docs } = buildBundle({ sutras, chunks, translations: stray });
    expect(docs.x.chunks).toHaveLength(2);
  });
});
