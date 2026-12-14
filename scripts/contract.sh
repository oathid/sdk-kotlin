#!/bin/sh
# The copy of the API contract of oathid/oathid in openapi/ (SDK plan, section 5.1).
#
#   scripts/contract.sh latest
#       Writes the latest release tag of oathid/oathid, for example v0.9.2.
#   scripts/contract.sh sync [<tag>]
#       Copies api/openapi/ and api/vectors/ of the tag into openapi/ and
#       openapi/vectors/, and writes openapi/SOURCE. The default tag is the
#       latest release tag. A tag without api/vectors/ removes openapi/vectors/.
#   scripts/contract.sh check
#       Downloads the files of openapi/SOURCE again, and fails if a file of the
#       copy is different. Thus nobody changes the copy by hand.
#
# The script uses git and curl only. The repository oathid/oathid is public.
# Gradle runs it too: ./gradlew syncContract [-Ptag=<tag>] and
# ./gradlew checkContract.
set -eu

repo=oathid/oathid
url=https://github.com/$repo
raw=https://raw.githubusercontent.com/$repo
files="flow.yaml admin.yaml hooks.yaml events.yaml"
root=$(cd "$(dirname "$0")/.." && pwd)
dir=$root/openapi

die() {
  echo "contract.sh: $*" >&2
  exit 1
}

latest() {
  git ls-remote --tags --refs "$url" 'v*' |
    sed -n 's#.*refs/tags/v\([0-9][0-9]*\.[0-9][0-9]*\.[0-9][0-9]*\)$#\1#p' |
    sort -t. -k1,1n -k2,2n -k3,3n | tail -n 1 | sed 's/^/v/'
}

# The commit of a tag (the peeled object of an annotated tag).
commit_of() {
  sha=$(git ls-remote "$url" "refs/tags/$1^{}" | cut -f1)
  [ -n "$sha" ] || sha=$(git ls-remote "$url" "refs/tags/$1" | cut -f1)
  [ -n "$sha" ] || die "the tag $1 does not exist in $repo"
  echo "$sha"
}

fetch() {
  curl -fsSL --retry 3 -o "$2" "$raw/$1"
}

# The vector files of a commit: the names in api/vectors/index.json, or
# nothing if the commit has no vectors.
vector_files() {
  # A 404 tells that the commit has no vectors. Each other failure stops the script.
  code=$(curl -sSL --retry 3 -o "$2/index.json" -w '%{http_code}' "$raw/$1/api/vectors/index.json") ||
    die "cannot download api/vectors/index.json of $1"
  case "$code" in
    200)
      names=$(tr ',{' '\n\n' < "$2/index.json" | sed -n 's/.*"name": *"\([^"]*\.json\)".*/\1/p')
      echo "README.md index.json $names"
      ;;
    404) rm -f "$2/index.json" ;;
    *) die "api/vectors/index.json of $1 gave the HTTP status $code" ;;
  esac
}

# Downloads the contract of a commit into a folder.
download() {
  commit=$1
  out=$2
  mkdir -p "$out/vectors"
  for f in $files; do
    fetch "$commit/api/openapi/$f" "$out/$f" || die "cannot download api/openapi/$f of $commit"
  done
  vectors=$(vector_files "$commit" "$out/vectors")
  for f in $vectors; do
    [ "$f" = index.json ] && continue
    fetch "$commit/api/vectors/$f" "$out/vectors/$f" || die "cannot download api/vectors/$f of $commit"
  done
  [ -n "$vectors" ] || rmdir "$out/vectors"
  echo "$vectors"
}

case "${1:-}" in
  latest)
    latest
    ;;
  sync)
    tag=${2:-$(latest)}
    [ -n "$tag" ] || die "no release tag in $repo"
    commit=$(commit_of "$tag")
    tmp=$(mktemp -d)
    trap 'rm -rf "$tmp"' EXIT
    vectors=$(download "$commit" "$tmp")
    rm -rf "$dir"
    mkdir -p "$dir"
    for f in $files; do cp "$tmp/$f" "$dir/$f"; done
    if [ -n "$vectors" ]; then cp -R "$tmp/vectors" "$dir/vectors"; fi
    {
      echo "# The source of the copy of the contract in this folder. Do not change it by hand:"
      echo "# run \"scripts/contract.sh sync\" or \"./gradlew syncContract\"."
      echo "repository: $repo"
      echo "tag: $tag"
      echo "commit: $commit"
      echo "path: api/openapi"
      echo "files: $(echo $files | sed 's/ /, /g')"
      if [ -n "$vectors" ]; then
        echo "vectors: api/vectors"
      fi
    } > "$dir/SOURCE"
    echo "contract.sh: copied the contract of $repo $tag ($commit)."
    ;;
  check)
    [ -f "$dir/SOURCE" ] || die "openapi/SOURCE does not exist. Run scripts/contract.sh sync."
    commit=$(sed -n 's/^commit: //p' "$dir/SOURCE")
    [ -n "$commit" ] || die "openapi/SOURCE has no commit"
    tmp=$(mktemp -d)
    trap 'rm -rf "$tmp"' EXIT
    download "$commit" "$tmp" > /dev/null
    status=0
    for f in $files; do
      cmp -s "$tmp/$f" "$dir/$f" || { echo "contract.sh: openapi/$f is not the file of $commit" >&2; status=1; }
    done
    if [ -d "$tmp/vectors" ] || [ -d "$dir/vectors" ]; then
      if ! diff -r "$tmp/vectors" "$dir/vectors" > /dev/null 2>&1; then
        echo "contract.sh: openapi/vectors/ is not the copy of api/vectors/ of $commit" >&2
        status=1
      fi
    fi
    [ "$status" -eq 0 ] && echo "contract.sh: the copy agrees with $repo $commit."
    exit "$status"
    ;;
  *)
    die "usage: contract.sh latest | sync [<tag>] | check"
    ;;
esac
