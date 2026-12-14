#!/bin/sh
# CI: classify the files of a push or a pull request as "docs only" or "code".
#
#   scripts/ci/classify-change.sh <event> <base> <head>
#
# The script writes "code=true" or "code=false" to standard output, in the
# format of $GITHUB_OUTPUT. A change is docs only when each changed file is a
# Markdown file (*.md) or a file in docs/. Then CI skips the jobs build, e2e
# and load. In all other cases the result is "code=true":
#
# - the event is workflow_dispatch, or the base is empty or all zeros
# - git does not know the base (for example after a force push)
# - the change has no files.
#
# The script compares the merge base of <base> and <head> with <head>. Thus a
# pull request does not see the commits of main that it does not contain.
set -eu
event=${1:?usage: classify-change.sh <event> <base> <head>}
base=${2:-}
head=${3:?usage: classify-change.sh <event> <base> <head>}

code() {
  echo "code=$1"
  exit 0
}

[ "$event" = workflow_dispatch ] && code true
case "$base" in
  "" | 0000000000000000000000000000000000000000) code true ;;
esac
git cat-file -e "$base^{commit}" 2>/dev/null || code true
git cat-file -e "$head^{commit}" 2>/dev/null || code true

files=$(git diff --name-only "$base...$head")
[ -n "$files" ] || code true

# A file that is not Markdown and not in docs/ makes the change "code".
other=$(printf '%s\n' "$files" | grep -v -E '(\.md$|^docs/)' || true)
[ -n "$other" ] && code true
code false
