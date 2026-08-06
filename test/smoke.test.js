import { describe, it, expect } from "vitest";

describe("test harness", () => {
  it("runs ESM tests", () => {
    expect(1 + 1).toBe(2);
  });
});
