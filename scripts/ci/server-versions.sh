#!/bin/sh
# CI: the server release of the end-to-end tests. Before release 1.0, the SDK
# supports only the current server release: the latest release tag of
# oathid/oathid. Writes a JSON array with one item for the matrix, for example
# ["0.33.12"], in the format of $GITHUB_OUTPUT: servers=[...].
#
#   scripts/ci/server-versions.sh
#
# The tag comes from oathid/oathid with git ls-remote. The repository is public.
set -eu
version=$(git ls-remote --tags --refs https://github.com/oathid/oathid 'v*' |
  sed -n 's#.*refs/tags/v\([0-9][0-9]*\.[0-9][0-9]*\.[0-9][0-9]*\)$#\1#p' |
  sort -t. -k1,1n -k2,2n -k3,3n | tail -n 1)
[ -n "$version" ] || { echo "server-versions.sh: no release tag in oathid/oathid" >&2; exit 1; }
echo "servers=[\"$version\"]"
