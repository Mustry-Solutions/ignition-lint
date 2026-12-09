# ignition-lint

A fast linter for [Ignition](https://inductiveautomation.com/ignition/) 8.3
projects, written in Rust.

ignition-lint reads an Ignition project the way the gateway stores it on disk and
checks:

* **Perspective views**: component tree, properties, bindings, transforms,
  event actions, message handlers and custom methods;
* **Jython 2.7 scripts** everywhere they live: project library, gateway and
  session events, WebDev handlers, tag event scripts, and the scripts embedded
  in `view.json` (findings point inside the JSON string);
* **expressions** in bindings, transforms, tags and named query parameters;
* **cross-resource references**: views, named queries, library functions,
  message types, style classes, page URLs, parent projects;
* **tags and gateway resources**: UDT types and parameters, tag paths, alarm
  bindings, history providers.

It has more than 100 rules, auto-fixes, a language server for editors, and a
compatibility mode for projects that use
[ign-lint](https://github.com/bw-design-group/ignition-lint). See the
[rule reference](docs/rules/README.md) and the documentation at
<https://iglint.mustrysolutions.com/>.

## Why

* **Correct.** The script parser accepts exactly what Ignition's Jython 2.7
  accepts and is tested against it; `system.*` functions, expression
  functions and Perspective components come from a real 8.3 gateway. A false
  positive is a bug.
* **Precise.** Every finding has an exact location in the file on disk, also
  inside scripts and expressions embedded in JSON.
* **Project-aware.** Unknown views, named queries, library functions and
  message types are found across the whole project, including inherited
  projects.
* **Fast.** Each file is read and parsed once, in parallel, and results are
  cached.

## Performance

Benchmarks against ign-lint and how to reproduce them are in
[bench/README.md](bench/README.md).

## Installation

Use VS Code or Cargo until the first release under the `ignition-lint` name.

* Prebuilt binaries for the renamed tool will be attached to its
  [GitHub release](https://github.com/Mustry-Solutions/ignition-lint/releases):
  `ignition-lint-linux-x64.tar.gz`, `ignition-lint-linux-arm64.tar.gz` (static, any
  distribution), `ignition-lint-macos.tar.gz` (Intel and Apple silicon) and
  `ignition-lint-windows-x64.zip`, with their checksums in `SHA256SUMS`. Unpack the
  archive and put `ignition-lint` (or `ignition-lint.exe`) on your `PATH`:

  ```sh
  curl -sSfL https://github.com/Mustry-Solutions/ignition-lint/releases/latest/download/ignition-lint-linux-x64.tar.gz | tar -xz
  sudo install ignition-lint-linux-x64/ignition-lint /usr/local/bin/
  ```

* With Cargo (Rust 1.90 or newer):

  ```sh
  cargo install --locked --git https://github.com/Mustry-Solutions/ignition-lint ignition-lint
  # or, from a clone:
  cargo install --locked --path crates/ignition_lint
  ```

* The VS Code extension is on the
  [Visual Studio Marketplace](https://marketplace.visualstudio.com/items?itemName=mustry-solutions.ignition-lint),
  with the binary for every platform inside. It is also attached to the
  releases as `ignition-lint-vscode.vsix`:

  ```sh
  code --install-extension mustry-solutions.ignition-lint
  ```

* Once ignition-lint is published to PyPI, the wheel installs the binary into a Python environment:

  ```sh
  pip install ignition-lint      # or: uv tool install ignition-lint / pipx install ignition-lint
  ```

Check the installation with `ignition-lint --version`. More details are on the
[installation page](https://iglint.mustrysolutions.com/installation/) of
the documentation.

## Quick start

Run ignition-lint in the directory that holds your `projects/` folder (a gateway
data directory or a project repository):

```sh
ignition-lint                      # same as `ignition-lint check .`
ignition-lint check projects/MyProject
ignition-lint check --fix          # apply safe fixes
ignition-lint check --diff         # show the fixes instead of writing them
ignition-lint check --statistics   # count findings per rule
ignition-lint rules                # list the rules
ignition-lint rule SCR101          # explain a rule
```

A directory is searched for Ignition projects and gateway resource
collections; Python files are linted as Ignition scripts only inside
them. A `.py` file named on the command line is linted on its own, as a
standalone script. When a directory holds nothing to lint (a folder of
loose `.py` files without a `project.json`), the run says so on standard
error and exits with `0`.

Output looks like this:

```text
projects/fixture-hmi/com.inductiveautomation.perspective/views/Main/Overview/view.json:85:43: BIND004 [warning] `now` polls every 1000 ms, faster than the minimum of 10000 ms
   |
85 |                 "expression": "dateFormat(now(1000), \"HH:mm:ss\")"
   |                                           ^^^
   |
   = note: at root/Clock.props.text@binding
```

Exit status: `0` when no finding reaches the `--error-on` level (default
`warning`), `1` when one does, `2` for usage, configuration and internal
errors. `--exit-zero` always exits with `0` on findings.

## Configuration

ignition-lint looks for `ignition-lint.toml`, `.ignition-lint.toml` or a `pyproject.toml` with a
`[tool.ignition-lint]` table, starting at the linted path and going up. Without one,
the default rule set runs. Every key is optional:

```toml
# ignition-lint.toml
# extend = "../shared/ignition-lint.toml"    # build on another configuration file
# select = ["ALL"]                    # replace the default set
extend-select = ["NAME001", "REF011"]  # opt-in rules, on top of the defaults
ignore = ["A11Y"]                      # codes, prefixes, names or categories
# unfixable = ["NAME001"]             # report, but never apply these fixes
exclude = ["projects/Sandbox/**"]      # never lint these paths
# extend-exclude = ["projects/Old/**"] # add to the excludes of `extend`
strict = false                         # also report dynamic references
baseline = "ci/ignition-lint-baseline.json"   # default: .ignition-lint-baseline.json, if present
# projects = ["../shared/projects/Base"]           # more of the workspace
# gateways = ["../gateway/data/config/resources"]
# respect-gitignore = true            # skip files Git ignores
# cache-dir = ".ignition_lint_cache"         # default: .ignition_lint_cache in the root
# output-format = "text"

[rules.BIND004]                        # or [rules.polling-interval]
minimum-interval = 5000

[rules.SCR103]
severity = "error"
exclude = ["projects/*/ignition/script-python/legacy/**"]

[rules.NAME001]
convention = "PascalCase"
target-node-types = ["component"]

[[overrides]]
files = ["projects/Legacy/**"]
ignore = ["NAME"]
severity = { SCR = "info" }

[fix]
# assume-scripts-do-not-read-workspace-files = true  # see below
# vetted-system-functions = ["system.mes.getThing"]  # see below
# vetted-expression-functions = ["myModuleFunction"]
```

* `select` replaces the default set, `extend-select` adds to it, `ignore`
  (or its alias `extend-ignore`) removes rules. Selectors are rule codes
  (`SCR101`), names (`undefined-name`), code prefixes (`SCR1`), categories
  (`SCR`) or `ALL`.
* `extend` names another configuration file (a TOML file with these keys,
  or a `pyproject.toml` with `[tool.ignition-lint]`), relative to this one, that
  this file builds on; it may extend another in turn (a cycle is an
  error). The base is read first: a key this file sets wins, the
  `select`/`ignore` lists of each file apply in order (base first),
  `[rules.*]` tables are merged per rule and `[[overrides]]` are added.
* `exclude` replaces the excludes of an extended file, `extend-exclude`
  adds to them.
* `unfixable` (selectors, default none): findings of these rules are
  still reported, but their fixes are never applied (`--fix`, the
  editor).
* `projects` and `gateways` (paths relative to the configuration file,
  default none): more project directories and gateway configuration
  trees for the workspace. They are analysed with the rest (parent
  projects, references, the safety of fixes) but only linted when you
  name them on the command line.
* `respect-gitignore` (default `true`): skip files that `.gitignore`,
  `.ignore` and Git's excludes ignore. Ignored files still count for the
  workspace analysis; they are only not reported.
* `cache-dir` (default `.ignition_lint_cache` in the root): where the result
  cache lives; `--cache-dir` overrides it and `--no-cache` turns the
  cache off.
* `[rules.<code or name>]` sets `severity`, `enabled`, a per-rule `exclude`
  and the rule's options (see each rule's page).
* `[[overrides]]` apply other settings to the files matching `files`.
* `[fix] assume-scripts-do-not-read-workspace-files` (default `false`):
  every fix edits a file of the workspace, and a script that reads that
  file (`open(path).read()`, its size or modification time) sees the
  edit; a script that writes, appends to, renames or deletes one changes
  what the fix edits or moves it where a later read sees it. So while
  any code in the workspace may access a workspace file (any file
  operation whose path is not a literal outside the workspace, whatever
  its mode, or code that is not vetted), every fix is unsafe and says
  where that code is. Setting
  this to `true` states that no script reads the files of the workspace;
  checking that is your responsibility. It lifts only this condition,
  not the other reasons a fix may be unsafe.
* `[fix] vetted-system-functions` and `vetted-expression-functions`
  (default empty): a `system.*` function or an expression function that
  Ignition 8.3 does not have (one of a third-party module) may run code,
  read a frame or read files, so it keeps the fixes that depend on what
  code can do from being safe, and the fix says where it is. List the
  ones you have checked cannot: a `system.*` path also covers what is
  read from it (`system.mes.getThing` covers `system.mes.getThing.x`),
  expression functions match in any letter case. Checking them is your
  responsibility. `SCR201`'s `allow` and `BIND002`'s `extra-functions`
  only silence those rules' findings.
* Globs are relative to the configuration file and always use `/`.
* The command line wins over the file: `--select`, `--extend-select`,
  `--ignore`, `--strict`, `--config FILE`, `--isolated`. `--select`
  replaces the selection everywhere, `[[overrides]]` included, so an
  override's `select`/`extend-select` cannot re-add a rule the command line
  left out; `--extend-select` only adds and `--ignore` only removes. The
  same holds in ign-lint compatibility mode and for migrated configurations.

`ignition-lint check --show-settings` prints the settings that apply to a path, and
`ignition-lint check --show-files` the files that would be linted.

## Migrating from ign-lint

ignition-lint has an equivalent for every ign-lint rule and reads ign-lint's
configuration.

* **Convert once:** `ignition-lint migrate` turns `rule_config.json` into
  `ignition-lint.toml`. If an ign-lint whitelist (`.ignition-lint-whitelist.txt` or
  `.whitelist.txt`) exists, the whitelisted files' current findings go into a
  baseline instead, so those files are linted from now on and only new
  findings fail. `ignition-lint migrate --dry-run` shows the result first.
  ign-lint lints only `view.json` files, so the rules it runs on top of
  ignition-lint's defaults (`SCR900`, which runs pylint, above all) are selected
  for views only, in an `[[overrides]]` entry with
  `files = ["**/view.json"]`; library modules, gateway events and WebDev
  scripts get ignition-lint's native rules. Move a rule out of that entry (into
  `extend-select`) to run it everywhere. `ignition-lint check` with a
  `rule_config.json` uses the same scope.
* **Keep the old command line:** `ignition-lint ign-lint [ARGS]` accepts ign-lint
  0.6.4's arguments (`--config`, `--files`, `--whitelist`,
  `--ignore-warnings`, `--results-output`, ...) and prints ign-lint's output
  format. Called through a link named `ign-lint`, the binary behaves the same,
  so existing scripts keep working:

  ```sh
  ln -s "$(command -v ignition-lint)" /usr/local/bin/ign-lint
  ign-lint --config rule_config.json --files "**/view.json"
  ```

* `ignition-lint check` also reads a `rule_config.json` when no `ignition-lint.toml`
  exists, with a deprecation warning.

> [!WARNING]
> `ignition-lint ign-lint` finds more than ign-lint, so a CI gate that passes with
> ign-lint can fail after the switch. For example, `BIND005` reports
> references to view `custom` properties and `params` that do not exist,
> which ign-lint's `ComponentReferenceValidationRule` does not check, and
> `PylintScriptRule` also runs ignition-lint's own script rules. `ignition-lint ign-lint`
> has no baseline (its `--whitelist` skips whole files). To adopt ignition-lint
> without breaking the build, run `ignition-lint migrate` and then
> `ignition-lint baseline` first, and gate on `ignition-lint check`: today's findings are
> recorded in `.ignition-lint-baseline.json` and only new ones fail. The extra
> `BIND005` errors are real (a reference that resolves nowhere evaluates to
> `null` with a bad quality); the baseline lets you fix them over time.

The differences in findings are listed in
[docs/compat/ign-lint-differences.md](docs/compat/ign-lint-differences.md).

## Suppressing findings

In scripts, with a comment:

```python
value = legacy_global  # ignition-lint: ignore[SCR101]
x = 1  # ignition-lint: ignore[unused-variable, SCR1]
# ignition-lint: ignore-file[SCR102]
```

`ignore` applies to findings that start on the comment's line; at the end
of a statement that spans several lines, to the whole statement.
`ignore-file` applies to the whole script. Unused suppressions are reported
(`SCR123`).

`view.json` and other JSON resources have no comments: use `exclude`, a
per-rule `exclude`, `[[overrides]]` or the baseline.

## Baseline

A baseline records the current findings so that only new ones fail, which
lets you adopt ignition-lint on a large project at once:

```sh
ignition-lint baseline             # writes .ignition-lint-baseline.json
ignition-lint check                # known findings are hidden; new ones fail
ignition-lint check --prune-baseline   # drop entries whose findings were fixed
```

Entries are matched by rule, file and a fingerprint that survives moving code
around. Paths in the baseline are relative and use `/`, so one file works on
every platform. Commit it.

## Output formats and CI

`--output-format` (or `output-format` in the configuration) takes `text`
(default), `concise`, `grouped`, `json`, `json-lines`, `sarif`, `github`,
`azure`, `gitlab`, `junit` and `pylint`. `--output-file FILE` writes the
report to a file.

The download examples require a release with assets named `ignition-lint-*`. GitHub Actions, with annotations on the pull request and code scanning:

```yaml
- name: Install ignition-lint
  run: |
    curl -sSfL https://github.com/Mustry-Solutions/ignition-lint/releases/latest/download/ignition-lint-linux-x64.tar.gz \
      | tar -xz -C "$RUNNER_TEMP"
    echo "$RUNNER_TEMP/ignition-lint-linux-x64" >> "$GITHUB_PATH"
- run: ignition-lint check --output-format github
- run: ignition-lint check --output-format sarif --output-file ignition-lint.sarif --exit-zero
- uses: github/codeql-action/upload-sarif@v3
  with:
    sarif_file: ignition-lint.sarif
```

(Uploading SARIF needs `permissions: security-events: write`.)

Azure DevOps (`##vso[task.logissue]` lines show up in the build summary):

```yaml
- script: |
    curl -sSfL https://github.com/Mustry-Solutions/ignition-lint/releases/latest/download/ignition-lint-linux-x64.tar.gz \
      | tar -xz -C "$(Agent.TempDirectory)"
    "$(Agent.TempDirectory)/ignition-lint-linux-x64/ignition-lint" check --output-format azure
  displayName: ignition-lint
```

GitLab Code Quality:

```yaml
ignition-lint:
  image: python:3.12   # any Linux image with curl
  script:
    - curl -sSfL -o /tmp/ignition-lint.tar.gz https://github.com/Mustry-Solutions/ignition-lint/releases/latest/download/ignition-lint-linux-x64.tar.gz
    - tar -xzf /tmp/ignition-lint.tar.gz -C /usr/local/bin --strip-components=1 ignition-lint-linux-x64/ignition-lint
    - ignition-lint check --output-format gitlab --output-file gl-code-quality-report.json
  artifacts:
    when: always
    reports:
      codequality: gl-code-quality-report.json
```

JUnit XML (`--output-format junit`) works with most other CI systems. Once
the renamed package is published to PyPI, an image with Python can install
it with `pip install ignition-lint`.

## pre-commit

Replace `vX.Y.Z` with a tag that contains the renamed hooks or pin a commit
from `main` after the rename.

```yaml
# .pre-commit-config.yaml
repos:
  - repo: https://github.com/Mustry-Solutions/ignition-lint
    rev: vX.Y.Z
    hooks:
      - id: ignition-lint        # or ignition-lint-fix to apply safe fixes
```

To replace ign-lint's own pre-commit hook, keep its id and change only
the repository: the `ign-lint` hook runs `ignition-lint ign-lint` with the same
`files` pattern (`view\.json$`), file types, default `args`
(`--config=.ignition-lint-precommit.json`) and file passing, so your
configuration, `args` overrides, output and exit status stay as they were:

```yaml
repos:
  - repo: https://github.com/Mustry-Solutions/ignition-lint   # was bw-design-group/ignition-lint
    rev: vX.Y.Z
    hooks:
      - id: ign-lint
        args: ["--config=rule_config.json", "--ignore-warnings"]   # optional, as before
```

These hooks build ignition-lint from source on first use, which needs a Rust
toolchain. Once the renamed package is published to PyPI, a local hook can use its wheel:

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

Only the changed files are reported and fixed, but ignition-lint analyses the
whole workspace around them (every project and gateway collection below
the workspace root: the configuration file's directory, the directory that
holds `projects/`, or the Git work tree), so cross-resource rules and the
safety of fixes are the same as for a run over the whole repository. A
warm single-file run takes a few tens of milliseconds on a workspace of
3,000 files.

A linked Git work tree (`git worktree add`, also one inside the repository
such as `.worktrees/feature` or `.claude/worktrees/feature`) is a checkout
of its own: the hook that runs in it analyses the work tree's projects and
collections, as if it were a separate clone, and runs in the main checkout
do not read the work tree's files. Submodules and nested repositories
stay part of the repository around them. ignition-lint reads the `.git` entries
on disk, not `GIT_DIR` or `GIT_WORK_TREE`, so the hook and a run from a
shell find the same workspace root.

## Editors

`ignition-lint server` is a language server (LSP over standard input and output):
findings while you type, quick fixes, "fix all" and rule documentation on
hover. Every fix it applies is computed when you pick it by a fresh
`ignition-lint check --fix` of the folder on the disk as it would be after
saving the file you fix, so it is the fix the command line would make.
While any other open file has unsaved changes, no fix is computed: save
the other files first (editors that show disabled code actions, such as
VS Code, say so). Nor is one computed for a file that starts with a byte
order mark or is not valid UTF-8. The findings shown while you type leave
out pylint (`SCR900`): the server does not run pylint for them, and
`ignition-lint check` reports them. The fresh check behind a fix runs pylint
when the configuration selects `SCR900`, as `ignition-lint check --fix` does. The VS Code extension in
[editors/vscode](editors/vscode) runs it; other editors can start
`ignition-lint server` directly.

## Rules

[docs/rules/README.md](docs/rules/README.md) lists every rule by category,
with its default severity, whether it runs by default and whether it can fix
findings. `ignition-lint rule <CODE>` shows the same page in the terminal.

## History

ignition-lint started as Eric Knorr's
[ignition-lint](https://github.com/etknorr/ignition-lint), a linter for Ignition
Perspective projects. BW Design Group took it over and continued it as
[ign-lint](https://github.com/bw-design-group/ignition-lint). Mustry
Solutions wrote this linter separately as `iglint`; the projects have since
joined, and ignition-lint is now a collaboration that Mustry maintains. The
`ign-lint` compatibility mode keeps projects set up for ign-lint working.

The former name still works where it was configured: `iglint.toml`,
`.iglint.toml`, `[tool.iglint]` in `pyproject.toml`,
`.iglint-baseline.json` and `# iglint: ignore[...]` comments are read, and
a current standalone TOML file takes precedence over a former standalone file in the same directory. Standalone files take precedence over `pyproject.toml`, where `[tool.ignition-lint]` wins over `[tool.iglint]`.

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
