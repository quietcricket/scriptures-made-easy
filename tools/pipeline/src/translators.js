import { spawn } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

/** Ready-made commands. Each reads the prompt on stdin and prints only its answer. */
const PRESETS = {
  codex: {
    model: "gpt-5.6-sol",
    command: (model) => [
      "codex", "exec", "-m", model, "--ignore-user-config", "--sandbox", "read-only",
      "--ephemeral", "--skip-git-repo-check", "-",
    ],
  },
  claude: {
    model: "claude-opus-5-6",
    command: (model) => [
      "claude", "-p", "--model", model, "--tools", "", "--strict-mcp-config",
      "--setting-sources", "", "--no-session-persistence",
    ],
  },
};

/**
 * A preset by name, or any other shell command that reads a prompt on stdin and prints
 * the answer. The model is stored with every translation, so a command has to name its own.
 */
export function chooseTranslator({ using = "codex", model } = {}) {
  const preset = PRESETS[using];
  if (preset) {
    const name = model ?? preset.model;
    return { model: name, command: preset.command(name) };
  }
  if (!model) throw new Error(`--model is needed with "${using}", to record what made the translation`);
  return { model, command: using };
}

/** Thrown when the program itself is missing: trying again cannot help. */
export class CommandNotFound extends Error {}

/** Sends one prompt to the command, in an empty folder so that it sees nothing but the prompt. */
export function runCommand(command, prompt, { timeoutMs = 600_000 } = {}) {
  const dir = mkdtempSync(join(tmpdir(), "fojing-"));
  const options = { cwd: dir, stdio: ["pipe", "pipe", "pipe"] };
  const shell = typeof command === "string";
  const label = shell ? command : command[0];

  return new Promise((resolve, reject) => {
    const child = shell
      ? spawn(command, { ...options, shell: true })
      : spawn(command[0], command.slice(1), options);
    let stdout = "";
    let stderr = "";
    child.stdout.setEncoding("utf8").on("data", (text) => (stdout += text));
    child.stderr.setEncoding("utf8").on("data", (text) => (stderr += text));

    const timer = setTimeout(() => {
      child.kill("SIGKILL");
      reject(new Error(`${label} gave no answer in ${timeoutMs / 1000}s`));
    }, timeoutMs);

    child.on("error", (error) => {
      clearTimeout(timer);
      reject(error.code === "ENOENT" ? new CommandNotFound(`command not found: ${label}`) : error);
    });
    child.on("close", (code) => {
      clearTimeout(timer);
      if (code === 0) resolve(stdout);
      else if (shell && code === 127) reject(new CommandNotFound(stderr.trim()));
      else reject(new Error(`${label} exited ${code}: ${(stderr.trim() || stdout.trim()).slice(-500)}`));
    });

    // A command that quits early closes its end; its exit code says why.
    child.stdin.on("error", () => {});
    // Always closed: codex waits for ever on an open stdin.
    child.stdin.end(prompt);
  }).finally(() => rmSync(dir, { recursive: true, force: true }));
}
