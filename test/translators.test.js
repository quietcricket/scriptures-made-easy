import { describe, it, expect } from "vitest";
import { chooseTranslator, CommandNotFound, runCommand } from "../tools/pipeline/src/translators.js";
import { translateAll } from "../tools/pipeline/src/translate.js";

describe("chooseTranslator", () => {
  it("has presets whose model can be changed", () => {
    expect(chooseTranslator().command[0]).toBe("codex");
    const claude = chooseTranslator({ using: "claude", model: "other" });
    expect(claude.model).toBe("other");
    expect(claude.command).toContain("other");
  });

  it("takes any command, but wants to know the model behind it", () => {
    expect(chooseTranslator({ using: "ollama run qwen3", model: "qwen3" }))
      .toEqual({ model: "qwen3", command: "ollama run qwen3" });
    expect(() => chooseTranslator({ using: "ollama run qwen3" })).toThrow("--model");
  });
});

describe("runCommand", () => {
  it("passes the prompt on stdin and returns stdout, keeping quotes and wide characters", async () => {
    const prompt = `“如是我闻” '$HOME' \\ 𤙖`.repeat(5000);
    expect(await runCommand("cat", prompt)).toBe(prompt);
    expect(await runCommand(["cat"], prompt)).toBe(prompt);
  });

  it("reports a failing command, a slow one and a missing one", async () => {
    await expect(runCommand("echo quota reached >&2; exit 3", "x")).rejects.toThrow("exited 3: quota reached");
    await expect(runCommand(["sleep", "5"], "x", { timeoutMs: 50 })).rejects.toThrow("no answer");
    await expect(runCommand(["no-such-tool-here"], "x")).rejects.toThrow(CommandNotFound);
    await expect(runCommand("no-such-tool-here", "x")).rejects.toThrow(CommandNotFound);
  });

  it("stops the whole run when the command is missing", async () => {
    let tries = 0;
    await expect(translateAll({
      jobs: [{ id: "a::plain", chunkId: "a", style: "plain", prompt: "p" }],
      run: async () => { tries++; throw new CommandNotFound("gone"); },
    })).rejects.toThrow("gone");
    expect(tries).toBe(1);
  });
});
