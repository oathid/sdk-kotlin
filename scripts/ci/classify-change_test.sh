#!/bin/sh
# Tests of scripts/ci/classify-change.sh. Each case runs in a new
# temporary git repository. The script exits with 1 if a case fails.
set -eu

script=$(cd "$(dirname "$0")" && pwd)/classify-change.sh
failures=0
cases=0

setup() {
  repo=$(mktemp -d)
  cd "$repo"
  git init -q -b main
  git config user.name test
  git config user.email test@example.com
  mkdir -p docs/how-to packages/flow/src
  echo "# Readme" >README.md
  echo "export {};" >packages/flow/src/index.ts
  git add -A
  git commit -q -m "chore: start"
  base=$(git rev-parse HEAD)
}

change() {
  for file in "$@"; do
    mkdir -p "$(dirname "$file")"
    echo "change" >>"$file"
  done
  git add -A
  git commit -q -m "change"
}

expect() {
  cases=$((cases + 1))
  got=$("$script" "$1" "$2" "$3")
  if [ "$got" != "$4" ]; then
    echo "FAIL: $5: expected $4, got $got"
    failures=$((failures + 1))
  fi
}

setup
change README.md docs/how-to/verify.md CHANGELOG.md test/e2e/README.md
expect pull_request "$base" HEAD "code=false" "Markdown files and docs/ only"

setup
change README.md packages/flow/src/index.ts
expect pull_request "$base" HEAD "code=true" "a Markdown file and a source file"

setup
change .github/workflows/ci.yml
expect push "$base" HEAD "code=true" "a workflow file"

setup
change docs/diagram.svg
expect push "$base" HEAD "code=false" "a file in docs/ that is not Markdown"

setup
change "packages/flow/src/notes.md.ts"
expect push "$base" HEAD "code=true" "a file that only contains .md in its name"

setup
change README.md
expect workflow_dispatch "$base" HEAD "code=true" "a manual run"

setup
change README.md
expect push "" HEAD "code=true" "an empty base"
expect push 0000000000000000000000000000000000000000 HEAD "code=true" "an all-zero base"
expect push 1234567890abcdef1234567890abcdef12345678 HEAD "code=true" "a base that git does not know"

setup
expect push "$base" HEAD "code=true" "no changed files"

setup
git switch -q -c feature
change docs/guide.md
feature=$(git rev-parse HEAD)
git switch -q main
change packages/flow/src/index.ts
main=$(git rev-parse HEAD)
expect pull_request "$main" "$feature" "code=false" "a pull request that does not contain a later code commit of main"

# A push to main compares with the last release tag. A run with no release (for
# example, main moved before the release) must not hide a code commit from the
# next push of docs.
setup
git tag v0.1.0
change packages/flow/src/index.ts
unreleased=$(git rev-parse HEAD)
change docs/guide.md
expect push "$unreleased" HEAD "code=true" "a push of docs after a code commit with no release"

setup
git tag v0.1.0
change README.md
docs=$(git rev-parse HEAD)
change docs/guide.md
expect push "$docs" HEAD "code=false" "a push of docs with only docs since the last release"

setup
git tag v0.1.0
change packages/flow/src/index.ts
code=$(git rev-parse HEAD)
change CHANGELOG.md
git tag v0.2.0
expect push "$code" HEAD "code=false" "the changelog commit of a release, which has the tag"

setup
git tag v0.1.0
change packages/flow/src/index.ts
main=$(git rev-parse HEAD)
git switch -q -c feature
change docs/guide.md
expect pull_request "$main" HEAD "code=false" "a pull request keeps the merge-base rule, not the tag"

if [ "$failures" -gt 0 ]; then
  echo "$failures of $cases cases failed."
  exit 1
fi
echo "All $cases cases passed."
