#!/bin/sh
# CI: the code of the quickstart in README.md must be the code of the project
# test/quickstart/, which CI builds (issue #7). A line
#
#   <!-- quickstart: src/main/kotlin/com/example/quickstart/App.kt -->
#
# before a fenced code block names the file of that block.
#
#   scripts/ci/quickstart-check.sh
set -eu
root=$(cd "$(dirname "$0")/../.." && pwd)
readme=$root/README.md
dir=$root/test/quickstart
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

awk -v out="$tmp" '
  /^<!-- quickstart: .* -->$/ { name = $3; gsub("/", "__", name); next }
  name != "" && /^```/ && !inside { inside = 1; next }
  inside && /^```/ { inside = 0; name = ""; next }
  inside { print > (out "/" name) }
' "$readme"

count=0
status=0
for block in "$tmp"/*; do
  [ -e "$block" ] || break
  file=$(basename "$block" | sed 's#__#/#g')
  count=$((count + 1))
  if ! cmp -s "$block" "$dir/$file"; then
    echo "quickstart-check.sh: the block of $file in README.md is not test/quickstart/$file" >&2
    diff -u "$dir/$file" "$block" >&2 || true
    status=1
  fi
done
if [ "$count" -eq 0 ]; then
  echo "quickstart-check.sh: README.md has no quickstart blocks" >&2
  exit 1
fi
[ "$status" -eq 0 ] && echo "quickstart-check.sh: the $count blocks of README.md agree with test/quickstart/."
exit "$status"
