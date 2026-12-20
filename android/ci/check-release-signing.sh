#!/usr/bin/env bash
# Checks that a release build can't quietly fall back to the debug key:
#  1. with no signing setup, the release build stops with a clear error,
#  2. -PallowDebugSignedRelease=true lets a local test build through, with a warning,
#  3. with the four QC_* variables and a real keystore file, the release key is used,
#  4. assembleRelease and bundleRelease really run the check, and debug builds don't.
set -uo pipefail
cd "$(dirname "$0")/.."
unset QC_KEYSTORE QC_KEYSTORE_PASSWORD QC_KEY_ALIAS QC_KEY_PASSWORD
fail() { echo "FAIL: $*"; exit 1; }
g() { ./gradlew --no-daemon --console=plain "$@" 2>&1; }

out=$(g checkReleaseSigning) && fail "release signing check passed with no keystore: $out"
echo "$out" | grep -q "Release signing isn't set up: QC_KEYSTORE, QC_KEYSTORE_PASSWORD, QC_KEY_ALIAS, QC_KEY_PASSWORD are not set." || fail "unclear error: $out"
echo "ok 1: no signing setup -> the release build stops: $(echo "$out" | grep -m1 "isn't set up")"

out=$(QC_KEYSTORE=/nonexistent/key.jks QC_KEYSTORE_PASSWORD=x QC_KEY_ALIAS=x QC_KEY_PASSWORD=x g checkReleaseSigning) && fail "passed with a missing keystore file"
echo "$out" | grep -q "QC_KEYSTORE points to /nonexistent/key.jks, which doesn't exist" || fail "unclear error: $out"
echo "ok 2: keystore file missing -> stops"

out=$(QC_KEYSTORE_PASSWORD=x g checkReleaseSigning) && fail "passed with only one variable set"
echo "$out" | grep -q "QC_KEYSTORE, QC_KEY_ALIAS, QC_KEY_PASSWORD are not set" || fail "unclear error: $out"
echo "ok 3: partly set up -> stops and names what is missing"

out=$(g checkReleaseSigning -PallowDebugSignedRelease=true) || fail "the local test exception didn't work: $out"
echo "$out" | grep -q "signed with the DEBUG key" || fail "no warning for a debug-signed release: $out"
echo "ok 4: -PallowDebugSignedRelease=true -> allowed, with a warning"

key=$(mktemp -d)/release.jks
keytool -genkeypair -keystore "$key" -storepass testpass -keypass testpass -alias qc -keyalg RSA -keysize 2048 -validity 1 -dname "CN=QuantiCam test" >/dev/null 2>&1 || fail "keytool"
out=$(QC_KEYSTORE=$key QC_KEYSTORE_PASSWORD=testpass QC_KEY_ALIAS=qc QC_KEY_PASSWORD=testpass g checkReleaseSigning) || fail "rejected a full setup: $out"
echo "ok 5: full setup -> the release key is used"

for t in assembleRelease bundleRelease; do
  ./gradlew --no-daemon --console=plain "$t" --dry-run 2>&1 | grep -q ":app:checkReleaseSigning SKIPPED" || fail "$t doesn't run checkReleaseSigning"
done
./gradlew --no-daemon --console=plain assembleDebug --dry-run 2>&1 | grep -q "checkReleaseSigning" && fail "debug builds shouldn't need release signing"
echo "ok 6: assembleRelease and bundleRelease run the check; assembleDebug doesn't"
echo "All release signing checks passed."
