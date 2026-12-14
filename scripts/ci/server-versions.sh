#!/bin/sh
# CI: the server releases of the end-to-end tests (SDK plan, section 5.3): the current
# release and the release before it. Writes a JSON array for a matrix, for example
# ["0.10.0","0.9.2"], in the format of $GITHUB_OUTPUT: servers=[...].
#
#   scripts/ci/server-versions.sh
#
# The tags come from oathid/oathid with git ls-remote. The repository is public.
set -eu
versions=$(git ls-remote --tags --refs https://github.com/oathid/oathid 'v*' |
  sed -n 's#.*refs/tags/v\([0-9][0-9]*\.[0-9][0-9]*\.[0-9][0-9]*\)$#\1#p' |
  sort -t. -k1,1n -k2,2n -k3,3n | tail -n 2)
[ -n "$versions" ] || { echo "server-versions.sh: no release tag in oathid/oathid" >&2; exit 1; }
json=$(printf '%s\n' "$versions" | sort -t. -k1,1nr -k2,2nr -k3,3nr | sed 's/.*/"&"/' | paste -sd, -)
echo "servers=[$json]"
