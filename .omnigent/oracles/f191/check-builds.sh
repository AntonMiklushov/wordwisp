#!/bin/sh
set -eu
cd "$(git rev-parse --show-toplevel)"

export JAVA_TOOL_OPTIONS=-Djava.io.tmpdir=/home/admin/toolchain/tmp
export JAVA_HOME=/home/admin/toolchain/jdk-17
export ANDROID_HOME=/home/admin/toolchain/android-sdk
export PATH="$JAVA_HOME/bin:$PATH"
sdk=$ANDROID_HOME/build-tools/37.0.0
# Verified with apksigner on wordwisp-0.6.5-trail-test.apk.
export EXPECTED_APP_CERT_SHA256="${EXPECTED_APP_CERT_SHA256:-685f1a0f923f5622386524882e8b2d85b408d18dceba0d146ce5cee549063202}"

bundletool() {
    classpath=$(python3 - "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1" <<'PY'
from pathlib import Path
import os
import re
import sys
from zipfile import ZipFile

cache = Path(sys.argv[1])
def one(candidates, dependency):
    if not candidates:
        sys.exit(f"Missing Bundletool dependency in Gradle cache: {dependency}")
    return sorted(candidates)[0]

main = one(list(cache.glob("com.android.tools.build/bundletool/1.18.3/*/bundletool-1.18.3.jar")),
           "bundletool-1.18.3.jar")
with ZipFile(main) as jar:
    manifest = jar.read("META-INF/MANIFEST.MF").decode().replace("\r\n", "\n").replace("\n ", "")
dependencies = next(line.split()[1:] for line in manifest.splitlines() if line.startswith("Class-Path:"))
classpath = [main]
for jar_name in dependencies:
    artifact = re.fullmatch(r"(.+?)-[0-9].*\.jar", jar_name)[1]
    exact = list(cache.glob(f"*/{artifact}/*/*/{jar_name}"))
    if exact:
        classpath.append(one(exact, jar_name))
        continue
    # Fall back to the module already resolved by Gradle if the manifest's older version is absent.
    suffix = "-jre.jar" if jar_name.endswith("-jre.jar") else ".jar"
    candidates = list(cache.glob(f"*/{artifact}/*/*/{artifact}-*{suffix}"))
    one(candidates, jar_name)
    classpath.append(max(candidates, key=lambda path: (
        tuple(map(int, re.findall(r"\d+", path.parents[1].name))), str(path))))
print(os.pathsep.join(map(str, classpath)))
PY
    ) || return
    mkdir -p app/build/f191
    java "-Djava.io.tmpdir=$PWD/app/build/f191" -cp "$classpath" com.android.tools.build.bundletool.BundleToolMain "$@"
}

check_signers() {
    python3 - "$sdk/apksigner" "$1" "$2" <<'PY'
import os
import re
import subprocess
import sys
from zipfile import ZipFile

apksigner, apk, bundle = sys.argv[1:4]
def run(*command):
    return subprocess.check_output(command, text=True, env={**os.environ, "LC_ALL": "C"})

def digest(value):
    normalized = value.replace(":", "").strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", normalized):
        sys.exit(f"Invalid SHA-256 certificate fingerprint: {value!r}")
    return normalized

def verify(actual, expected, label):
    if actual != {expected}:
        sys.exit(f"{label} signer expected {expected}, got {sorted(actual)}")

expected_app = digest(os.environ["EXPECTED_APP_CERT_SHA256"])
app = {digest(value) for value in re.findall(r"certificate SHA-256 digest: ([a-fA-F0-9]+)",
                                            run(apksigner, "verify", "--print-certs", apk))}
verify(app, expected_app, "F-Droid APK")
print(f"F-Droid APK app certificate: {expected_app}", flush=True)

with ZipFile(bundle) as archive:
    signature_files = any(re.fullmatch(r"META-INF/(?:[^/]+\.(?:SF|RSA|DSA|EC)|SIG-[^/]+)",
                                      name, re.IGNORECASE) for name in archive.namelist())
upload = set()
if signature_files:
    verified = run("jarsigner", "-verify", bundle)
    if "jar verified." not in verified:
        sys.exit("Play AAB signature did not verify")
    certs = run("keytool", "-printcert", "-jarfile", bundle)
    leaves = re.findall(r"Certificate #1:([\s\S]*?)(?=Certificate #\d+:|Signer #\d+:|\Z)", certs)
    upload = {digest(re.search(r"SHA256:\s*([0-9A-Fa-f:]+)", leaf)[1]) for leaf in leaves}
    if not upload:
        sys.exit("Play AAB signer certificate was not found")

expected_upload = os.environ.get("EXPECTED_UPLOAD_CERT_SHA256")
if expected_upload is not None:
    verify(upload, digest(expected_upload), "Play AAB upload")
elif expected_app in upload:
    sys.exit("Play AAB defaults to the F-Droid app certificate; configure a separate upload signer or leave the AAB unsigned")
print(f"Play AAB upload certificate: {', '.join(sorted(upload)) if upload else 'unsigned'}")
PY
}

case "${1:-}" in
    --bundletool-version) bundletool version; exit ;;
    --check-signers) check_signers "$2" "$3"; exit ;;
esac

flock /home/admin/toolchain/gradle.lock sh ./gradlew --no-daemon :app:assembleFdroidRelease :app:bundlePlayRelease "$@"

apk=app/build/outputs/apk/fdroid/release/app-fdroid-release.apk
if [ ! -f "$apk" ]; then apk=app/build/outputs/apk/fdroid/release/app-fdroid-release-unsigned.apk; fi
bundle=app/build/outputs/bundle/playRelease/app-play-release.aab
check_signers "$apk" "$bundle"

out=app/build/f191
mkdir -p "$out"
# The universal APK is a local derivative for manifest inspection. Google signs Play-delivered APKs.
bundletool build-apks --aapt2="$sdk/aapt2" --bundle="$bundle" --output="$out/play-local.apks" --mode=universal --overwrite
unzip -p "$out/play-local.apks" universal.apk > "$out/play-local.apk"

for variant in fdroid play-local; do
    case "$variant" in fdroid) file=$apk ;; play-local) file=$out/play-local.apk ;; esac
    "$sdk/aapt" dump badging "$file" > "$out/$variant.badging"
    "$sdk/aapt" dump permissions "$file" > "$out/$variant.permissions"
done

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

assert identity("fdroid") == identity("play-local"), (identity("fdroid"), identity("play-local"))
assert identity("play-local")[0] == "com.miklushov.wordwisp", identity("play-local")
assert manifest_contract("fdroid") == manifest_contract("play-local"), (
    "SDK, entry point, or feature declarations differ", manifest_contract("fdroid"), manifest_contract("play-local"))
assert (out / "fdroid.permissions").read_bytes() == (out / "play-local.permissions").read_bytes(), "Permissions differ"
left, right = payload(apk), payload(bundle, "base/")
assert left and left == right, "Assets or native libraries differ: " + str(sorted(
    name for name in left.keys() | right.keys() if left.get(name) != right.get(name)))
print("Matching release identity, manifest declarations, assets and native libraries", identity("play-local"))
PY
