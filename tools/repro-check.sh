#!/bin/sh
set -eu

if [ "$#" -ne 1 ] || [ ! -f "$1" ]; then
    echo "Usage: sh tools/repro-check.sh path/to/signed.apk" >&2
    exit 2
fi
signed=$(realpath "$1")
root=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
export PATH="${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/37.0.0:${JAVA_HOME:?Set JAVA_HOME}/bin:$PATH"
command -v apksigner >/dev/null
command -v apksigcopier >/dev/null || { echo "Install apksigcopier and add it to PATH." >&2; exit 2; }

work=$(mktemp -d "${WORDWISP_REPRO_TMPDIR:-/home/admin/toolchain/tmp}/wordwisp-repro.XXXXXX")
trap 'rm -rf -- "$work"' EXIT
trap 'exit 1' HUP INT TERM
git -C "$root" ls-files -z -- app engine tools gradle gradlew build.gradle.kts settings.gradle.kts gradle.properties > "$work/files"
tar -C "$root" --null -T "$work/files" -cf "$work/source.tar"

for copy in first independently-rebuilt; do
    mkdir "$work/$copy"
    tar -C "$work/$copy" -xf "$work/source.tar"
    (
        cd "$work/$copy"
        sh ./gradlew --offline --no-daemon --no-build-cache :app:assembleFdroidRelease \
            -Pwordwisp.storeFile= -Pwordwisp.passwordFile= -Pwordwisp.keyAlias=
    )
done

apk=app/build/outputs/apk/fdroid/release/app-fdroid-release-unsigned.apk
first="$work/first/$apk"
second="$work/independently-rebuilt/$apk"
sha256sum "$first" "$second"
cmp "$first" "$second"
apksigcopier copy "$signed" "$first" "$work/reconstructed.apk"
cmp "$signed" "$work/reconstructed.apk"
apksigner verify --print-certs "$work/reconstructed.apk"
echo "Unsigned APKs are byte-identical. Copying the signature reproduced the signed APK byte for byte."
