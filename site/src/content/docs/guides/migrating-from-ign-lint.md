---
title: Migrating from ign-lint
description: Switch from ign-lint to ignition-lint with ignition-lint migrate, or keep ign-lint's command line with ignition-lint ign-lint, without breaking the build.
---

ignition-lint has an equivalent for every rule of [ign-lint](https://github.com/bw-design-group/ignition-lint) 0.6.4 and reads ign-lint's configuration (`rule_config.json`) and whitelist files. There are two ways to switch:

- **Convert once** with `ignition-lint migrate`, and use `ignition-lint check` from then on. Recommended.
- **Keep the old command line** with `ignition-lint ign-lint`, which accepts ign-lint's arguments and prints ign-lint's output format.

For an 8.1 project, use a build newer than 0.3.0 that includes version selection. Run these commands next to `rule_config.json`. Install `pylint` on your PATH if you use `PylintScriptRule`.

```sh
ignition-lint ign-lint --ignition-version 8.1
ignition-lint migrate --ignition-version 8.1 --dry-run
ignition-lint migrate --ignition-version 8.1
ignition-lint check
```

Use `--ignition-version 8.1.48` instead of `8.1` to pin a specific release. The first command checks Perspective views as ign-lint did. Review the dry run before writing the configuration. The last command also checks the project script library. The generated excludes skip the old configuration and Pylint scripts left in `.ignition-lint/debug`. Neither conversion nor linting requires a module on the 8.1 gateway.

## Rule mapping

| ign-lint rule | ignition-lint |
|---|---|
| `NamePatternRule` | [`NAME001`](/reference/rules/name001/) |
| `PollingIntervalRule` | [`BIND004`](/reference/rules/bind004/) |
| `PylintScriptRule` | [`SCR900`](/reference/rules/scr900/) (the real pylint) and every default `SCR` rule that no other ign-lint rule maps to |
| `BadComponentReferenceRule` | [`VIEW018`](/reference/rules/view018/) |
| `ComponentReferenceValidationRule` | [`BIND005`](/reference/rules/bind005/) (expressions and property bindings) and [`SCR305`](/reference/rules/scr305/) (scripts) |
| `UnusedCustomPropertiesRule` | [`VIEW015`](/reference/rules/view015/) |
| `ExcessiveContextDataRule` | [`VIEW006`](/reference/rules/view006/) |
| `PropertyAccessRule` | [`VIEW012`](/reference/rules/view012/) |
| `PropertyPersistenceRule` | [`VIEW013`](/reference/rules/view013/) |

ign-lint's option names are mapped too, so a `rule_config.json` configures the ignition-lint rules (`minimum_interval` becomes `minimum-interval`, and so on).

## Option 1: `ignition-lint migrate`

Run it next to `rule_config.json`. `--dry-run` prints the result without writing files:

```sh
ignition-lint migrate --dry-run
```

For a `rule_config.json` that configures `NamePatternRule` and `PollingIntervalRule` and disables `PylintScriptRule`, the output starts like this (shortened):

```toml
# ignition-lint configuration, migrated from rule_config.json by `ignition-lint migrate`.

[rules.NAME001]
# name-pattern: Name does not follow the configured naming convention, from ign-lint NamePatternRule.
convention = "PascalCase"
target-node-types = ["component"]

[rules.BIND004]
# polling-interval: Expression polls faster than the minimum interval, from ign-lint PollingIntervalRule.
severity = "error"
minimum-interval = 5000

[rules.SCR001]
# syntax-error: Script does not parse with Jython 2.7, from ign-lint PylintScriptRule.
enabled = false

# ... one entry per native SCR rule, all disabled because PylintScriptRule is ...

# ign-lint runs every rule that is not disabled, on `view.json` files only.
[[overrides]]
files = ["**/view.json"]
select = ["NAME001", "VIEW012", "VIEW013", "VIEW018"]
```

followed by a summary of the mapping:

```text
  NamePatternRule -> NAME001
  PollingIntervalRule -> BIND004
  PylintScriptRule: disabled (SCR001, SCR002, SCR003, SCR101, ...)
  BadComponentReferenceRule -> VIEW018
  ComponentReferenceValidationRule -> BIND005, SCR305
  ...
  NAME001, VIEW012, VIEW013, VIEW018 run on `**/view.json` files only, like ign-lint
  1 whitelisted file(s) would be linted, with their findings written to .ignition-lint-baseline.json
```

What it does:

- Each ign-lint rule becomes its ignition-lint rule with the same options and severity. Most ign-lint rules default to `error` where the ignition-lint rule defaults to `warning`, so the migrated file sets `severity = "error"` for them, and the build fails on the same findings as before.
- Disabling `PylintScriptRule` disables the native `SCR` rules it maps to, so the migrated configuration reports what ign-lint did. Remove those `enabled = false` entries to get ignition-lint's script checks, which is the main reason to switch.
- ign-lint lints only `view.json` files, so the rules it runs on top of ignition-lint's defaults are selected for views only, in an `[[overrides]]` entry with `files = ["**/view.json"]`. Library modules, gateway events and WebDev scripts get ignition-lint's native rules. Move a rule out of that entry (into `extend-select`) to run it everywhere. `ignition-lint check` with a `rule_config.json` uses the same scope.
- If an ign-lint whitelist exists (`.ignition-lint-whitelist.txt` or `.whitelist.txt` next to the configuration, or `--whitelist FILE`), the whitelisted files' current findings go into a [baseline](/guides/baseline/) instead. Those files are linted from now on, and only their new findings fail.

Then write the files and gate on `ignition-lint check`:

```sh
ignition-lint migrate          # writes ignition-lint.toml (and .ignition-lint-baseline.json)
ignition-lint baseline         # record today's findings of the other files too
ignition-lint check
```

`--output`, `--baseline` and `--force` choose where the files go and whether existing files are overwritten.

## Option 2: `ignition-lint ign-lint`

`ignition-lint ign-lint [ARGS]` accepts ign-lint 0.6.4's arguments (`--config`, `--files`, `--whitelist`, `--ignore-warnings`, `--results-output`, `--fix`, `--generate-whitelist` and the debug options) and prints ign-lint's output format, with ign-lint's node paths:

```text
$ ignition-lint ign-lint --config rule_config.json --files '**/view.json'
🔧 Loaded configuration from rule_config.json

📄 Evaluating file:
    projects/demo-hmi/com.inductiveautomation.perspective/views/Line/Overview/view.json

❌ Found 3 errors:

  PollingIntervalRule:
    • root.root.children[1].Clock.propConfig.props.text: 'dateFormat(now(1000), "HH:mm:ss")'


  ComponentReferenceValidationRule:
    • root.root.children[0].Title.propConfig.props.text: `view.custom.aera`: custom property `aera` is not defined


  UnusedCustomPropertiesRule:
    • custom.legacyFilter: custom property 'legacyFilter' is defined but never referenced
```

Called through a link named `ign-lint`, the binary behaves the same, so existing scripts keep working:

```sh
ln -s "$(command -v ignition-lint)" /usr/local/bin/ign-lint
ign-lint --config rule_config.json --files "**/view.json"
```

There is also a drop-in [pre-commit hook](/guides/pre-commit/#replacing-ign-lints-hook).

`ignition-lint check` also reads a `rule_config.json` when no `ignition-lint.toml` exists, with a deprecation warning.

## Expect more findings

:::caution
`ignition-lint ign-lint` finds more than ign-lint, so a CI gate that passes with ign-lint can fail after the switch.
:::

For example, `BIND005` reports references to view `custom` properties and `params` that do not exist, which ign-lint's `ComponentReferenceValidationRule` does not check, and `PylintScriptRule` also runs ignition-lint's own script rules. These extra findings are real: a reference that resolves nowhere evaluates to `null` with a bad quality.

`ignition-lint ign-lint` has no baseline (ign-lint's `--whitelist` skips whole files). To adopt ignition-lint without breaking the build, run `ignition-lint migrate`, then `ignition-lint baseline`, and gate on `ignition-lint check`: today's findings are recorded and only new ones fail.

## Intended differences

ignition-lint reproduces ign-lint's findings except where ign-lint is wrong. Each difference is listed, with its reason, in [Differences from ign-lint](/reference/ign-lint-differences/), and pinned by a parity test against output recorded from real ign-lint 0.6.4. The main ones:

- One invalid JSON file is reported (`VIEW001`) and the other files are still linted; ign-lint aborts.
- Deeply nested views are linted; ign-lint aborts the whole run with a `RecursionError` from about 250 nested components.
- References are matched exactly: `{view.custom.foobar}` does not count as a use of `foo`, and comments and strings never match a component reference pattern.
- Scripts are linted one by one, as Ignition compiles them, instead of as one combined file per view. Messages caused by the combined file (module-level naming, quote consistency across scripts) are gone, and names Ignition injects (`system`, the project's library packages) are not reported as undefined.
- `PylintScriptRule` findings depend on the installed pylint, so they are compared by message code, not as part of the parity test.

## Speed

On the synthetic benchmark corpora, `ignition-lint ign-lint` does the same work as ign-lint 7x (50 views) to 43x (20,000 views) faster with pylint, and 11x to 53x faster without, on a 16-CPU machine. On a production customer project of 287 views, with its own configuration and whitelist, `ignition-lint ign-lint` was 14x faster than ign-lint's best configuration with pylint and 23x without. Details and the caveats are in [Performance and caching](/guides/performance/).
