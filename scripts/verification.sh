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
#       It needs the network: it downloads the artifacts, the signatures and the keys.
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
    rm -f gradle/verification-metadata.xml gradle/verification-keyring.keys gradle/verification-keyring.gpg
    ./gradlew --write-verification-metadata pgp,sha256 --export-keys \
      build licenseScan publishToMavenLocal :e2e:testClasses :sample:assembleDebugAndroidTest \
      "-Poathid.version=$version"
    finish gradle
    # The quickstart app uses the artifacts of the commit from the local Maven
    # repository: their bytes change with each commit, thus the group dev.oathid
    # is trusted there.
    q=test/quickstart/gradle
    mkdir -p "$q"
    rm -f "$q/verification-metadata.xml" "$q/verification-keyring.keys" "$q/verification-keyring.gpg"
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
    finish "$q"
    echo "verification.sh: commit gradle/ and test/quickstart/gradle/."
    ;;
  test)
    file=gradle/verification-metadata.xml
    backup=$(mktemp)
    cp "$file" "$backup"
    trap 'cp "$backup" "$file"; rm -f "$backup"' EXIT
    # Change the checksum of the jar of org.jetbrains:annotations, a dependency of the
    # compile classpath of oathid-core through kotlin-stdlib. Its file has no
    # signature, thus the checksum alone protects it.
    awk '
      /<artifact name="annotations-[^"]*[.]jar">/ { hit = 1 }
      hit && /<sha256 value="/ && !done { sub(/value="[0-9a-f]/, "value=\"x"); done = 1 }
      { print }
    ' "$backup" > "$file"
    if cmp -s "$file" "$backup"; then
      echo "verification.sh: the file has no checksum of the jar of org.jetbrains:annotations" >&2
      exit 1
    fi
    log=$(mktemp)
    if ./gradlew :oathid-core:compileKotlin --rerun --console=plain > "$log" 2>&1; then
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
