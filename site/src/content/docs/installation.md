---
title: Installation
description: Install ignition-lint as a prebuilt binary, with Cargo, as a VS Code extension, or from PyPI.
---

ignition-lint is a single executable with no runtime dependencies.

## Prebuilt binaries

[GitHub releases under the new name](https://github.com/Mustry-Solutions/ignition-lint/releases) carry one archive per platform, and `SHA256SUMS` with their checksums. Each archive holds a directory of the same name with the binary, the README and the licenses:

| Platform | Archive |
|---|---|
| Linux x86_64 | `ignition-lint-linux-x64.tar.gz` |
| Linux ARM (aarch64) | `ignition-lint-linux-arm64.tar.gz` |
| macOS, Intel and Apple silicon | `ignition-lint-macos.tar.gz` |
| Windows x86_64 | `ignition-lint-windows-x64.zip` |

Choose a release tag that provides the renamed archives and use that tag for both the archive and its checksums.

The Linux binaries are statically linked and run on any distribution; the Windows binary does not need the Visual C++ runtime. Unpack the archive and put `ignition-lint` (or `ignition-lint.exe`) on your `PATH`. For example, on Linux x86_64:

```sh
release=vX.Y.Z
url="https://github.com/Mustry-Solutions/ignition-lint/releases/download/$release"
curl -sSfLO "$url/ignition-lint-linux-x64.tar.gz"
curl -sSfLO "$url/SHA256SUMS"
sha256sum -c --ignore-missing SHA256SUMS
tar -xzf ignition-lint-linux-x64.tar.gz
sudo install ignition-lint-linux-x64/ignition-lint /usr/local/bin/
```

On macOS, use `shasum -a 256 -c --ignore-missing` instead of `sha256sum -c --ignore-missing`. A binary downloaded with a browser is quarantined by Gatekeeper; `xattr -d com.apple.quarantine ignition-lint` lets it run.

From the release after 0.2.0 on, the Windows binary carries an Authenticode signature of Mustry Solutions BV, and every file attached to a release, as well as the PyPI wheels, has a build provenance attestation from GitHub, which proves that the release workflow of this repository built it. Check a download with the [GitHub CLI](https://cli.github.com/):

```sh
gh attestation verify ignition-lint-linux-x64.tar.gz --repo Mustry-Solutions/ignition-lint
```

The macOS binary is not signed.

## Cargo

With Rust 1.90 or newer:

```sh
cargo install --locked --git https://github.com/Mustry-Solutions/ignition-lint ignition-lint
```

Cargo builds the latest commit of the `main` branch. Use `--tag` to select a release that contains the renamed crate.

## VS Code extension

Install [ignition-lint](https://marketplace.visualstudio.com/items?itemName=mustry-solutions.ignition-lint) from the Visual Studio Marketplace, or from the command line. It contains the `ignition-lint` binary for every platform above and uses the one for your machine:

```sh
code --install-extension mustry-solutions.ignition-lint
```

Releases under the new name also provide the extension as `ignition-lint-vscode.vsix`, for machines without Marketplace access: `code --install-extension ignition-lint-vscode.vsix`.

See [Editors](/guides/editors/) for its settings.

## Python package (pip, uv, pipx)

Once Mustry publishes `ignition-lint` to PyPI, the wheel will let you install the binary in a Python environment:

```sh
pip install ignition-lint
# or, as an isolated tool:
uv tool install ignition-lint
pipx install ignition-lint
```

The package requires Python 3.8 or newer to install. Wheels are built for Linux (x86_64 and aarch64, glibc and musl), macOS (x86_64 and Apple silicon) and Windows (x86_64). On other platforms pip falls back to the source distribution, which needs a Rust toolchain to build.

Pin a published version with `pip install ignition-lint==X.Y.Z`.

## From source

With a Rust toolchain (the version pinned in `rust-toolchain.toml` is installed automatically by rustup), from a clone of the repository:

```sh
cargo install --locked --path crates/ignition_lint
```

or build without installing:

```sh
cargo build --release -p ignition-lint
./target/release/ignition-lint --version
```

To build the VS Code extension from source, see `editors/vscode` in the repository (Node.js 20 or newer).

## Check the installation

```sh
ignition-lint --version
```

prints the version, the commit and its date, for example `ignition-lint 0.1.0 (5e63b9081 2026-10-24)`.

## Next step

Run it on a small example project in [Getting started](/getting-started/).
