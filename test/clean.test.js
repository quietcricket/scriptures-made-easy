import { describe, it, expect } from "vitest";
import { cleanText } from "../tools/pipeline/src/clean.js";

describe("cleanText", () => {
  it("strips CBETA line-number markers", () => {
    const raw = "T08n0235_p0748c17║如是我闻。";
    expect(cleanText(raw)).toBe("如是我闻。");
  });

  it("strips bracketed editorial notes", () => {
    expect(cleanText("色不异空[1]。")).toBe("色不异空。");
  });

  it("joins hard-wrapped lines within a passage", () => {
    const raw = "观自在菩萨行深般若波罗蜜多时,\n照见五蕴皆空。";
    expect(cleanText(raw)).toBe("观自在菩萨行深般若波罗蜜多时,照见五蕴皆空。");
  });

  it("keeps 品 headings on their own line", () => {
    const raw = "法会因由分第一\n如是我闻。";
    expect(cleanText(raw)).toBe("法会因由分第一\n如是我闻。");
  });

  it("normalizes full-width spaces and collapses blank lines", () => {
    const raw = "如是我闻。\n\n\n一时佛在。";
    expect(cleanText(raw)).toBe("如是我闻。一时佛在。");
  });
});
