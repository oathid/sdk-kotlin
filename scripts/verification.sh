#!/bin/sh
# Gradle dependency verification (https://docs.gradle.org/current/userguide/dependency_verification.html).
# gradle/verification-metadata.xml has the SHA-256 checksum of each artifact and
# metadata file of the build, and the PGP keys of the signed artifacts
# (gradle/verification-keyring.keys). Thus an artifact with different bytes stops
# the build, also when a mirror served it. test/quickstart/ has its own file.
#
#   scripts/verification.sh update
#       Writes the two files again from the dependencies of the tasks that CI runs.
#       Run it after each change of a dependency or a plugin, and commit the result.
#       A new task of CI that resolves artifacts of its own (for example the
#       instrumented tests or the publication) must also run here.
#       It uses the network and an empty Gradle home: it downloads all artifacts and
#       signatures again, and the keys that are not in the keyring (approximately
#       10 minutes). A second run with the Gradle home of the developer follows.
#   scripts/verification.sh test
#       Proves that the verification is on: it changes one checksum, and the build
#       must stop with "Dependency verification failed". Then it puts the file back.
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
version=0.0.0-verification

# Gradle writes the checksum of the files of this computer only. aapt2 has one
# jar for each operating system: add the jar that is missing.
add_aapt2_variants() {
  file=$1
  for v in $(sed -n 's/.*<component group="com.android.tools.build" name="aapt2" version="\([^"]*\)".*/\1/p' "$file"); do
    for os in linux osx; do
      name="aapt2-$v-$os.jar"
      grep -q "artifact name=\"$name\"" "$file" && continue
      tmp=$(mktemp)
      curl -fsSL --retry 3 -o "$tmp" "https://dl.google.com/dl/android/maven2/com/android/tools/build/aapt2/$v/$name"
      sum=$( (sha256sum "$tmp" 2>/dev/null || shasum -a 256 "$tmp") | cut -d' ' -f1)
      rm -f "$tmp"
      awk -v v="$v" -v name="$name" -v sum="$sum" '
        { print }
        $0 ~ "<component group=\"com.android.tools.build\" name=\"aapt2\" version=\"" v "\"" {
          print "         <artifact name=\"" name "\">"
          print "            <sha256 value=\"" sum "\" origin=\"scripts/verification.sh: the jar of a different operating system\"/>"
          print "         </artifact>"
        }
      ' "$file" > "$file.tmp" && mv "$file.tmp" "$file"
      echo "verification.sh: added $name"
    done
  done
}

# Write the entries of the tasks of CI with the Gradle home $GRADLE_USER_HOME.
write_metadata() {
  # shellcheck disable=SC2086 # $tasks is a list of task names.
  ./gradlew --write-verification-metadata pgp,sha256 --export-keys $tasks "-Poathid.version=$version"
  # The instrumented tests resolve the Unified Test Platform of the Android Gradle
  # plugin. With no device, the task stops after the resolution, and Gradle writes
  # the file all the same.
  log=$(mktemp)
  if ! ANDROID_SERIAL=oathid-no-device ./gradlew --write-verification-metadata pgp,sha256 --export-keys \
    :sample:connectedDebugAndroidTest "-Poathid.version=$version" > "$log" 2>&1; then
    if ! grep -q "serial 'oathid-no-device' not found" "$log"; then
      cat "$log"
      rm -f "$log"
      echo "verification.sh: the instrumented tests failed, but not because no device is connected" >&2
      exit 1
    fi
  fi
  rm -f "$log"
}

# Stop the Gradle daemon of the empty Gradle home, then remove that home.
cleanup() {
  ./gradlew --stop > /dev/null 2>&1 || true
  rm -rf "$GRADLE_USER_HOME" 2> /dev/null || true
}

# Download the public key $1 and add it to the armored keyring $2.
fetch_key() {
  tmp=$(mktemp)
  for url in "https://keyserver.ubuntu.com/pks/lookup?op=get&options=mr&search=0x$1" \
    "https://keys.openpgp.org/vks/v1/by-keyid/$1"; do
    if curl -fsS --retry 3 --max-time 60 -o "$tmp" "$url" && grep -q 'BEGIN PGP PUBLIC KEY BLOCK' "$tmp"; then
      cat "$tmp" >> "$2"
      rm -f "$tmp"
      echo "verification.sh: added the key $1 to $2"
      return 0
    fi
  done
  rm -f "$tmp"
  echo "verification.sh: no key server supplied the key $1" >&2
}

# CI reads the keys from the armored keyring of the repository, never from a key
# server. The binary keyring is not necessary.
finish() {
  dir=$1
  file=$dir/verification-metadata.xml
  awk '
    { print }
    /<verify-signatures>/ && !done {
      print "      <keyring-format>armored</keyring-format>"
      print "      <key-servers enabled=\"false\"/>"
      done = 1
    }
  ' "$file" > "$file.tmp" && mv "$file.tmp" "$file"
  rm -f "$dir/verification-keyring.gpg"
  add_aapt2_variants "$file"
}

case "${1:-}" in
  update)
    # An empty Gradle home, as on a new CI runner: Gradle then downloads and lists each
    # file that CI uses. A cache of a different build can hide a file, for example the
    # Gradle module file of a BOM.
    home=${GRADLE_USER_HOME:-$HOME/.gradle}
    GRADLE_USER_HOME=$(mktemp -d)
    export GRADLE_USER_HOME
    trap cleanup EXIT
    # The keyring of the repository stays: Gradle reads the keys from it first and
    # downloads only new keys from a key server.
    rm -f gradle/verification-metadata.xml gradle/verification-keyring.gpg
    tasks="build licenseScan publishToMavenLocal :build-logic:test :e2e:testClasses :sample:assembleDebugAndroidTest"
    write_metadata
    # A second run with the Gradle home of the developer adds the files that a filled
    # cache reads: for a BOM, Gradle reads the POM from a cache and the module file
    # from a repository. The file must have the two forms.
    # A subshell: an assignment before a function call can stay after the call, and
    # cleanup must remove the empty Gradle home only.
    (GRADLE_USER_HOME=$home && export GRADLE_USER_HOME && write_metadata)
    finish gradle
    # The quickstart app uses the artifacts of the commit from the local Maven
    # repository: their bytes change with each commit, thus the group dev.oathid
    # is trusted there.
    q=test/quickstart/gradle
    mkdir -p "$q"
    rm -f "$q/verification-metadata.xml" "$q/verification-keyring.gpg"
    cat > "$q/verification-metadata.xml" <<'EOF'
<?xml version="1.0" encoding="UTF-8"?>
<verification-metadata xmlns="https://schema.gradle.org/dependency-verification" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="https://schema.gradle.org/dependency-verification https://schema.gradle.org/dependency-verification/dependency-verification-1.4.xsd">
   <configuration>
      <verify-metadata>true</verify-metadata>
      <verify-signatures>true</verify-signatures>
      <trusted-artifacts>
         <trust group="dev.oathid" reason="The artifacts of the commit, from the local Maven repository"/>
      </trusted-artifacts>
   </configuration>
</verification-metadata>
EOF
    ./gradlew -p test/quickstart --write-verification-metadata pgp,sha256 --export-keys \
      assembleDebug "-Poathid.version=$version"
    GRADLE_USER_HOME=$home ./gradlew -p test/quickstart --write-verification-metadata pgp,sha256 --export-keys \
      assembleDebug "-Poathid.version=$version"
    finish "$q"
    # A key that a key server did not supply in time becomes an ignored key, and the
    # file then has a checksum in place of the signature check. The script downloads
    # these keys into the keyring. The next run reads them from there.
    missing=0
    for dir in gradle "$q"; do
      for id in $(sed -n "s/.*<ignored-key id=\"\([0-9A-F]*\)\" reason=\"Key couldn't be downloaded.*/\1/p" "$dir/verification-metadata.xml"); do
        missing=1
        fetch_key "$id" "$dir/verification-keyring.keys"
      done
    done
    if [ "$missing" = 1 ]; then
      echo "verification.sh: a key server did not supply all keys in time. The keyring has them now. Run the update again." >&2
      exit 1
    fi
    echo "verification.sh: commit gradle/ and test/quickstart/gradle/."
    ;;
  test)
    file=gradle/verification-metadata.xml
    backup=$(mktemp)
    cp "$file" "$backup"
    trap 'cp "$backup" "$file"; rm -f "$backup"' EXIT
    # Change the checksum of the AAR of androidx.biometric:biometric 1.1.0, a
    # dependency of the compile classpath of oathid-android through
    # androidx.credentials. Google Maven has no signature for it, thus the checksum
    # alone protects it, also when the keys change.
    awk '
      /<artifact name="biometric-1[.]1[.]0[.]aar">/ { hit = 1 }
      hit && /<sha256 value="/ && !done { sub(/value="[0-9a-f]/, "value=\"x"); done = 1 }
      { print }
    ' "$backup" > "$file"
    if cmp -s "$file" "$backup"; then
      echo "verification.sh: the file has no checksum of biometric-1.1.0.aar" >&2
      exit 1
    fi
    log=$(mktemp)
    if ./gradlew :oathid-android:compileDebugKotlin --rerun --console=plain > "$log" 2>&1; then
      cat "$log"
      echo "verification.sh: the build passed with a changed checksum: the verification is off" >&2
      exit 1
    fi
    if ! grep -q "Dependency verification failed" "$log"; then
      cat "$log"
      echo "verification.sh: the build failed, but not because of the verification" >&2
      exit 1
    fi
    rm -f "$log"
    echo "verification.sh: a changed checksum stops the build."
    ;;
  *)
    echo "usage: verification.sh update | test" >&2
    exit 2
    ;;
esac
