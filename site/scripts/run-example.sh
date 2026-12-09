#!/usr/bin/env bash
# Replays the "Getting started" tutorial on a fresh copy of
# site/examples/quickstart and prints every command with its output, so the
# transcripts in src/content/docs/getting-started.md can be compared with the
# current binary after a change to the rules.
#
# usage: site/scripts/run-example.sh [IGNITION_LINT] [WORK_DIR]
#
# IGNITION_LINT defaults to `ignition-lint` on PATH. WORK_DIR (default
# ~/.cache/ignition-lint-docs-example) is replaced; it must lie outside the ignition-lint
# repository, whose test fixtures would otherwise join the workspace.
set -euo pipefail
ignition_lint="${1:-ignition-lint}"
work="${2:-$HOME/.cache/ignition-lint-docs-example}"
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

rm -rf "$work"
mkdir -p "$work"
cp -R "$here/../examples/quickstart/." "$work/"
cd "$work"
git init -q
git add -A
git -c user.name=docs -c user.email=docs@example.invalid commit -qm "example project"

run() {
  echo "\$ $*"
  "$@" || echo "(exit status $?)"
  echo
}

run "$ignition_lint" check --color never
run "$ignition_lint" check --statistics --color never
run "$ignition_lint" check --diff --color never
run "$ignition_lint" check --fix --color never --output-format concise
run "$ignition_lint" check --unsafe-fixes --diff --color never
run "$ignition_lint" check --select BIND,REF --color never --output-format concise
git checkout -q .
run "$ignition_lint" baseline --color never
run "$ignition_lint" check --color never
printf '\n\ndef area_label(area):\n\treturn "Area " + aera\n' >> projects/demo-hmi/ignition/script-python/plant/pumps/code.py
run "$ignition_lint" check --color never
sed -i.bak -e 's/log\.warn/logger.warn/' -e 's/+ aera/+ area/' projects/demo-hmi/ignition/script-python/plant/pumps/code.py
rm -f projects/demo-hmi/ignition/script-python/plant/pumps/code.py.bak
run "$ignition_lint" check --prune-baseline --color never
