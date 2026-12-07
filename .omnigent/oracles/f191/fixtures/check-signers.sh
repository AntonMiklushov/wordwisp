#!/bin/sh
set -eu
cd "$(git rev-parse --show-toplevel)"
oracle=.omnigent/oracles/f191/check-builds.sh
export PATH="/home/admin/toolchain/jdk-17/bin:$PATH"
sdk=/home/admin/toolchain/android-sdk
build_tools="$sdk/build-tools/37.0.0"
dir=$(mktemp -d "$PWD/.omnigent/oracles/f191/fixtures/.signers.XXXXXX")
trap 'rm -rf "$dir"' EXIT
export JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=\"$dir\""

cat > "$dir/AndroidManifest.xml" <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="org.wordwisp.signerfixture">
    <uses-sdk android:minSdkVersion="26" />
    <application />
</manifest>
XML
"$build_tools/aapt2" link -I "$sdk/platforms/android-37.1/android.jar" \
    --manifest "$dir/AndroidManifest.xml" -o "$dir/unsigned.apk"
jar --create --file "$dir/unsigned.aab" -C "$dir" AndroidManifest.xml

for alias in app upload; do
    keytool -genkeypair -alias "$alias" -dname "CN=F191 fixture $alias" -keyalg RSA \
        -validity 1 -storetype PKCS12 -keystore "$dir/$alias.p12" -storepass fixturepassword
    jarsigner -keystore "$dir/$alias.p12" -storepass fixturepassword -signedjar "$dir/$alias.aab" \
        "$dir/unsigned.aab" "$alias"
done
"$build_tools/apksigner" sign --ks "$dir/app.p12" --ks-pass pass:fixturepassword \
    --out "$dir/app.apk" "$dir/unsigned.apk"

fingerprint() {
    keytool -list -v -keystore "$dir/$1.p12" -storepass fixturepassword -J-Duser.language=en |
        awk '/SHA256:/ { print $2 }'
}
export EXPECTED_APP_CERT_SHA256=$(fingerprint app)
upload=$(fingerprint upload)
wrong=$(printf '%064d' 0)
failures=0

probe() {
    label=$1 expected_status=$2 message=$3
    shift 3
    status=0
    output=$("$@" 2>&1) || status=$?
    printf '%s: exit=%s (expected %s)\n%s\n' "$label" "$status" "$expected_status" "$output"
    if [ "$status" -ne "$expected_status" ] || ! printf '%s\n' "$output" | grep -Fq "$message"; then
        failures=$((failures + 1))
    fi
}

probe "unsigned AAB" 0 "upload certificate: unsigned" \
    env -u EXPECTED_UPLOAD_CERT_SHA256 sh "$oracle" --check-signers "$dir/app.apk" "$dir/unsigned.aab"
probe "distinct upload signer" 0 "Play AAB upload certificate:" \
    env EXPECTED_UPLOAD_CERT_SHA256="$upload" sh "$oracle" --check-signers "$dir/app.apk" "$dir/upload.aab"
probe "wrong upload fingerprint" 1 "Play AAB upload signer expected" \
    env EXPECTED_UPLOAD_CERT_SHA256="$wrong" sh "$oracle" --check-signers "$dir/app.apk" "$dir/upload.aab"
probe "app signer also configured as upload signer" 1 "the F-Droid app certificate" \
    env EXPECTED_UPLOAD_CERT_SHA256="$EXPECTED_APP_CERT_SHA256" sh "$oracle" --check-signers "$dir/app.apk" "$dir/app.aab"
probe "app signer with no upload fingerprint configured" 1 "the F-Droid app certificate" \
    env -u EXPECTED_UPLOAD_CERT_SHA256 sh "$oracle" --check-signers "$dir/app.apk" "$dir/app.aab"
probe "equal fingerprints with a distinct AAB signer" 1 "EXPECTED_UPLOAD_CERT_SHA256 must differ from EXPECTED_APP_CERT_SHA256" \
    env EXPECTED_UPLOAD_CERT_SHA256="$EXPECTED_APP_CERT_SHA256" sh "$oracle" --check-signers "$dir/app.apk" "$dir/upload.aab"

test "$failures" -eq 0
