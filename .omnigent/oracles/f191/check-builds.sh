#!/bin/sh
set -eu
cd "$(git rev-parse --show-toplevel)"

export JAVA_TOOL_OPTIONS=-Djava.io.tmpdir=/home/admin/toolchain/tmp
export JAVA_HOME=/home/admin/toolchain/jdk-17
export ANDROID_HOME=/home/admin/toolchain/android-sdk
export PATH="$JAVA_HOME/bin:$PATH"
flock /home/admin/toolchain/gradle.lock sh ./gradlew --no-daemon :app:assembleFdroidRelease :app:bundlePlayRelease "$@"

# BUNDLETOOL_JAR points to the standalone bundletool-all JAR.
: "${BUNDLETOOL_JAR:?Set BUNDLETOOL_JAR to the standalone bundletool-all JAR}"
apk=app/build/outputs/apk/fdroid/release/app-fdroid-release.apk
if [ ! -f "$apk" ]; then apk=app/build/outputs/apk/fdroid/release/app-fdroid-release-unsigned.apk; fi
bundle=app/build/outputs/bundle/playRelease/app-play-release.aab
sdk=$ANDROID_HOME/build-tools/37.0.0
out=app/build/f191
mkdir -p "$out"
java -jar "$BUNDLETOOL_JAR" build-apks --bundle="$bundle" --output="$out/play.apks" --mode=universal --overwrite
unzip -p "$out/play.apks" universal.apk > "$out/play.apk"

for variant in fdroid play; do
    case "$variant" in fdroid) file=$apk ;; play) file=$out/play.apk ;; esac
    "$sdk/aapt" dump badging "$file" > "$out/$variant.badging"
    "$sdk/aapt" dump permissions "$file" > "$out/$variant.permissions"
done
"$sdk/apksigner" verify --print-certs "$apk" > "$out/fdroid.cert"
LC_ALL=C jarsigner -verify "$bundle"
LC_ALL=C keytool -printcert -jarfile "$bundle" > "$out/play.cert"

python3 - "$apk" "$bundle" "$out" <<'PY'
from pathlib import Path
import re
import sys
from zipfile import ZipFile

apk, bundle = sys.argv[1:3]
out = Path(sys.argv[3])

def identity(variant):
    line = (out / f"{variant}.badging").read_text().splitlines()[0]
    return tuple(re.search(rf"\b{key}='([^']*)'", line)[1]
                 for key in ("name", "versionCode", "versionName"))

def manifest_contract(variant):
    prefixes = ("sdkVersion:", "targetSdkVersion:", "maxSdkVersion:", "launchable-activity:",
                "uses-feature:", "uses-feature-not-required:", "uses-implied-feature:", "supports-screens:")
    return sorted(line for line in (out / f"{variant}.badging").read_text().splitlines()
                  if line.startswith(prefixes))

def payload(file, prefix=""):
    with ZipFile(file) as archive:
        return {name.removeprefix(prefix): archive.read(name) for name in archive.namelist()
                if name.startswith((prefix + "assets/", prefix + "lib/")) and not name.endswith("/")}

assert identity("fdroid") == identity("play"), (identity("fdroid"), identity("play"))
assert identity("play")[0] == "com.miklushov.wordwisp", identity("play")
assert manifest_contract("fdroid") == manifest_contract("play"), (
    "SDK, entry point, or feature declarations differ", manifest_contract("fdroid"), manifest_contract("play"))
assert (out / "fdroid.permissions").read_bytes() == (out / "play.permissions").read_bytes(), "Permissions differ"
left, right = payload(apk), payload(bundle, "base/")
assert left and left == right, "Assets or native libraries differ: " + str(sorted(
    name for name in left.keys() | right.keys() if left.get(name) != right.get(name)))
fdroid = re.findall(r"certificate SHA-256 digest: ([a-fA-F0-9]+)", (out / "fdroid.cert").read_text())
play = re.findall(r"SHA256: ([0-9A-Fa-f:]+)", (out / "play.cert").read_text())
assert len(fdroid) == 1 and play and fdroid[0].lower() == play[0].replace(":", "").lower(), "Release signing keys differ"
print("Matching release identity, signer, manifest declarations, assets and native libraries", identity("play"))
PY
