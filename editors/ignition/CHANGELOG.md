# Changelog

All notable changes to the Ignition Lint module will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.4.0] - 2026-12-15

### Changed

- Bundled ignition-lint 0.4.0 in the 8.3 and 2027 release modules.
- Made the running gateway's Ignition version the default for saved projects and unsaved Designer edits.

## [0.3.0] - 2026-12-15

### Changed

- Changed release builds to bundle ignition-lint 0.3.0, whose Windows binary is signed with Mustry Solutions BV's code signing certificate.

## [0.2.0] - 2026-12-09

### Added

- Added a separate module for Ignition 2027 (`Ignition-Lint-2027-<version>.modl`).

### Changed

- Lowered the required Ignition version to 8.3.3.
- Changed the linter's name to ignition-lint (it was iglint). The Designer recognises both suppression markers and writes `# iglint: ignore[...]` for compatibility with older binary overrides. The files `ignition-lint.toml`, `.ignition-lint.toml` and `.ignition-lint-baseline.json` are watched alongside the former names.
- Changed the module id to `org.ignitionlint.IgnitionLint`; uninstall the 0.1.0-beta.1 module before installing this one.
- Changed release builds to bundle the ignition-lint binaries of the same release.

### Fixed

- Fixed unsaved edits, fixes and rule documentation waiting in the Designer for a whole-project check to finish, such as the one after each save.

## [0.1.0-beta.1] - 2026-10-30

### Added

- Added the gateway lint engine, which runs the bundled iglint 0.1.0 on Linux x64 and arm64, macOS and Windows x64 gateways and re-lints a project shortly after it is saved or its `iglint.toml` changes.
- Added a Problems panel to the Designer, grouped by rule category with severity toggles, a filter, current-resource and project scopes, go-to, fix and suppress actions.
- Added error and warning underlines, tooltips and error-strip marks to the project library and gateway event script editors, updated as you type, and to Perspective's script and expression dialogs.
- Added go-to for Perspective findings, which opens the view, selects the component and opens the binding, event, message handler or custom method editor.
- Added fixes from the editor's right-click menu and the Problems panel, applied as undoable edits, with fixes that may change behavior labeled as such.
- Added error and warning counts to the Designer status bar and badges to the Project Browser, with collapsed folders showing errors inside them.
- Added rule documentation from the bundled linter, shown from a finding's right-click menu.
- Added the `GET /data/ignition-lint/status` and `GET /data/ignition-lint/projects/:project/findings` routes for scripts and CI.
