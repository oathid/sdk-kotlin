#!/bin/sh
# Tests of scripts/release/pgp.sh. The tests make two throwaway keys in a
# temporary GnuPG home: "release" (the expected key) and "other". The script
# exits with 1 if a case fails. The variable PGP_SCRIPT gives a different script
# to test, for example a changed copy that must make a case fail.
set -eu

script=${PGP_SCRIPT:-$(cd "$(dirname "$0")" && pwd)/pgp.sh}
work=$(mktemp -d)
chmod 700 "$work"
trap 'gpgconf --homedir "$work/gnupg" --kill all > /dev/null 2>&1 || true; rm -rf "$work"' EXIT
mkdir -m 700 "$work/gnupg"
failures=0
cases=0

gpg_test() {
  gpg --homedir "$work/gnupg" --batch --quiet --pinentry-mode loopback "$@" 2> /dev/null
}

# make_key NAME PASSWORD: a sign-only Ed25519 key, exported to NAME.pub and NAME.sec.
# It writes the fingerprint.
make_key() {
  gpg_test --passphrase "$2" --quick-generate-key "$1 <$1@example.com>" ed25519 sign never > /dev/null
  fpr=$(gpg --homedir "$work/gnupg" --batch --with-colons --list-keys "$1@example.com" 2> /dev/null | awk -F: '$1 == "fpr" { print $10; exit }')
  gpg_test --armor --export "$fpr" > "$work/$1.pub"
  gpg_test --passphrase "$2" --armor --export-secret-keys "$fpr" > "$work/$1.sec"
  echo "$fpr"
}

release_fpr=$(make_key release release-password)
other_fpr=$(make_key other other-password)

# expect pass|fail NAME COMMAND...
expect() {
  want=$1
  name=$2
  shift 2
  cases=$((cases + 1))
  if "$@" > "$work/out" 2>&1; then got=pass; else got=fail; fi
  if [ "$got" = "$want" ]; then
    echo "ok: $name"
  else
    echo "FAILED: $name (expected $want, got $got)"
    sed 's/^/  /' "$work/out"
    failures=$((failures + 1))
  fi
}

run_key() {
  SIGNING_KEY=$(cat "$work/$1.sec") SIGNING_PASSWORD=$2 PGP_PUBLIC_KEY=$work/release.pub "$script" key
}

expect pass "key: the expected key and its password" run_key release release-password
expect fail "key: an incorrect password" run_key release not-the-password
expect fail "key: a different key" run_key other other-password
expect fail "key: an empty password" run_key release ""
expect fail "key: text that is not a key" env SIGNING_KEY=not-a-key SIGNING_PASSWORD=x PGP_PUBLIC_KEY="$work/release.pub" "$script" key

# The files of a release, signed with the key $1.
files() {
  rm -rf "$work/files"
  mkdir "$work/files"
  echo jar > "$work/files/oathid-core-0.1.0.jar"
  echo pom > "$work/files/oathid-core-0.1.0.pom"
  for f in "$work/files/oathid-core-0.1.0.jar" "$work/files/oathid-core-0.1.0.pom"; do
    gpg_test --passphrase "$2" --local-user "$1" --armor --detach-sign --output "$f.asc" "$f"
  done
}

run_verify() {
  PGP_PUBLIC_KEY=$work/release.pub "$script" verify "$work/files"
}

files "$release_fpr" release-password
expect pass "verify: each file has a signature of the expected key" run_verify
echo changed > "$work/files/oathid-core-0.1.0.jar"
expect fail "verify: a changed file" run_verify
files "$release_fpr" release-password
rm "$work/files/oathid-core-0.1.0.pom.asc"
expect fail "verify: a file without a signature" run_verify
files "$other_fpr" other-password
expect fail "verify: signatures of a different key" run_verify
# The public key file has a second key: only the first key is the release key.
cat "$work/release.pub" "$work/other.pub" > "$work/two.pub"
expect fail "verify: signatures of the second key of the key file" env PGP_PUBLIC_KEY="$work/two.pub" "$script" verify "$work/files"
rm -rf "$work/files"
mkdir "$work/files"
expect fail "verify: an empty folder" run_verify

echo "pgp_test.sh: $cases cases, $failures failed."
[ "$failures" -eq 0 ]
