#!/bin/sh
# S2 v4 queue C: independent Bloom checks on the scratch copy W.
W="$1"; R="/srv/ai-kit/word tracer/design/generator/review-s2"; O="$R/out/v4"
cd "$R/v4" || exit 1
for a in "200 12 3" "1000 12 3" "1000 12 1" "200 60 3" "200 60 1" "32 300 3" "64 600 3" "64 600 1"; do
  set -- $a; date; python3 -I -B bloomcheck_v4.py $1 $2 $3 "$W" > "$O/bc_$1x$2_s$3.txt" 2>&1; echo "bc $a rc=$?"
done
date; echo done
