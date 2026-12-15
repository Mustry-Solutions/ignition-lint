#!/usr/bin/env bash
#
# Prints README.md for the release archives: the centered HTML header (logo,
# badges, links, demo image) becomes a Markdown title, the one-line
# description and a link to the documentation, because the archives hold no
# images and the HTML reads badly in a terminal or a text editor.
#
# Usage: plain-readme.sh README.md > dist/<archive>/README.md

set -euo pipefail

out=$(awk '
  /^<div align="center">$/      { header = seen = 1; print "# ignition-lint"; print ""; next }
  header && /^<\/div>$/         { header = 0; skip_blank = 1; next }
  header && /^<p>[^<].*<\/p>$/  {
    line = $0; gsub(/<\/?p>/, "", line); print line; print ""
    print "Documentation: <https://ignition-lint.mustrysolutions.com/>"; print ""
    desc = 1; next
  }
  header                        { next }
  skip_blank && /^$/            { skip_blank = 0; next }
                                { skip_blank = 0; print }
  # A header that never closes or loses its one-line description would
  # otherwise drop text without leaving HTML behind for the check below.
  END {
    if (header || (seen && !desc)) {
      print "plain-readme.sh: header not closed or description not found; update the script" > "/dev/stderr"
      exit 1
    }
  }
' "$1")

# Fails the release if the header changes shape and HTML would slip through.
# It errs on the loud side: a line that starts with `<` (an autolink, or HTML
# in a code block) also trips it; adjust the pattern then.
if grep -nE '^<|<(div|picture|img|p|a)[ >]' <<<"$out" >&2; then
  echo "plain-readme.sh: HTML left in the archive README (see above); update the script" >&2
  exit 1
fi

printf '%s\n' "$out"
