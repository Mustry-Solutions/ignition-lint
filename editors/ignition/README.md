# Ignition Lint

Ignition Lint runs the [ignition-lint](../../README.md) linter on the Ignition gateway and shows what it finds in the Designer, where you edit: underlined in the script editors,
listed in a Problems panel, counted in the status bar and badged in the Project Browser. Every
finding takes you to the script, binding, event or component it is about, and the fixes the linter
can make are one click away. Unsaved edits are linted as you work, so a problem shows up before
you save it.

## Features

- **Findings in the editor.** Project library scripts and gateway event scripts are underlined as
  you type, with the message in a tooltip and a mark in the editor's error strip. Perspective's
  event, binding transform, expression, message handler, custom method and change script dialogs
  show the findings of the text they hold.
- **Problems panel.** View > Panels > Problems docks a list at the bottom of the Designer. Findings
  are grouped by the linter's rule categories (Scripts, Bindings and expressions, References,
  View structure, Naming, ...), worst first. **Current** shows the resource you are editing,
  **Project** the whole project. The severity buttons show the counts and hide or show each
  severity; the filter matches message, rule, resource and component.
- **Go to.** The arrow on a row, a double-click or Enter opens the resource and selects the
  problem: the line range in a script, or the component in a view with its binding, event,
  message handler or custom method editor open.
- **Fix.** The light bulb on a row, Ctrl+. or the editor's right-click menu applies the linter's
  fix as an undoable edit. Fixes the linter marks unsafe are labeled "may change behavior".
  **Fix all**, shown when there are safe fixes, applies only those. Save the project to keep a
  fix.
- **Suppress.** Right-click a script finding to add `# iglint: ignore[CODE]` to its line. The Designer
  writes this marker so gateways with either binary version can read it.
- **Rule documentation.** Right-click a finding for the rule's documentation from the bundled
  linter.
- **Status bar and Project Browser.** The status bar shows the project's error and warning counts
  (click to open Problems). Resources with errors or warnings carry a badge, and a collapsed folder
  carries the error badge when something inside it has errors.
- **Gateway engine.** The gateway lints saved projects, lints them again shortly after each save
  and tells the open Designers. The same findings are served over REST for scripts and CI.

## Requirements

- Ignition 8.3.3 or newer on the 8.3 line, or Ignition 2027 with the separate
  `Ignition-Lint-2027` module.
- A gateway on Linux (x64 or arm64), macOS or Windows (x64), the platforms ignition-lint ships
  for. On any other platform the module loads and the Designer reports that the gateway cannot lint.
- Perspective is optional. Without it, scripts and other resources are still linted and go to
  their own editors.

A release of the module bundles the ignition-lint binaries of the same release. A build from
source bundles the ignition-lint release pinned in `gradle/libs.versions.toml`. Nothing is
downloaded at runtime.

## Installation

From a release: download `Ignition-Lint-<version>.modl` from the
[GitHub release](https://github.com/Mustry-Solutions/ignition-lint/releases) and install it from
the gateway's Modules page. A release built without a signing certificate is named
`Ignition-Lint-<version>.unsigned.modl`, and the gateway installs it only when started with
`-Dignition.allowunsignedmodules=true`.

From source:

```bash
./gradlew build      # build/Ignition-Lint.unsigned.modl, or the signed build with signModule=true
```

The module id is `org.ignitionlint.IgnitionLint`. A build for another publisher sets its own id
with `-PmoduleId=<id>` (or `moduleId` in `gradle.properties`). Gateways treat modules with
different ids as different modules, so uninstall one build before installing a build with another
id.

## Usage

Open a project in the Designer. The status bar shows the project's counts once the gateway has
linted it, usually within a few seconds. Open View > Panels > Problems for the list. Open a script
or a view to see its findings in place.

### Configuration

The linter reads `ignition-lint.toml` from the project folder on the gateway and the folders
above it: `data/projects/<project>/ignition-lint.toml` for one project,
`data/ignition-lint.toml` for every project on the gateway (`iglint.toml`, the former name, is
read too). It selects rules, sets severities and controls fixes; see the
[ignition-lint documentation](https://ignition-lint.mustrysolutions.com) for the settings. The file is not a
project resource, so the Designer does not edit it. Keep it with the project in source control or
edit it on the gateway. Open Designers pick up a change within a few seconds, and errors in the
file are shown at the top of the Problems panel.

Many fixes are unsafe by default because a script might read project files. A project whose
scripts never do can say so, and those fixes become safe:

```toml
[fix]
assume-scripts-do-not-read-workspace-files = true
```

To run another ignition-lint build, set the system property `ignition-lint.binary` to its path
(for example `wrapper.java.additional.N=-Dignition-lint.binary=/opt/ignition-lint/ignition-lint` in
`ignition.conf`).

### REST API

Both routes need the gateway's read permission: an API token (`X-Ignition-API-Token`) whose
security levels are in the gateway's read permissions, or a signed-in web session.

| Route | Answer |
|---|---|
| `GET /data/ignition-lint/status` | Whether the gateway can lint, the linter version and platform |
| `GET /data/ignition-lint/projects/<project>/findings` | The saved project's findings; `404` for an unknown project |

```bash
curl -s -H "X-Ignition-API-Token: $TOKEN" \
  https://gateway:8043/data/ignition-lint/projects/LintDemo/findings
```

```json
{
  "project": "LintDemo",
  "revision": 1793314837512,
  "checkedAt": 1793314837689,
  "durationMs": 155,
  "findings": [
    {
      "code": "SCR102",
      "name": "unused-import",
      "severity": "warning",
      "message": "`os` imported but unused",
      "file": "projects/LintDemo/ignition/script-python/inventory/code.py",
      "line": 5,
      "column": 8,
      "nodePath": "inventory",
      "fix": { "applicability": "safe", "message": "Remove unused import `os`" },
      "url": "https://github.com/Mustry-Solutions/ignition-lint/blob/main/docs/rules/SCR102.md"
    }
  ]
}
```

Each finding also carries its resource (`moduleId`, `typeId`, `resourcePath`, `dataKey`), its
end position and offsets, and a `fingerprint` that stays the same while the problem does.
`error` is set when the project could not be linted.

## Development

```bash
cp gradle.properties.template gradle.properties   # once
./gradlew build                                   # build and run the unit tests
./gradlew build deployModl                        # install on hostGateway
cd docker && docker compose up -d                 # dev gateway with the LintDemo project
docker compose restart gateway                    # after each rebuild
```

The dev gateway answers at `https://ignition-lint.localtest.me` (admin / password) through the
shared Traefik proxy. `examples/projects/LintDemo` is mounted live: each of its resources produces
a known finding. Gateway contract tests are in `tests/ci` and run against the CI compose overlay;
see `AGENTS.md`.

### Designer smoke test

Use the [BW Designer automation harness](https://github.com/bw-design-group/ignition.modules.test-framework/tree/main/tools/designer-harness)
for changes to the Problems panel, navigation, fixes or suppression. It starts a real Designer
on a virtual display. Access to the private BW repository is required to fetch `designer.sh`.

Start a separate development gateway with the candidate module. Mount a writable copy of
`examples/projects/` if the test saves resources. Set `GATEWAY_URL` to the address reachable from the
Linux test environment, such as the gateway's service name when both run on a Docker network.

```bash
export GATEWAY_URL=http://gateway:8088  # replace with the dev gateway URL
export DESIGNER_PROJECT=LintDemo
bash ./designer.sh deps
bash ./designer.sh full "$DESIGNER_PROJECT"
bash ./designer.sh shot before
```

Run `full` in a dedicated container or VM because it stops existing Designer processes in its environment. On an ARM host, use an
x86-64 Linux container if the gateway supplies the x86-64 Designer runtime.

Use `windows` to confirm that `LintDemo` is open. Read the fresh screenshot before calling
`click`, `dblclick` or `key`. For a suppression smoke test, open the relevant script finding in
Problems, choose **Suppress** from its context menu, and save the project. Verify that the result
appears in the saved script and the finding clears. Record the module commit, result and relevant
screenshots in `editors/ignition/.testing/` relative to the repository root. See the upstream
[command reference and coordinate caveats](https://github.com/bw-design-group/ignition.modules.test-framework/blob/main/tools/designer-harness/README.md).

## Troubleshooting

- **The status bar says "Lint unavailable".** The gateway log has a line starting "The linter is
  not available on this gateway" with the reason: an unsupported platform, or a data folder where
  the bundled executable cannot be unpacked or run (for example mounted `noexec`). Set
  `ignition-lint.binary` to an ignition-lint executable that can run there.
- **Every Tailwind class is reported as an unknown style class (STYLE001).** The linter checks
  class names against the project's style classes and the gateway's themes; it does not see the
  CSS the Perspective Tailwind module generates. Turn the rule off for those projects:

  ```toml
  [rules.STYLE001]
  enabled = false
  ```

- **A new script shows fewer findings than expected.** Until a resource is saved once, it is
  linted on its own, so references to and from the rest of the project are not checked.
- **A Perspective dialog shows no findings.** Findings in dialogs come from the text the view
  holds. Apply the dialog's changes and they appear after a short pause.
- **There is no Fix all button.** It shows only while a shown finding has a safe fix. Single fixes marked "may
  change behavior" are still available on each row; see Configuration for making them safe. The
  linter judges a fix against every project on the gateway, so anything it cannot read in any
  project keeps fixes everywhere unsafe: a third-party Perspective component, or the Vision client
  tags file (`com.inductiveautomation.vision/client-tags/data.bin`) a Designer save adds to every
  project while Vision is installed. The fix's tooltip gives the reason.
- **REST answers 401 or 403.** 401: no or unknown token. 403: the token's security levels are not
  in the gateway's read permissions.

## Contributing

See the repository's [CONTRIBUTING.md](../../CONTRIBUTING.md). For the module, user-facing changes
add a line to `CHANGELOG.md` in this folder under `[Unreleased]`, and
`./gradlew spotlessCheck build` passes before pushing.

## License

Licensed under MIT or Apache-2.0, like the rest of the repository (see `LICENSE-MIT`,
`LICENSE-APACHE` and `NOTICE` at its root). Ignition Lint is not affiliated with or endorsed by
Inductive Automation.
