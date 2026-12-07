#!/bin/sh
set -eu
cd "$(git rev-parse --show-toplevel)"
oracle=.omnigent/oracles/f191/check-builds.sh
apk=$1
bundle=$2
dir=$(mktemp -d "$PWD/.omnigent/oracles/f191/fixtures/.artifact.XXXXXX")
trap 'rm -rf "$dir"' EXIT

sh "$oracle" --compare-artifacts "$apk" "$bundle"
python3 - "$bundle" "$dir/mutated.aab" <<'PY'
import sys
from zipfile import ZipFile

asset = "base/assets/lexicon.bin"
with ZipFile(sys.argv[1]) as original, ZipFile(sys.argv[2], "w") as mutated:
    original.getinfo(asset)
    for entry in original.infolist():
        data = original.read(entry)
        if entry.filename == asset:
            data = bytes([data[0] ^ 1]) + data[1:]
        mutated.writestr(entry, data)
PY

status=0
output=$(sh "$oracle" --compare-artifacts "$apk" "$dir/mutated.aab" 2>&1) || status=$?
printf '\nMutation of base/assets/lexicon.bin: comparison exit=%s\n%s\n' "$status" "$output"
test "$status" -eq 1
printf '%s\n' "$output" | grep -Fxq "Gameplay assets or native libraries differ: ['assets/lexicon.bin']"
