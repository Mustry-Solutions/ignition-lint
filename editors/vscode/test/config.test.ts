import * as assert from "node:assert/strict";
import { test } from "node:test";

import { Environment, needsRestart, readSettings, resolveServerPath, serverFixAllCommand, serverSettings } from "../src/config";

function env(files: string[], overrides: Partial<Environment> = {}): Environment {
  return {
    platform: "linux",
    arch: "x64",
    pathVariable: "/usr/local/bin:/usr/bin",
    home: "/home/me",
    workspaceFolder: "/work/plant",
    extensionPath: "/ext",
    isFile: (f) => files.includes(f),
    ...overrides,
  };
}

test("configured path wins, with expansion", () => {
  assert.equal(resolveServerPath("/opt/ignition-lint", env([])), "/opt/ignition-lint");
  assert.equal(resolveServerPath("~/bin/ignition-lint", env([])), "/home/me/bin/ignition-lint");
  assert.equal(resolveServerPath("${workspaceFolder}/tools/ignition-lint", env([])), "/work/plant/tools/ignition-lint");
  assert.equal(resolveServerPath("tools/ignition-lint", env([])), "/work/plant/tools/ignition-lint");
});

test("bundled binary for this platform before PATH", () => {
  const bundled = ["/ext/bundled/linux-arm64/ignition-lint", "/ext/bundled/linux-x64/ignition-lint", "/usr/bin/ignition-lint"];
  assert.equal(resolveServerPath("", env(bundled)), "/ext/bundled/linux-x64/ignition-lint");
  assert.equal(resolveServerPath("", env(bundled, { arch: "arm64" })), "/ext/bundled/linux-arm64/ignition-lint");
  // No binary for this platform: PATH.
  assert.equal(resolveServerPath("", env(bundled, { platform: "darwin" })), "/usr/bin/ignition-lint");
});

test("first ignition-lint on PATH", () => {
  assert.equal(resolveServerPath("", env(["/usr/bin/ignition-lint"])), "/usr/bin/ignition-lint");
  assert.equal(resolveServerPath("", env([])), undefined);
});

test("windows names and separators", () => {
  const e = env(["C:\\tools\\ignition-lint.exe"], {
    platform: "win32",
    pathVariable: "C:\\Windows;C:\\tools",
    extensionPath: "C:\\ext",
  });
  assert.equal(resolveServerPath("", e), "C:\\tools\\ignition-lint.exe");
});

test("settings defaults and validation", () => {
  const values: Record<string, unknown> = { run: "sometimes", args: ["--x", 3], path: "  /bin/ignition-lint " };
  const s = readSettings((k) => values[k]);
  assert.deepEqual(s, { path: "/bin/ignition-lint", args: ["--x"], run: "onType", scope: "open", unsafeFixes: false });
  assert.deepEqual(serverSettings({ ...s, run: "onSave", scope: "workspace" }), {
    run: "onSave",
    scope: "workspace",
    unsafeFixes: false,
  });
});

test("Fix All uses a command advertised by the server", () => {
  assert.equal(serverFixAllCommand(["iglint.applyFixAll"]), "iglint.applyFixAll");
  assert.equal(
    serverFixAllCommand(["iglint.applyFixAll", "ignitionLint.applyFixAll"]),
    "ignitionLint.applyFixAll",
  );
  assert.equal(serverFixAllCommand(["other.command"]), undefined);
});

test("restart only for the binary and its arguments", () => {
  const s = readSettings(() => undefined);
  assert.equal(needsRestart(s, { ...s, run: "onSave" }), false);
  assert.equal(needsRestart(s, { ...s, path: "/x" }), true);
  assert.equal(needsRestart(s, { ...s, args: ["-v"] }), true);
});
