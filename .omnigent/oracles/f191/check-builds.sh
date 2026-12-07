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

if expected_app in upload:
    sys.exit("Play AAB uses the F-Droid app certificate; configure a separate upload signer or leave the AAB unsigned")

expected_upload = os.environ.get("EXPECTED_UPLOAD_CERT_SHA256")
if expected_upload is not None:
    expected_upload = digest(expected_upload)
    if expected_upload == expected_app:
        sys.exit("EXPECTED_UPLOAD_CERT_SHA256 must differ from EXPECTED_APP_CERT_SHA256")
    verify(upload, expected_upload, "Play AAB upload")
print(f"Play AAB upload certificate: {', '.join(sorted(upload)) if upload else 'unsigned'}")
PY
}

compare_artifacts() (
    apk=$1
    bundle=$2
    mkdir -p app/build/f191
    out=$(mktemp -d "$PWD/app/build/f191/compare.XXXXXX")
    trap 'rm -rf "$out"' EXIT

    bundletool dump manifest --bundle="$bundle" --module=base > "$out/play-manifest.xml"
    # The universal APK is a local derivative for manifest inspection. Google signs Play-delivered APKs.
    bundletool build-apks --aapt2="$sdk/aapt2" --bundle="$bundle" --output="$out/play-local.apks" --mode=universal
    unzip -p "$out/play-local.apks" universal.apk > "$out/play-local.apk"

    "$sdk/aapt" dump badging "$apk" > "$out/fdroid.badging"
    "$sdk/aapt" dump badging "$out/play-local.apk" > "$out/play-local.badging"
    "$sdk/aapt" dump permissions "$apk" > "$out/fdroid.permissions"
    "$sdk/aapt" dump permissions "$out/play-local.apk" > "$out/play-local.permissions"

    python3 - "$apk" "$bundle" "$out" <<'PYCODE'
import os
from pathlib import Path
import re
import sys
from xml.etree import ElementTree
from zipfile import ZipFile

apk, bundle = sys.argv[1:3]
out = Path(sys.argv[3])
profile_names = ("baseline.prof", "baseline.profm")
apk_profiles = tuple(f"assets/dexopt/{name}" for name in profile_names)
bundle_profiles = tuple(f"BUNDLE-METADATA/com.android.tools.build.profiles/{name}" for name in profile_names)

def apk_identity():
    line = (out / "fdroid.badging").read_text().splitlines()[0]
    return tuple(re.search(rf"\b{key}='([^']*)'", line)[1]
                 for key in ("name", "versionCode", "versionName"))

def aab_identity():
    manifest = ElementTree.parse(out / "play-manifest.xml").getroot()
    android = "{http://schemas.android.com/apk/res/android}"
    return tuple(manifest.attrib[key] for key in ("package", android + "versionCode", android + "versionName"))

def manifest_contract(variant):
    prefixes = ("sdkVersion:", "targetSdkVersion:", "maxSdkVersion:", "launchable-activity:",
                "uses-feature:", "uses-feature-not-required:", "uses-implied-feature:", "supports-screens:")
    return sorted(line for line in (out / f"{variant}.badging").read_text().splitlines()
                  if line.startswith(prefixes))

def require_profiles(archive, label, paths):
    missing = [path for path in paths if path not in archive.namelist()]
    if missing:
        sys.exit(f"{label} missing generated profiles: {missing}")
    print(f"{label} generated profiles (build-format placement): {', '.join(paths)}", flush=True)

def payload(archive, prefix="", exclude=()):
    return {name.removeprefix(prefix): archive.read(name) for name in archive.namelist()
            if name.startswith((prefix + "assets/", prefix + "lib/"))
            and not name.endswith("/") and name not in exclude}

fdroid, play = apk_identity(), aab_identity()
for label, (application_id, code, name) in (("F-Droid APK", fdroid), ("Play AAB", play)):
    print(f"{label}: applicationId={application_id} versionName={name} versionCode={code}", flush=True)
if fdroid != play or play[0] != "com.miklushov.wordwisp":
    sys.exit(f"Release identity mismatch: F-Droid APK {fdroid}, Play AAB {play}")
for key, actual in (("EXPECTED_VERSION_NAME", play[2]), ("EXPECTED_VERSION_CODE", play[1])):
    expected = os.environ.get(key)
    if expected is not None and expected != actual:
        sys.exit(f"{key} expected {expected!r}, got {actual!r} in both artifacts")
if manifest_contract("fdroid") != manifest_contract("play-local"):
    sys.exit("SDK, entry point, or feature declarations differ")
if (out / "fdroid.permissions").read_bytes() != (out / "play-local.permissions").read_bytes():
    sys.exit("Permissions differ")

with ZipFile(apk) as fdroid_archive, ZipFile(bundle) as play_archive:
    require_profiles(fdroid_archive, "F-Droid APK", apk_profiles)
    require_profiles(play_archive, "Play AAB", bundle_profiles)
    left = payload(fdroid_archive, exclude=apk_profiles)
    right = payload(play_archive, "base/", exclude=bundle_profiles)
if not left or left != right:
    differences = sorted(name for name in left.keys() | right.keys() if left.get(name) != right.get(name))
    sys.exit(f"Gameplay assets or native libraries differ: {differences}")
print("Matching release identity, manifest declarations, gameplay assets and native libraries")
PYCODE
)

case "${1:-}" in
    --bundletool-version) bundletool version; exit ;;
    --check-signers) check_signers "$2" "$3"; exit ;;
    --compare-artifacts) compare_artifacts "$2" "$3"; exit ;;
esac

flock /home/admin/toolchain/gradle.lock sh ./gradlew --no-daemon :app:assembleFdroidRelease :app:bundlePlayRelease "$@"

apk=app/build/outputs/apk/fdroid/release/app-fdroid-release.apk
if [ ! -f "$apk" ]; then apk=app/build/outputs/apk/fdroid/release/app-fdroid-release-unsigned.apk; fi
bundle=app/build/outputs/bundle/playRelease/app-play-release.aab
check_signers "$apk" "$bundle"

compare_artifacts "$apk" "$bundle"
