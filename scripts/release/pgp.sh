#!/bin/sh
# PGP checks of a release. Maven Central needs a PGP signature of each file, and
# deploy/release-signing-key.asc is the public key of these signatures.
#
#   pgp.sh key
#       Before the tag. Reads the secret key from SIGNING_KEY (ASCII armor) and its
#       password from SIGNING_PASSWORD. The secret key must be the key of
#       deploy/release-signing-key.asc, and the password must unlock it: the script
#       signs a test text and examines the signature.
#   pgp.sh verify DIR
#       After the build. Each file in DIR (not *.asc) must have FILE.asc, a valid
#       signature of the key of deploy/release-signing-key.asc.
#
# PGP_PUBLIC_KEY changes the public key file (for the tests of this script).
# Each GnuPG home is a new empty folder, and the script removes it at the end.
set -eu
root=$(cd "$(dirname "$0")/../.." && pwd)
public_key=${PGP_PUBLIC_KEY:-$root/deploy/release-signing-key.asc}

die() {
  echo "pgp.sh: $*" >&2
  exit 1
}

home=$(mktemp -d)
chmod 700 "$home"
trap 'gpgconf --homedir "$home" --kill all > /dev/null 2>&1 || true; rm -rf "$home"' EXIT
export GNUPGHOME="$home"

[ -f "$public_key" ] || die "$public_key does not exist"
expected=$(gpg --batch --show-keys --with-colons "$public_key" 2> /dev/null | awk -F: '$1 == "fpr" { print $10; exit }')
[ -n "$expected" ] || die "$public_key has no public key"
gpg --batch --quiet --import "$public_key" 2> /dev/null

# valid SIGNATURE FILE: a valid signature of the expected key. The last field of
# VALIDSIG is the fingerprint of the primary key.
valid() {
  gpg --batch --status-fd 1 --verify "$1" "$2" 2> /dev/null | grep -q "^\[GNUPG:\] VALIDSIG .* $expected\$"
}

case "${1:-}" in
  key)
    [ -n "${SIGNING_KEY:-}" ] || die "SIGNING_KEY is empty"
    [ -n "${SIGNING_PASSWORD:-}" ] || die "SIGNING_PASSWORD is empty"
    printf '%s\n' "$SIGNING_KEY" > "$home/secret.asc"
    actual=$(gpg --batch --show-keys --with-colons "$home/secret.asc" 2> /dev/null | awk -F: '$1 == "fpr" { print $10; exit }')
    [ -n "$actual" ] || die "SIGNING_KEY is not an ASCII-armored PGP key"
    [ "$actual" = "$expected" ] ||
      die "SIGNING_KEY has the key $actual, but deploy/release-signing-key.asc has the key $expected"
    printf '%s' "$SIGNING_PASSWORD" | gpg --batch --quiet --pinentry-mode loopback --passphrase-fd 0 \
      --import "$home/secret.asc" 2> /dev/null || die "gpg cannot import SIGNING_KEY"
    rm -f "$home/secret.asc"
    echo "OathID release signing test" > "$home/test.txt"
    printf '%s' "$SIGNING_PASSWORD" | gpg --batch --quiet --pinentry-mode loopback --passphrase-fd 0 \
      --local-user "$expected" --armor --detach-sign --output "$home/test.txt.asc" "$home/test.txt" 2> /dev/null ||
      die "SIGNING_PASSWORD does not unlock SIGNING_KEY, or the key cannot sign"
    valid "$home/test.txt.asc" "$home/test.txt" || die "the test signature is not a valid signature of $expected"
    echo "pgp.sh: SIGNING_KEY is the key $expected, and it signs."
    ;;
  verify)
    dir=${2:-}
    [ -d "$dir" ] || die "usage: pgp.sh verify DIR"
    count=0
    for file in "$dir"/*; do
      case "$file" in *.asc) continue ;; esac
      [ -f "$file.asc" ] || die "$(basename "$file") has no signature $(basename "$file").asc"
      valid "$file.asc" "$file" || die "$(basename "$file").asc is not a valid signature of $expected"
      count=$((count + 1))
    done
    [ "$count" -gt 0 ] || die "$dir has no files"
    echo "pgp.sh: $count files have a valid signature of $expected."
    ;;
  *)
    die "usage: pgp.sh key | verify DIR"
    ;;
esac
