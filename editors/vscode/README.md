# ignition-lint for VS Code

[ignition-lint](https://github.com/Mustry-Solutions/ignition-lint) is a fast linter for
Inductive Automation Ignition projects. It defaults to 8.3. Set `ignition-version` in
`ignition-lint.toml` to target 8.1 projects, a specific supported patch or the 2027
preview. This extension runs the ignition-lint
language server and shows its findings while you edit:

* Perspective `view.json` files, including the Jython scripts and expressions
  embedded in them (problems point inside the JSON string);
* project library scripts and event scripts (`*.py`);
* style classes, page configuration, session properties, resource manifests
  and gateway tag files;
* cross-resource checks (unknown views, popup parameters, named queries,
  unused views and style classes), updated as you type.

Quick fixes apply ignition-lint's fixes (unsafe ones are marked), suppress script
findings with `# ignition-lint: ignore[CODE]`, and **ignition-lint: Fix All Auto-Fixable
Problems** (or `"editor.codeActionsOnSave": {"source.fixAll.ignitionLint": "explicit"}`)
fixes a whole file. A fix is computed when you pick it, by a fresh
`ignition-lint check --fix` on the disk as it would be after saving the file you
fix. While any other open Ignition file (a file this extension sends to
the server: views, manifests, resource and tag files, scripts) has unsaved
changes, ignition-lint's fixes are shown disabled ("Save the other modified files
to apply ignition-lint fixes") and fix-all on save does nothing; save the other
files first. Files that start with a byte order mark (which the editor
hides) or are not valid UTF-8 get no fixes; the disabled fix says why.
Hover a problem for the rule's documentation. pylint findings (`SCR900`)
are not shown in the editor; `ignition-lint check` reports them.

## Requirements

An `ignition-lint` binary: bundled with the extension for Linux (x64, arm64), macOS
and Windows (x64), found on `PATH`, or set with `ignitionLint.path`. Configuration comes from `ignition-lint.toml`
(or `[tool.ignition-lint]` in `pyproject.toml`) and is reloaded when it changes.

## Settings

| Setting | Default | |
|---|---|---|
| `ignitionLint.path` | `""` | Binary path; empty uses the bundled binary or `PATH`. |
| `ignitionLint.args` | `[]` | Extra arguments for `ignition-lint server`. |
| `ignitionLint.run` | `onType` | Lint while typing (`onType`) or on save (`onSave`). |
| `ignitionLint.scope` | `open` | Problems for open files or the whole workspace. |
| `ignitionLint.unsafeFixes` | `false` | Include unsafe fixes in "fix all". |
| `ignitionLint.trace.server` | `off` | Trace the LSP messages. |

## Commands

* **ignition-lint: Restart Server**
* **ignition-lint: Fix All Auto-Fixable Problems**
* **ignition-lint: Show Output**
