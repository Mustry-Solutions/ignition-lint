---
title: pre-commit
description: Run ignition-lint on every commit with pre-commit, as ignition-lint's own hooks, from a prebuilt binary, or as a drop-in for ign-lint's hook.
---

[pre-commit](https://pre-commit.com) runs hooks on the files of each commit. The ignition-lint repository provides three hooks:

| Hook id | Runs | Files |
|---|---|---|
| `ignition-lint` | `ignition-lint check` | JSON and Python files |
| `ignition-lint-fix` | `ignition-lint check --fix` (safe fixes, then reports what is left) | JSON and Python files |
| `ign-lint` | `ignition-lint ign-lint`, a drop-in for ign-lint's own hook | `view.json` files |

## ignition-lint's hooks

Replace `vX.Y.Z` with a tag that contains the renamed hooks or pin a commit from `main` after the rename.

```yaml
# .pre-commit-config.yaml
repos:
  - repo: https://github.com/Mustry-Solutions/ignition-lint
    rev: vX.Y.Z
    hooks:
      - id: ignition-lint        # or ignition-lint-fix to apply safe fixes
```

These hooks install ignition-lint from the repository with pip, which builds the binary from source on first use and needs a Rust toolchain. To skip the build, [install ignition-lint](/installation/) yourself and declare a local hook that runs it from the `PATH`:

```yaml
repos:
  - repo: local
    hooks:
      - id: ignition-lint
        name: ignition-lint
        entry: ignition-lint check
        language: system
        types_or: [json, python]
        require_serial: true
```

Once the renamed package is published to PyPI, pre-commit can install it from a wheel:

```yaml
repos:
  - repo: local
    hooks:
      - id: ignition-lint
        name: ignition-lint
        entry: ignition-lint check
        language: python
        additional_dependencies: ["ignition-lint==X.Y.Z"]
        types_or: [json, python]
        require_serial: true
```

## Only the changed files, but the whole workspace

pre-commit passes the changed files to the hook, and ignition-lint reports and fixes only those files. It still analyses the whole **workspace** around them: every project and gateway configuration below the workspace root (the configuration file's directory, the directory that holds `projects/`, or the Git work tree). So cross-resource rules (an unknown view, an unused custom property read by another view) and the safety of fixes are the same as for a run over the whole repository. A warm single-file run takes a few tens of milliseconds on a workspace of 3,000 files.

A linked Git work tree (`git worktree add`, also one inside the repository such as `.worktrees/feature`) is a checkout of its own: the hook that runs in it analyses the work tree's projects as if it were a separate clone, and runs in the main checkout do not read the work tree's files. Submodules and nested repositories stay part of the repository around them. ignition-lint reads the `.git` entries on disk, not `GIT_DIR` or `GIT_WORK_TREE`, so the hook and a run from a shell find the same workspace root.

## Replacing ign-lint's hook

To switch from ign-lint's pre-commit hook, keep its id and change only the repository. The `ign-lint` hook has the same `files` pattern (`view\.json$`), file types, default `args` (`--config=.ignition-lint-precommit.json`) and file passing as ign-lint's hook, so your configuration, `args` overrides, output and exit status stay as they were:

```yaml
repos:
  - repo: https://github.com/Mustry-Solutions/ignition-lint   # was bw-design-group/ignition-lint
    rev: vX.Y.Z
    hooks:
      - id: ign-lint
        args: ["--config=rule_config.json", "--ignore-warnings"]   # optional, as before
```

As with ign-lint 0.6.4, the default `--config=.ignition-lint-precommit.json` must exist in the repository, or `args` must name another configuration. `ignition-lint ign-lint` finds more than ign-lint (see [Migrating from ign-lint](/guides/migrating-from-ign-lint/)), so expect some new findings.
