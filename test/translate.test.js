import { describe, it, expect } from "vitest";
import { buildBatches, buildJobs, parseBatch, translateAll, PROMPT_VERSION } from "../tools/pipeline/src/translate.js";

const chunks = [
  { _id: "x-0000", sutra_slug: "x", seq: 0, original: "甲。" },
  { _id: "x-0001", sutra_slug: "x", seq: 1, original: "乙。" },
];
const glossary = { 般若: "智慧" };

const NOW = () => "2026-08-07T00:00:00.000Z";

describe("buildJobs", () => {
  it("creates one job per chunk per style", () => {
    const jobs = buildJobs({ chunks, glossary });
    expect(jobs).toHaveLength(2);
    expect(new Set(jobs.map((j) => j.style))).toEqual(new Set(["plain"]));
  });

  it("ids each job as chunkId::style", () => {
    const jobs = buildJobs({ chunks, glossary });
    expect(jobs.map((j) => j.id)).toContain("x-0000::plain");
  });

  it("includes the neighbouring chunks as context in the prompt", () => {
    const jobs = buildJobs({ chunks, glossary });
    const second = jobs.find((j) => j.id === "x-0001::plain");
    expect(second.prompt).toContain("【上文】");
    expect(second.prompt).toContain("甲。");
    expect(second.prompt).toContain("【本段】");
  });

  it("omits the context markers at the corpus edges", () => {
    const jobs = buildJobs({ chunks, glossary });
    const first = jobs.find((j) => j.id === "x-0000::plain");
    expect(first.prompt).not.toContain("【上文】");
    expect(first.prompt).toContain("【下文】");
  });

  it("carries the glossary into every prompt", () => {
    const jobs = buildJobs({ chunks, glossary });
    for (const job of jobs) expect(job.prompt).toContain("般若 → 智慧");
  });
});

describe("translateAll", () => {
  it("returns one record per job with provenance fields", async () => {
    const jobs = buildJobs({ chunks, glossary });
    const { translations, failures } = await translateAll({
      jobs,
      run: async () => "译文",
      model: "some-model",
      now: NOW,
    });

    expect(failures).toEqual([]);
    expect(translations).toHaveLength(2);
    expect(translations[0]).toMatchObject({
      style: expect.any(String),
      text: "译文",
      model: "some-model",
      prompt_version: PROMPT_VERSION,
      created_at: "2026-08-07T00:00:00.000Z",
    });
  });

  it("skips jobs already present in existing, and keeps them in the output", async () => {
    const jobs = buildJobs({ chunks, glossary });
    const existing = [{ _id: "x-0000::plain", chunk_id: "x-0000", style: "plain", text: "旧译文" }];
    const seen = [];

    const { translations } = await translateAll({
      jobs,
      existing,
      run: async (prompt, job) => {
        seen.push(job.id);
        return "新译文";
      },
      now: NOW,
    });

    expect(seen).not.toContain("x-0000::plain");
    expect(seen).toHaveLength(1);
    expect(translations.find((t) => t._id === "x-0000::plain").text).toBe("旧译文");
    expect(translations).toHaveLength(2);
  });

  it("retries a failing job and succeeds on a later attempt", async () => {
    let attempts = 0;
    const { translations, failures } = await translateAll({
      jobs: [{ id: "a::plain", chunkId: "a", style: "plain", prompt: "p" }],
      run: async () => {
        attempts++;
        if (attempts < 3) throw new Error("the tool blew up");
        return "终于成功";
      },
      retries: 3,
      now: NOW,
    });

    expect(attempts).toBe(3);
    expect(failures).toEqual([]);
    expect(translations[0].text).toBe("终于成功");
  });

  it("records a failure after exhausting retries without aborting the run", async () => {
    const { translations, failures } = await translateAll({
      jobs: [
        { id: "bad::plain", chunkId: "bad", style: "plain", prompt: "p" },
        { id: "good::plain", chunkId: "good", style: "plain", prompt: "p" },
      ],
      run: async (prompt, job) => {
        if (job.id.startsWith("bad")) throw new Error("always fails");
        return "好";
      },
      retries: 2,
      now: NOW,
    });

    expect(failures.map((f) => f.id)).toEqual(["bad::plain"]);
    expect(translations.map((t) => t._id)).toEqual(["good::plain"]);
  });

  it("treats an empty response as a failure rather than storing a blank translation", async () => {
    const { translations, failures } = await translateAll({
      jobs: [{ id: "a::plain", chunkId: "a", style: "plain", prompt: "p" }],
      run: async () => "   ",
      retries: 1,
      now: NOW,
    });

    expect(translations).toEqual([]);
    expect(failures).toHaveLength(1);
  });

  it("never exceeds the configured concurrency", async () => {
    let inFlight = 0;
    let peak = 0;
    const jobs = Array.from({ length: 20 }, (_, i) => ({
      id: `c${i}::plain`, chunkId: `c${i}`, style: "plain", prompt: "p",
    }));

    await translateAll({
      jobs,
      concurrency: 4,
      now: NOW,
      run: async () => {
        inFlight++;
        peak = Math.max(peak, inFlight);
        await new Promise((r) => setTimeout(r, 5));
        inFlight--;
        return "好";
      },
    });

    expect(peak).toBeLessThanOrEqual(4);
    expect(peak).toBeGreaterThan(1);
  });

  it("reports progress through the onProgress callback", async () => {
    const jobs = buildJobs({ chunks, glossary });
    const events = [];
    await translateAll({
      jobs,
      run: async () => "译文",
      now: NOW,
      onProgress: (done, total) => events.push([done, total]),
    });
    expect(events).toHaveLength(2);
    expect(events.at(-1)).toEqual([2, 2]);
  });

  it("fires onRecord once per successful translation, matching the returned records", async () => {
    const jobs = buildJobs({ chunks, glossary });
    const seen = [];
    const { translations } = await translateAll({
      jobs,
      run: async () => "译文",
      now: NOW,
      onRecord: (record) => seen.push(record),
    });

    expect(seen).toHaveLength(2);
    expect(seen.map((r) => r._id).sort()).toEqual(translations.map((t) => t._id).sort());
    for (const record of seen) {
      expect(translations).toContainEqual(record);
    }
  });

  it("does not fire onRecord for failed or already-existing jobs", async () => {
    const jobs = buildJobs({ chunks, glossary });
    const existing = [{ _id: "x-0000::plain", chunk_id: "x-0000", style: "plain", text: "旧译文" }];
    const seen = [];

    const { failures } = await translateAll({
      jobs: [
        ...jobs,
        { id: "bad::plain", chunkId: "bad", style: "plain", prompt: "p" },
      ],
      existing,
      run: async (prompt, job) => {
        if (job.id.startsWith("bad")) throw new Error("always fails");
        return "新译文";
      },
      retries: 1,
      now: NOW,
      onRecord: (record) => seen.push(record),
    });

    expect(failures.map((f) => f.id)).toEqual(["bad::plain"]);
    expect(seen.map((r) => r._id)).not.toContain("x-0000::plain");
    expect(seen.map((r) => r._id)).not.toContain("bad::plain");
    expect(seen).toHaveLength(1);
  });
});

describe("batches", () => {
  const lines = Array.from({ length: 5 }, (_, i) => ({ _id: `y-000${i}`, sutra_slug: "y", seq: i, original: `句${i}。` }));

  it("groups consecutive missing lines, skips finished ones and never crosses sutras", () => {
    const jobs = buildBatches({
      chunks: [...chunks, ...lines],
      glossary,
      existing: [{ _id: "y-0002::plain" }],
      size: 2,
    });
    expect(jobs.map((j) => j.items.map((i) => i.chunkId))).toEqual([
      ["x-0000", "x-0001"],
      ["y-0000", "y-0001"],
      ["y-0003", "y-0004"],
    ]);
    expect(jobs[1].prompt).not.toContain("乙。");
    expect(jobs[1].prompt).toContain("【下文】\n句2。");
  });

  it("adds a sutra's own terms and guidance to its prompts only", () => {
    const extras = { y: { guidance: "多为问答。", terms: { 般若: "般若" } } };
    const [x, y] = buildBatches({ chunks: [...chunks, ...lines], glossary, extras });
    expect(x.prompt).toContain("般若 → 智慧");
    expect(y.prompt).toContain("般若 → 般若");
    expect(y.prompt).toContain("多为问答。");
    expect(x.prompt).not.toContain("多为问答。");
  });

  it("stores one record per line and retries a reply with a line missing", async () => {
    const replies = ['{"1":"一"}', '```json\n{"1":"一","2":"二"}\n```'];
    const { translations, failures } = await translateAll({
      jobs: buildBatches({ chunks, glossary }),
      run: async () => replies.shift(),
      now: NOW,
    });
    expect(failures).toEqual([]);
    expect(translations.map((t) => [t._id, t.text])).toEqual([["x-0000::plain", "一"], ["x-0001::plain", "二"]]);
  });

  it("rejects blank lines", () => {
    expect(() => parseBatch('{"1":"一","2":" "}', 2)).toThrow();
  });
});
