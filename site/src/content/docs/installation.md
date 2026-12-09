---
title: Installation
description: Install ignition-lint as a prebuilt binary, with Cargo, as a VS Code extension, or from PyPI.
---

ignition-lint is a single executable with no runtime dependencies. Pick whichever channel suits your team; they all install the same binary.

## Prebuilt binaries

Every [GitHub release](https://github.com/Mustry-Solutions/ignition-lint/releases) carries one archive per platform, and `SHA256SUMS` with their checksums. Each archive holds a directory of the same name with the binary, the README and the licenses:

| Platform | Archive |
|---|---|
| Linux x86_64 | `ignition-lint-linux-x64.tar.gz` |
| Linux ARM (aarch64) | `ignition-lint-linux-arm64.tar.gz` |
| macOS, Intel and Apple silicon | `ignition-lint-macos.tar.gz` |
| Windows x86_64 | `ignition-lint-windows-x64.zip` |

The names carry no version: `https://github.com/Mustry-Solutions/ignition-lint/releases/latest/download/ignition-lint-linux-x64.tar.gz` is always the latest release, and `releases/download/v0.1.0/...` a pinned one.

The Linux binaries are statically linked and run on any distribution; the Windows binary does not need the Visual C++ runtime. Unpack the archive and put `ignition-lint` (or `ignition-lint.exe`) on your `PATH`. For example, on Linux x86_64:

```sh
curl -sSfLO https://github.com/Mustry-Solutions/ignition-lint/releases/latest/download/ignition-lint-linux-x64.tar.gz
curl -sSfLO https://github.com/Mustry-Solutions/ignition-lint/releases/download/v0.1.0/SHA256SUMS
sha256sum -c --ignore-missing SHA256SUMS
tar -xzf ignition-lint-linux-x64.tar.gz
sudo install ignition-lint-linux-x64/ignition-lint /usr/local/bin/
```

On macOS, use `shasum -a 256 -c --ignore-missing` instead of `sha256sum -c --ignore-missing`. A binary downloaded with a browser is quarantined by Gatekeeper; `xattr -d com.apple.quarantine ignition-lint` lets it run.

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

The same extension is attached to every GitHub release as `ignition-lint-vscode.vsix`, for machines without Marketplace access: `code --install-extension ignition-lint-vscode.vsix`.

See [Editors](/guides/editors/) for its settings.

## Python package (pip, uv, pipx)

The [`ignition-lint` package on PyPI](https://pypi.org/project/ignition-lint/) is a wheel that contains only the binary (no Python code), so it fits into an existing Python tool chain or CI image:

```sh
pip install ignition-lint
# or, as an isolated tool:
uv tool install ignition-lint
pipx install ignition-lint
```

The package requires Python 3.8 or newer to install. Wheels are built for Linux (x86_64 and aarch64, glibc and musl), macOS (x86_64 and Apple silicon) and Windows (x86_64). On other platforms pip falls back to the source distribution, which needs a Rust toolchain to build.

Pin a version with `pip install ignition-lint==0.1.0`.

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
