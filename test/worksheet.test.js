import { describe, it, expect } from "vitest";
import { buildWorksheet, readWorksheet } from "../tools/pipeline/src/worksheet.js";

const chunks = [0, 1, 2].map((seq) => ({ _id: `x-000${seq}`, sutra_slug: "x", seq, original: `句${seq}。` }));
const existing = [{ _id: "x-0000::plain", text: "旧" }];

describe("worksheet", () => {
  it("lists only lines without a translation", () => {
    expect(buildWorksheet({ chunks, existing }).map((row) => row.id)).toEqual(["x-0001", "x-0002"]);
  });

  it("imports filled lines, skips blank ones and never replaces a translation", () => {
    const rows = buildWorksheet({ chunks, existing: [] });
    rows[0].text = "新";
    rows[1].text = " 译文 ";
    const { records, skipped } = readWorksheet({ rows, chunks, existing, now: () => "t" });
    expect(records).toEqual([
      { _id: "x-0001::plain", chunk_id: "x-0001", style: "plain", text: "译文", model: "human", prompt_version: 1, created_at: "t" },
    ]);
    expect(skipped).toEqual(["x-0000"]);
  });

  it("refuses rows that do not match the text", () => {
    expect(() => readWorksheet({ rows: [{ id: "x-0009", original: "", text: "a" }], chunks, existing })).toThrow("no such line");
    expect(() => readWorksheet({ rows: [{ id: "x-0001", original: "别的", text: "a" }], chunks, existing })).toThrow("does not match");
  });
});
