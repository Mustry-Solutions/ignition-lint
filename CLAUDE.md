# CLAUDE.md

Guidance for Claude Code (claude.ai/code) when working in the Ignition Lint
Ignition module repo.

## Cross-cutting patterns

This module follows the BW Design Group house style for Ignition modules.
Repo setup (Gradle, Docker, CI, docs, changelog) follows
`bw-design-group/ignition.modules.showcase/STANDARDS.md`; the rationale lives in
`bw-design-group/ignition.modules.showcase/CLAUDE.md`. Refer to those for:

- Dual-build pattern (`src/v81/java` vs `src/v83/java`, `-PignitionTarget`)
- Reusable release workflow (multi-target signing via DigiCert KeyLocker)
- Public mirror conventions and `include-paths` discipline
- Spotless + Google Java Format AOSP
- JUnit 5 + Mockito + jacoco test infrastructure
- Shared Traefik dev environment (external `proxy` network)

This file documents only what's specific to Ignition Lint.

### Sanctioned exceptions and owner decisions

- **8.3 only (STANDARDS 18.1).** The linter reads 8.3 project folders and the module uses the 8.3
  RPC, push and resource APIs, so `ignition-targets` is `'["8.3"]'`, `requiredIgnitionVersion` is
  8.3.8 and CI runs the 8.3 lane only. The seam is in place: `src/v81/java` in `common`, `gateway`
  and `designer` holds only a `package-info.java`, and the 8.1 target does not compile.
- **Stock image for the 8.3 CI lane (STANDARDS 18.2).** `docker-compose.ci-83.yaml` uses
  `inductiveautomation/ignition:8.3.9`; there is no `docker-compose.ci.yaml`.
- **The CI overlay restores the seed backup** (`-r /restore.gwbk`) and replaces the base compose's
  environment without `GATEWAY_ADMIN_*`. With those set, the image commissions the restored
  gateway again and resets its read permissions, and the contract tests' token is refused.
- **Mirror name.** The public mirror is `bw-design-group/ignition-ignition-lint`, the
  `ignition-<short>` rule applied as is. `bw-design-group/ignition-lint` is the existing ign-lint
  view linter, a different tool.

## Build

```bash
cp gradle.properties.template gradle.properties   # once; gradle.properties is never committed
./gradlew build                                   # build/Ignition-Lint(.unsigned).modl
./gradlew spotlessApply                           # before committing Java/Kotlin changes
```

- The gateway jar bundles the iglint release archives for Linux x64 and arm64, macOS and
  Windows x64 (`bundleLinter` in `gateway/build.gradle.kts`). They are downloaded once from
  `github.com/Mustry-Solutions/iglint/releases` into `~/.gradle/caches/ignition-lint/iglint/<ver>`
  and checked against `gateway/linter/iglint-<ver>.sha256`, a copy of the release's
  `SHA256SUMS`. A mismatch fails the build.
- To move to a new iglint release: set `iglint` in `gradle/libs.versions.toml`, replace the
  `.sha256` file with the new release's `SHA256SUMS`, run the tests (the `BundledLinterTest` and
  the LintDemo table in `tests/ci/test_lint_api_contract.py` pin the linter's answers), and add a
  `### Changed` changelog entry.
- At gateway startup the archive for the gateway's platform is extracted into the module's
  transient folder (`data/var/dev.bwdesigngroup.lint.IgnitionLint/bin/<ver>/<platform>/`). The
  system property `ignition-lint.binary` points the gateway at another iglint executable.

## Docker development

Gateway: `https://ignition-lint.localtest.me` (admin / password). Prerequisite: the shared Traefik
stack is running and the external `proxy` network exists.

```bash
cd docker
docker compose up -d                          # signed build/Ignition-Lint.modl
docker compose -f docker-compose.yaml -f docker-compose.unsigned.yaml up -d   # unsigned build instead
docker compose restart gateway                # after each ./gradlew build
```

- `examples/projects` is mounted as the gateway's whole `data/projects`, so `LintDemo` is live and
  Designer saves land in the repository. LintDemo is synthetic: every resource in it exists to
  produce a known finding. Keep client projects out of this repository, including as examples
  and test fixtures.
- After a change under `designer/` or `common/`, relaunch the Designer as well: an open Designer
  reconnects to the restarted gateway but keeps the Designer code it launched with.
- `docker/backups/gateway.gwbk` is a freshly commissioned 8.3.9 gateway (no projects) plus the
  "Ignition Lint CI" security level in the gateway's read permissions and the `ci` API token
  (`tests/ci/conftest.py` holds its value). Only the CI overlay restores it.

## Testing

- **JUnit** (`./gradlew test`): `common` (paths, text positions, node paths, JSON strings),
  `gateway` (linter output parsing, archive extraction, fix edits, `LintService` with a fake
  linter, and `BundledLinterTest`, which runs the real bundled binary on LintDemo when the
  platform has one) and `designer` (`LintClient`, `Fixer`, placement of findings in edited text,
  Problems rows, rule docs).
- **Contract tests** (`tests/ci/`): run against the CI overlay, as `integration-test.yaml` does:

  ```bash
  ./gradlew build -PsignModule=true ...         # the CI overlay mounts build/Ignition-Lint.modl
  cd docker
  rm -rf projects-runtime && mkdir projects-runtime && cp -r ../examples/projects/. projects-runtime/
  chmod -R 0777 projects-runtime
  docker compose -f docker-compose.yaml -f docker-compose.ci-83.yaml up -d --wait && cd ..
  pip install -r tests/ci/requirements.txt
  pytest tests/ci -v
  ```

  The overlay publishes port 8088 and replaces the dev stack's container (same compose project).
  `IGNITION_LINT_TOKEN` and `GATEWAY_URL` point the tests at another gateway.
- Designer behaviour is verified on a real Designer with the designer harness
  (`bw-design-group/ignition.tools.designer-harness`) against the dev stack. Local proof goes in
  `.testing/` (gitignored).

## Architecture

One modl (`dev.bwdesigngroup.lint.IgnitionLint`, `Ignition-Lint.modl`), scopes G and D, free and
Maker-compatible. Perspective is an optional dependency of the Designer scope.

- `common/` (GD): `ResourceFile` (project and data paths of a resource file), `TextIndex` (the
  linter's 1-based code-point positions to Java offsets), `ViewNodePath` (the linter's view node
  paths: `root/Button`, `.props.text@binding`, `@events.component.onActionPerformed`, ...),
  `JsonStrings`, the wire model (`Finding`, `ProjectFindings`, `LintRequest`, `FixRequest`, ...)
  and `IgnitionLintRpc` (v83).
- `gateway/` (G): `IgnitionLintGatewayHook` (v83) installs the linter, registers the RPC and the
  routes, and listens to project changes. `LintService` owns the work: whole-project checks
  cached by revision (`check --output-format json` on `projects/<name>`), re-checks after a save
  for projects a Designer asked about in the last 15 minutes (pushes `findings-changed` to
  Designers), lint of unsaved text through `--stdin-filename`, one fix (the finding's own edits)
  or all safe fixes (`--fix`), and rule docs (`iglint rule <code>`). `linter/` holds the process
  runner, installer, archive extractor and output parser. `web/LintRoutes` (v83) serves
  `/data/ignition-lint/status` and `/projects/:project/findings` (read permission).
- `designer/` (D): `LintClient` keeps the saved findings plus overlays for unsaved resources and
  tells listeners on the EDT. `DesignerSync` sends unsaved resource text after a pause;
  `ScriptEditors` and `DialogScripts` put findings into RSyntaxTextArea editors through
  `LintParser`, placed by `Placement` (text shift, or line alignment for dialogs whose text
  differs from the stored text). `ui/` is the Problems panel (`ProblemsFrame`, `ProblemsList`,
  `ProblemRows`) and the status bar indicator; `browser/BrowserBadges` badges the Project Browser;
  `nav/Navigator` and `perspective/PerspectiveSupport` (loaded only when Perspective is present)
  go to a finding; `Fixer` applies fixes and suppressions.

### UI rules

The feature lives where the code is: the editors, the Project Browser, the status bar and one
docked Problems panel (View > Panels). No new menus, workspaces or toolbars. New UI earns its
place by replacing a step the user takes today; strings live in `designer.properties`; icons are
the Designer's own vector icons.

## Changelog discipline

This module ships a `CHANGELOG.md` at the repo root using the
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) 1.1.0 format with
SemVer. The reusable release workflow at
`bw-design-group/workflows/.github/workflows/release-ignition-module-multi-target.yaml`
auto-promotes the `## [Unreleased]` section to `## [X.Y.Z] - YYYY-MM-DD`
on every `v*.*.*` tag push and uses that section's content as the GitHub
Release body. The promotion either commits back to the default branch
with `[skip ci]` or opens a PR if branch protection blocks direct push.

**The contributor rule (humans and AI agents alike):** when you make a
user-facing change in this module, add a bullet to the
`## [Unreleased]` section of `CHANGELOG.md` in the **same PR** as the
code change. Pick exactly one of:

- `### Added` — new features, capabilities, scripting functions, gateway
  endpoints, components
- `### Changed` — behavior tweaks, refactors that affect users,
  dependency bumps with user impact
- `### Deprecated` — features marked for removal in a future release
- `### Removed` — features deleted in this release
- `### Fixed` — bug fixes
- `### Security` — vulnerability patches

Style rules:

- Entries are one short sentence in past tense. "Added X for Y." not
  "this PR adds X for Y."
- Don't reference the PR number, the issue, or the author — those live
  in the commit/PR metadata, not the changelog.
- Don't touch already-versioned sections (anything below `[Unreleased]`).
  They're immutable history.
- Skip entries for pure refactors, code formatting, test-only changes,
  and CI/build internals — if a user wouldn't notice it on a gateway,
  it doesn't belong in the changelog.
- **Never** manually rename `[Unreleased]` to a version number. The
  release workflow owns that promotion.

If `CHANGELOG.md` is missing or `[Unreleased]` is empty at tag time, the
workflow falls back to `--generate-notes` (the auto-generated commit
list) — so failing to update the changelog produces noisier release
notes, not a broken release.
