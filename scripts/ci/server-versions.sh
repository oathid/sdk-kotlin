#!/bin/sh
# CI: the server release of the end-to-end tests. Before release 1.0, the SDK
# supports only the current server release. The end-to-end tests use the server
# release of the synced contract: the line "tag:" of openapi/SOURCE. The pull
# request of the contract sync changes that line. Thus a new server release
# changes the server of the end-to-end tests only in that pull request.
# Writes a JSON array with one item for the matrix, for example ["0.33.12"], in
# the format of $GITHUB_OUTPUT: servers=[...].
#
#   scripts/ci/server-versions.sh
set -eu
root=$(cd "$(dirname "$0")/../.." && pwd)
source_file=$root/openapi/SOURCE
[ -f "$source_file" ] || { echo "server-versions.sh: openapi/SOURCE does not exist" >&2; exit 1; }
version=$(sed -n 's/^tag: v\([0-9][0-9]*\.[0-9][0-9]*\.[0-9][0-9]*\)$/\1/p' "$source_file")
case "$version" in
  "" | *"
"*)
    echo "server-versions.sh: openapi/SOURCE must have one line \"tag: v<x.y.z>\"" >&2
    exit 1
    ;;
esac
echo "servers=[\"$version\"]"
