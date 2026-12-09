#!/bin/sh
# S2 v4 queue A: independent rebuild -> certify -> golden, byte compare with S1's committed files.
# usage: sh run_v4a.sh SCRATCH_PROTO   (a copy of final-proto with ../S1 symlink)
W="$1"; P="/srv/ai-kit/word tracer/design/generator/final-proto"; O="/srv/ai-kit/word tracer/design/generator/review-s2/out/v4"
cd "$W" || exit 1
date; python3 -I -B build.py > "$O/build.txt" 2>&1; echo build rc=$?
for f in lexicon.tsv blocked.tsv; do cmp data/built/$f "$P/data/built/$f" && echo "same $f"; done
diff data/built/build_report.txt "$P/data/built/build_report.txt" && echo "same build_report"
date; python3 -I -B certify.py > "$O/certify.txt" 2>&1; echo certify rc=$?
for t in easy medium hard expert; do cmp data/built/viable_$t.txt "$P/data/built/viable_$t.txt" && echo "same viable_$t"; done
date; python3 -I -B golden.py > "$O/golden.txt" 2>&1; echo golden rc=$?
for f in "$P"/golden/*.json; do b=$(basename "$f"); cmp "golden/$b" "$f" && echo "same $b"; done
date; PYTHONHASHSEED=12345 python3 -B golden.py > /dev/null 2>&1
for f in "$P"/golden/*.json; do b=$(basename "$f"); cmp "golden/$b" "$f" && echo "same(h12345) $b"; done
date; echo done
