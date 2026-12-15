# ignition-lint design

ignition-lint is a fast linter for Inductive Automation Ignition projects, written
in Rust. It lints Perspective views, every kind of Jython 2.7 script, Ignition
expressions, project-wide references, style classes and gateway resources.

This document is the contract between the crates. Read it before changing a
crate boundary.

## Principles

1. **Correct before fast, fast by design.** Every finding must be right. A false
   positive is a bug. Speed comes from architecture (one parse per file, no
   subprocesses, data parallelism), never from skipping work.
2. **Exact Jython.** Ignition runs scripts on Jython 2.7 (IA fork 2.7.3). Our
   parser accepts exactly what that parser accepts and produces the same AST.
   It is tested differentially against the real Jython parser (see
   `oracle/`).
3. **Byte-exact files.** Fixes are text edits on the original bytes. A fix never
   reformats anything it does not change.
4. **Precise locations.** Every diagnostic points to a byte range in the real
   file on disk, including diagnostics inside scripts and expressions that are
   embedded as JSON strings.
5. **No customer data in this repository.** See "Private corpora" below.

## Crates

| Crate | Responsibility |
|---|---|
| `ignition_lint_text` | `TextSize`, `TextRange`, `LineIndex`, `TextEdit`, `apply_edits`. |
| `ignition_lint_json` | Lossless, span-preserving JSON parser. Every value and key keeps its byte range; strings keep raw and decoded forms plus an offset map from decoded to raw offsets so embedded code can be mapped back to the file. Helpers to build minimal edits (remove a member, rename a key, replace a value) that preserve formatting. |
| `ignition_lint_python` | Jython 2.7 lexer, parser and AST (node set identical to Python 2.7 `_ast`), visitor, `ast.dump`-compatible printer, error recovery. No Ignition knowledge. |
| `ignition_lint_python_semantic` | Scopes, bindings and references with Python 2.7 semantics as Jython compiles them (list comprehensions leak, `exec` and `import *` make scopes dynamic, no `nonlocal`, class bodies read by name, private names mangled, the reads the interpreter makes by itself). Builtins of Jython 2.7. Takes injected names from the caller. |
| `ignition_lint_expression` | Ignition expression language: lexer, parser, AST, references (`{...}` property and tag references), function calls. |
| `ignition_lint_stubs` | Generated facts about the `system.*` scripting API, expression functions and Perspective components, measured on reference gateways by `stubs-gen/`. |
| `ignition_lint_project` | Project and gateway resource discovery, resource model, Perspective view model (components, properties, bindings, transforms, scripts, events, message handlers, custom methods), project index used for cross-resource checks. |
| `ignition_lint_linter` | Diagnostics, rule registry and metadata, the rules themselves, suppressions, baseline, fix application, the check driver (parallel over files), cache. |
| `ignition_lint_config` | `ignition-lint.toml` / `[tool.ignition-lint]` loading, resolution of per-path settings, reading legacy ign-lint `rule_config.json` and whitelist files, `migrate`. |
| `ignition_lint_server` | Language server (LSP) on top of the linter. |
| `ignition-lint` | The binary: CLI, output formats, ign-lint compatible mode. |

Dependency direction: `text <- json, python, expression <- python_semantic <-
project <- linter <- config? <- server, ignition-lint`. `ignition_lint_config` depends only
on `ignition_lint_linter` metadata types (rule codes and option schemas). No crate
below `ignition_lint_linter` knows about rules or severities.

## Scripts embedded in views

Perspective stores only a function body. Ignition compiles it inside a
generated `def` header. We do the same:

| Location | Header |
|---|---|
| component and view event script action | `def runAction(self, event):` |
| script transform | `def transform(self, value, quality, timestamp):` |
| property change script (`propConfig.*.onChange`) | `def valueChanged(self, previousValue, currentValue, origin, missedEvents):` |
| message handler | `def onMessageReceived(self, payload):` |
| custom method | `def <name>(self, <params...>):` |

(The exact list, including session events, page events and gateway/webdev
scripts, lives in `ignition_lint_project` and is verified against the real gateway.)

The wrapped source is parsed as a module. A `SourceMap` maps every offset in
the wrapped source back to a byte offset in the JSON file, through the JSON
string's escape map. Diagnostics in generated header text are clamped to the
script property's key.

## Diagnostics

```text
Diagnostic {
  rule: RuleCode,              // "VIEW001"
  severity: Severity,          // Error | Warning | Info
  message: String,
  file: FileId,
  range: TextRange,            // in the file on disk
  node_path: Option<String>,   // e.g. "root/Container/Button.props.text" (ignition_lint_project::node_path); ign-lint paths are also modelled for parity output
  labels: Vec<Label>,          // secondary ranges
  fix: Option<Fix>,            // Fix { applicability: Safe | Unsafe, message, edits: Vec<(FileId, TextEdit)> }
  fingerprint: u64,            // stable across line moves; used by the baseline
}
```

## Rules

Every rule has a stable code (`VIEW001`), a kebab-case name
(`unused-custom-property`), a category, a default severity, whether it is in
the default set, whether it can fix, an options schema and Markdown docs with
"bad" and "good" examples. Config and suppressions accept the code or the name.

Categories: `VIEW` (view structure), `NAME` (naming), `BIND` (bindings and
expressions), `SCR` (script correctness), `REF` (cross-resource references),
`PERF`, `SEC`, `A11Y`, `STYLE`, `TAG`. Rules that correspond to an ign-lint
check live in the category of what they check (`ignition-lint migrate` and a
legacy `rule_config.json` map ign-lint's rules to them); there is no
separate compatibility category.

Rules are visitors over typed contexts (view, component, property, binding,
expression, script, project index, resource). The driver collects all
enabled rules once and walks each file once.

Each active rule receives the file's resolved `IgnitionVersion`. This lets two
projects in the same process target different gateways without shared mutable
state. The CLI flag takes precedence over path overrides, the project setting,
the running gateway version and finally the standalone default of 8.3.
The version participates in the file's settings hash, so switching targets
invalidates cached diagnostics even when the source is unchanged.

The package contains one parser and one set of rules. An exact release
looks up sorted API and component changes relative to 8.3.3. A removal
stops lookup, and a missing entry falls back to the base. Identical tables
are shared. All tables are compiled into the binary.

For a family such as 8.3, a lazy index stores histories only for changed
names. Unchanged APIs use one lookup in the base. For a changed name the
checker compares the actual call or property against measured releases.
If only some accept it, the warning cites two concrete versions. A missing
package is reported once at the first missing segment. Explicit unknown
pins fail validation. Automatic gateway detection can fall back to a
family with a notice. When a new line changes
expression signatures, extend this lookup to expressions before accepting
the new data. The generator currently verifies that their signatures match.

## Suppressions and baseline

* Scripts: `# ignition-lint: ignore[SCR001]` on the line, `# ignition-lint: ignore-file[...]`.
* Views: no markers inside `view.json`; use config `exclude`, per-rule
  `exclude`, `[[overrides]]`, or the baseline.
* Baseline: `.ignition-lint-baseline.json` with fingerprints. Only new findings fail.
* ign-lint whitelist files are honoured (whole-file skip) for compatibility.

## Performance

Target: at least 10x faster than ign-lint with its best configuration, on every
corpus. Files are processed in parallel with `rayon`. Each file is read once,
parsed once. Project-wide checks use an index built from per-file summaries.
A content-hash cache makes unchanged files free on the next run.

## Private corpora

The Ignition project used for benchmarking during development belongs to a
customer. Rules:

* Its path is only ever passed through the `IGNITION_LINT_PRIVATE_CORPUS` environment
  variable. Never hard-code it.
* Nothing derived from it is committed: no snippets, file names, view names,
  identifiers, snapshots, or counts beyond aggregate numbers (file count, total
  size, timings).
* Tests that need it are `#[ignore]` and print only aggregate results.
* `scripts/check-no-leak.sh` scans the repository for forbidden markers and runs
  in CI.

Public test material is hand-written, generated by `bench/gen`, or taken from
the Python 2.7 standard library shipped with Jython.

## Oracle

`oracle/` runs IA's Jython (from the `inductiveautomation/ignition:8.3.3`
Docker image) to produce `ast.dump(..., include_attributes=True)` output and
syntax errors for a set of files. Parser tests compare our dump with Jython's. The same image's compiler is the
reference for name resolution: `oracle/scope/` records which frame
accessor Jython's code generator picks for every name (and how it mangles
private names), and the semantic model must produce the same.
