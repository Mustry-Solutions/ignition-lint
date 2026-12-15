---
title: Baseline
description: Record today's findings so that only new ones fail, and adopt ignition-lint on a large existing project in one step.
---

A baseline is a file of known findings. Findings in the baseline are hidden and do not fail the run; every other finding does. It is the way to adopt ignition-lint on a project that already has hundreds of findings: protect the project from new problems today, and fix the old ones over time.

## Writing a baseline

```sh
ignition-lint baseline             # writes .ignition-lint-baseline.json
```

`ignition-lint baseline` accepts the same paths and options as `ignition-lint check` (it is the same as `ignition-lint check --update-baseline`), so the baseline records exactly the findings that run would report. Write it with the rule selection you will use in CI.

Commit the file. Paths in it are relative and always use `/`, so the same file works on Linux, macOS and Windows. They are relative to the directory of the configuration file, or to the workspace root when there is no configuration file or when `--config` names a file outside the Git checkout, so a shared configuration file does not tie the baseline to the checkout's directory name. Run `ignition-lint check --show-settings` to see the directory (`Baseline paths relative to:`). Entries written relative to the configuration file's directory by earlier versions still match, and the next `ignition-lint baseline` rewrites them.

## Using it

```sh
ignition-lint check
```

```text
All checks passed!
12 finding(s) hidden by the baseline .ignition-lint-baseline.json.
```

ignition-lint uses `.ignition-lint-baseline.json` in the project root when it exists (or `.iglint-baseline.json`, the name before 0.2.0). Another file can be set with `baseline = "ci/ignition-lint-baseline.json"` in the configuration or `--baseline FILE` on the command line.

## How findings are matched

Each entry has a rule, a file, a fingerprint and a count:

```json
{
  "fingerprint": "697cbd65a83cfdc6",
  "rule": "BIND005",
  "path": "projects/demo-hmi/com.inductiveautomation.perspective/views/Line/Overview/view.json",
  "count": 1
}
```

The fingerprint is computed from the finding itself, not from its line number, so adding or removing code elsewhere in the file does not bring a known finding back. When the same finding occurs several times in a file, `count` records how many are known; one more fails the run.

## Keeping it small

When you fix findings that are in the baseline, remove their entries:

```sh
ignition-lint check --prune-baseline
```

```text
Removed 1 fixed finding(s) from the baseline .ignition-lint-baseline.json.
```

Pruning only removes entries; it never adds new findings to the baseline. To accept new findings deliberately, run `ignition-lint baseline` again and review the diff of the file in the pull request.

## Baseline or suppression?

| | Baseline | Suppression comment | `exclude` / `ignore` |
|---|---|---|---|
| Works in | every file | scripts only | every file |
| Meaning | "known, to be fixed" | "intended, keep it" | "not checked here" |
| Hides new findings of the same rule | no | on that line or script | yes |
| Lives in | one JSON file | the code | the configuration |

## Adopting ignition-lint on an existing project

1. Choose the rules (start with the defaults) and write an `ignition-lint.toml` if needed.
2. `ignition-lint baseline` and commit `.ignition-lint-baseline.json`.
3. Gate CI on `ignition-lint check` (see [CI integration](/guides/ci/)). Only new findings fail.
4. Fix old findings when you touch the code; `ignition-lint check --prune-baseline` in the same commit.

Coming from ign-lint, `ignition-lint migrate` does steps 1 and 2 for you; see [Migrating from ign-lint](/guides/migrating-from-ign-lint/).

`ignition-lint ign-lint` (the compatibility mode) has no baseline: like ign-lint, it only knows whitelists, which skip whole files.
