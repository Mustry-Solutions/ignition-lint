#!/usr/bin/env bash
#
# Prints README.md for the release archives: the centered HTML header (logo,
# badges, links, demo image) becomes a Markdown title and the one-line
# description, because the archives hold no images and the HTML reads badly
# in a terminal or a text editor.
#
# Usage: plain-readme.sh README.md > dist/<archive>/README.md

set -euo pipefail

out=$(awk '
  /^<div align="center">$/ { header = 1; print "# ignition-lint"; print ""; next }
  header && /^<\/div>$/    { header = 0; skip_blank = 1; next }
  header && /^<p>[^<]/     { line = $0; gsub(/<\/?p>/, "", line); print line; print ""; next }
  header                   { next }
  skip_blank && /^$/       { skip_blank = 0; next }
                           { skip_blank = 0; print }
' "$1")

# Fails the release if the header changes shape and HTML would slip through.
if grep -nE '^<|<(div|picture|img|p)[ >]' <<<"$out" >&2; then
  echo "plain-readme.sh: HTML left in the archive README (see above); update the script" >&2
  exit 1
fi

printf '%s\n' "$out"
