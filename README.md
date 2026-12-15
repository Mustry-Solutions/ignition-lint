<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/logo-dark.svg">
  <img src="docs/assets/logo.svg" alt="ignition-lint" width="360">
</picture>

<p>A fast linter for Ignition projects: Perspective views, Jython scripts, expressions and the references between them.</p>

<p>
  <a href="https://github.com/Mustry-Solutions/ignition-lint/actions/workflows/ci.yml"><img src="https://github.com/Mustry-Solutions/ignition-lint/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="https://github.com/Mustry-Solutions/ignition-lint/releases/latest"><img src="https://img.shields.io/github/v/release/Mustry-Solutions/ignition-lint" alt="Latest release"></a>
  <a href="https://marketplace.visualstudio.com/items?itemName=mustry-solutions.ignition-lint"><img src="https://img.shields.io/badge/VS%20Code-Marketplace-007ACC" alt="VS Code Marketplace"></a>
  <a href="#license"><img src="https://img.shields.io/badge/license-MIT%20OR%20Apache--2.0-blue" alt="License: MIT OR Apache-2.0"></a>
  <a href="https://ignition-lint.mustrysolutions.com/"><img src="https://img.shields.io/badge/docs-ignition--lint.mustrysolutions.com-blue" alt="Documentation"></a>
</p>

<p>
  <a href="https://ignition-lint.mustrysolutions.com/">Documentation</a> ·
  <a href="#installation">Installation</a> ·
  <a href="https://ignition-lint.mustrysolutions.com/reference/rules/">Rules</a> ·
  <a href="https://marketplace.visualstudio.com/items?itemName=mustry-solutions.ignition-lint">VS Code extension</a> ·
  <a href="CHANGELOG.md">Changelog</a>
</p>

<img src="docs/assets/demo.svg" alt="Terminal running ignition-lint check on a test project and printing findings with their file, line, rule code and a caret under the offending text">

</div>

## What it checks

ignition-lint reads an [Ignition](https://inductiveautomation.com/ignition/)
project the way the gateway stores it on disk. It has more than 100 rules,
auto-fixes, a language server for editors, and a compatibility mode for
[ign-lint](https://github.com/bw-design-group/ignition-lint).

| Area | What is checked |
|---|---|
| Perspective views | Component tree, properties, bindings, transforms, event actions, message handlers and custom methods |
| Jython 2.7 scripts | Project library, gateway and session events, WebDev handlers, tag event scripts, and the scripts embedded in `view.json` (findings point inside the JSON string) |
| Expressions | Bindings, transforms, tags and named query parameters |
| Cross-resource references | Views, named queries, library functions, message types, style classes, page URLs, parent projects |
| Tags and gateway resources | UDT types and parameters, tag paths, alarm bindings, history providers |

## Installation

* **[PyPI](https://pypi.org/project/ignition-lint/).** Run `pip install ignition-lint`.
* **Prebuilt binary.** The [latest release](https://github.com/Mustry-Solutions/ignition-lint/releases/latest)
  has archives for Linux (x64, arm64), macOS and Windows (x64), with
  checksums in `SHA256SUMS`. Unpack one and put `ignition-lint` on your `PATH`:

  ```sh
  curl -sSfL https://github.com/Mustry-Solutions/ignition-lint/releases/latest/download/ignition-lint-linux-x64.tar.gz | tar -xz
  sudo install ignition-lint-linux-x64/ignition-lint /usr/local/bin/
  ```

* **Cargo** (Rust 1.90 or newer):
  `cargo install --locked --git https://github.com/Mustry-Solutions/ignition-lint --tag v0.3.0 ignition-lint`
* **VS Code extension** from the [Marketplace](https://marketplace.visualstudio.com/items?itemName=mustry-solutions.ignition-lint)
  (`code --install-extension mustry-solutions.ignition-lint`), with the binary
  for every platform inside. Releases also attach `ignition-lint-vscode.vsix`.
* **Ignition module.** Lints on the gateway and shows the findings in the
  Designer, with go-to and fixes. Releases attach `Ignition-Lint-<version>.modl`
  for Ignition 8.3.3 and newer 8.3, and `Ignition-Lint-2027-<version>.modl`
  for Ignition 2027. See [editors/ignition](editors/ignition/README.md).

See the
[installation page](https://ignition-lint.mustrysolutions.com/installation/) for
checksums, signatures and builds from source.

## Quick start

Run ignition-lint in the directory that holds your `projects/` folder (a
gateway data directory or a project repository):

```sh
ignition-lint                      # same as `ignition-lint check .`
ignition-lint check projects/MyProject
ignition-lint check --fix          # apply safe fixes
ignition-lint rule SCR101          # explain a rule
```

It exits with `1` when a finding reaches the `--error-on` level (default
`warning`), and `2` on usage, configuration or internal errors. See the
[CLI reference](https://ignition-lint.mustrysolutions.com/reference/cli/).

## Why

* **Correct.** The parser accepts exactly what Ignition's Jython 2.7 accepts;
  `system.*` functions, expression functions and components come from real
  Ignition gateways. A false positive is a bug.
* **Precise.** Every finding has an exact location, also inside scripts and
  expressions embedded in JSON.
* **Project-aware.** References are checked across the whole project,
  including inherited projects.
* **Fast.** Files are parsed once, in parallel, and results are cached
  ([benchmarks](bench/README.md)).

## Configuration

ignition-lint reads `ignition-lint.toml`, `.ignition-lint.toml` or the
`[tool.ignition-lint]` table of `pyproject.toml`, from the linted path
upward. Without one, the default rule set runs.

```toml
# ignition-lint.toml
extend-select = ["NAME001", "REF011"]  # opt-in rules, on top of the defaults
ignore = ["A11Y"]                      # codes, prefixes, names or categories
exclude = ["projects/Sandbox/**"]      # never lint these paths

[rules.BIND004]                        # or [rules.polling-interval]
minimum-interval = 5000
```

See the [configuration guide](https://ignition-lint.mustrysolutions.com/guides/configuration/)
and the [reference](https://ignition-lint.mustrysolutions.com/reference/configuration/).

## Output formats and CI

`--output-format` takes `text` (default), `concise`, `grouped`, `json`,
`json-lines`, `sarif`, `github`, `azure`, `gitlab`, `junit` and `pylint`.
In GitHub Actions, with annotations on the pull request:

```yaml
- name: Install ignition-lint
  run: |
    curl -sSfL https://github.com/Mustry-Solutions/ignition-lint/releases/download/v0.3.0/ignition-lint-linux-x64.tar.gz \
      | tar -xz -C "$RUNNER_TEMP"
    echo "$RUNNER_TEMP/ignition-lint-linux-x64" >> "$GITHUB_PATH"
- run: ignition-lint check --output-format github
```

The [CI guide](https://ignition-lint.mustrysolutions.com/guides/ci/) covers SARIF
code scanning, GitLab Code Quality, Azure DevOps, JUnit and caching.

## pre-commit

```yaml
# .pre-commit-config.yaml
repos:
  - repo: https://github.com/Mustry-Solutions/ignition-lint
    rev: v0.3.0
    hooks:
      - id: ignition-lint        # or ignition-lint-fix to apply safe fixes
```

The hook builds from source on first use, which needs a Rust toolchain.
A drop-in `ign-lint` hook replaces ign-lint's own. See the
[pre-commit guide](https://ignition-lint.mustrysolutions.com/guides/pre-commit/).

## Migrating from ign-lint

ignition-lint has an equivalent for every ign-lint rule.
`ignition-lint migrate` converts `rule_config.json` to `ignition-lint.toml`.
`ignition-lint ign-lint [ARGS]` (or a link named `ign-lint`) keeps ign-lint
0.6.4's command line and output.

On the development branch, use `ignition-lint migrate --ignition-version 8.1`
for 8.1 Perspective projects and script libraries. The CLI defaults to 8.3.
Set `ignition-version` in per-path overrides for mixed repositories. Pin an
exact release such as `"8.3.8"` or use `"8.3"` for compatibility warnings
across measured patches. `ignition-lint check --help` lists the available targets. Version selection is not in the 0.3.0 wheel. The 8.1
target does not include a Designer module or aggregate gateway event scripts.

> [!WARNING]
> ignition-lint finds more than ign-lint, so a CI gate that passes with
> ign-lint can fail after the switch. For example, `BIND005` reports
> references to view `custom` properties and `params` that do not exist.
> These findings are real. To switch without breaking the build, run
> `ignition-lint migrate`, then `ignition-lint baseline`, and gate on
> `ignition-lint check`: only new findings fail.

See the [migration guide](https://ignition-lint.mustrysolutions.com/guides/migrating-from-ign-lint/)
and the [differences from ign-lint](docs/compat/ign-lint-differences.md).

## Adopting on an existing project

### Baseline

A baseline records today's findings so that only new ones fail:

```sh
ignition-lint baseline                 # writes .ignition-lint-baseline.json; commit it
ignition-lint check                    # known findings are hidden; new ones fail
ignition-lint check --prune-baseline   # drop entries whose findings were fixed
```

See the [baseline guide](https://ignition-lint.mustrysolutions.com/guides/baseline/).

### Suppressing findings

In scripts, with a comment:

```python
value = legacy_global  # ignition-lint: ignore[SCR101]
# ignition-lint: ignore-file[SCR102]
```

JSON resources such as `view.json` have no comments: use `exclude`,
`[[overrides]]` or the baseline. See
[suppressing findings](https://ignition-lint.mustrysolutions.com/guides/suppressions/).

## Editors

`ignition-lint server` is a language server: findings while you type, quick
fixes and rule documentation on hover. The [VS Code extension](editors/vscode)
runs it; other editors start it directly. See the
[editors guide](https://ignition-lint.mustrysolutions.com/guides/editors/).

## Rules

[docs/rules/README.md](docs/rules/README.md) lists every rule with its
severity, default and fix. `ignition-lint rule <CODE>` shows a rule's page.

## History

ignition-lint started as Eric Knorr's
[ignition-lint](https://github.com/etknorr/ignition-lint), which BW Design
Group continued as [ign-lint](https://github.com/bw-design-group/ignition-lint).
Mustry Solutions wrote this linter separately as `iglint`; the projects have
since joined, and ignition-lint is now a collaboration that Mustry
maintains. Files and comments that use the `iglint` name are still read.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Changes are listed in
[CHANGELOG.md](CHANGELOG.md).

## License

Licensed under either of [Apache License, Version 2.0](LICENSE-APACHE) or
[MIT license](LICENSE-MIT) at your option. Third-party material is listed in
[NOTICE](NOTICE).

Unless you explicitly state otherwise, any contribution intentionally
submitted for inclusion in ignition-lint by you, as defined in the Apache-2.0
license, shall be dual licensed as above, without any additional terms or
conditions.

ignition-lint is not affiliated with or endorsed by Inductive Automation.
