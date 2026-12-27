import { describe, it, expect } from "vitest";
import { chunkLines, chunkText } from "../tools/pipeline/src/chunk.js";

// ~44 chars each, so three of them clear the 120-character threshold
// while two do not — that is what the threshold test below depends on.
const sentence = (n) =>
  `这是第${n}句话,内容较长,用来测试分块逻辑是否会在满三句且超过一百二十个字符时正确断开。`;

describe("chunkText", () => {
  it("assigns zero-padded contiguous ids", () => {
    const text = Array.from({ length: 12 }, (_, i) => sentence(i)).join("");
    const chunks = chunkText({ slug: "xinjing", text });
    expect(chunks[0]._id).toBe("xinjing-0000");
    expect(chunks[0].seq).toBe(0);
    expect(chunks[1]._id).toBe("xinjing-0001");
    expect(chunks.map((c) => c.seq)).toEqual(chunks.map((_, i) => i));
  });

  it("sets sutra_slug on every chunk", () => {
    const chunks = chunkText({ slug: "xinjing", text: sentence(1) });
    expect(chunks[0].sutra_slug).toBe("xinjing");
  });

  it("keeps sentence-ending punctuation with the sentence", () => {
    const chunks = chunkText({ slug: "x", text: "甲。乙!丙?" });
    expect(chunks[0].original).toBe("甲。乙!丙?");
  });

  it("closes a chunk at 5 sentences even when short", () => {
    const chunks = chunkText({ slug: "x", text: "甲。乙。丙。丁。戊。己。" });
    expect(chunks[0].original).toBe("甲。乙。丙。丁。戊。");
    expect(chunks[1].original).toBe("己。");
  });

  it("closes a chunk at 3 sentences once it passes 120 characters", () => {
    const text = [sentence(1), sentence(2), sentence(3), sentence(4)].join("");
    const chunks = chunkText({ slug: "x", text });
    expect(chunks[0].original).toBe([sentence(1), sentence(2), sentence(3)].join(""));
  });

  it("treats a 品 heading as a hard boundary and prefixes it to the next chunk", () => {
    const text = `甲。乙。\n法会因由分第一\n丙。丁。`;
    const chunks = chunkText({ slug: "x", text });
    expect(chunks[0].original).toBe("甲。乙。");
    expect(chunks[1].original).toBe("法会因由分第一\n丙。丁。");
  });

  it("keeps a heading with no following body as its own chunk", () => {
    const chunks = chunkText({ slug: "x", text: "甲。乙。\n法会因由分第一" });
    expect(chunks[0].original).toBe("甲。乙。");
    expect(chunks[1].original).toBe("法会因由分第一");
  });

  it("keeps a heading immediately followed by another heading as its own chunk", () => {
    const chunks = chunkText({
      slug: "x",
      text: "法会因由分第一\n善现启请分第二\n甲。乙。",
    });
    expect(chunks[0].original).toBe("法会因由分第一");
    expect(chunks[1].original).toBe("善现启请分第二\n甲。乙。");
  });

  it("preserves the line break between a terminator-less line and the next sentence line", () => {
    const chunks = chunkText({ slug: "x", text: "南无阿弥陀佛\n甲。乙。丙。" });
    expect(chunks[0].original).toBe("南无阿弥陀佛\n甲。乙。丙。");
  });

  it("is deterministic across repeated runs", () => {
    const text = Array.from({ length: 30 }, (_, i) => sentence(i)).join("");
    const a = chunkText({ slug: "x", text });
    const b = chunkText({ slug: "x", text });
    expect(JSON.stringify(a)).toBe(JSON.stringify(b));
  });

  it("returns an empty array for empty input", () => {
    expect(chunkText({ slug: "x", text: "" })).toEqual([]);
  });
});

describe("chunkLines", () => {
  it("makes one chunk per source line and keeps the text exactly", () => {
    const chunks = chunkLines({ slug: "x", text: "甲，乙；\n\n丙。丁。\n" });
    expect(chunks.map((c) => [c._id, c.seq, c.original])).toEqual([
      ["x-0000", 0, "甲，乙；"],
      ["x-0001", 1, "丙。丁。"],
    ]);
  });
});
