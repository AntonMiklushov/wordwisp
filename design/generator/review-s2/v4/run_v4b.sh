#!/bin/sh
# S2 v4 queue B (after queue A): reruns in the scratch copy W, (Bloom checks: run_v4c.sh).
W="$1"; R="/srv/ai-kit/word tracer/design/generator/review-s2"; O="$R/out/v4"
while ! grep -q '^done' "$O/queueA.log"; do sleep 20; done
cd "$W" || exit 1
date; python3 -I -B selftest.py > "$O/selftest.txt" 2>&1; echo selftest rc=$?
date; python3 -I -B bench.py 500 > "$O/bench500.txt" 2>&1; echo bench rc=$?
date; PYTHONHASHSEED=4242 python3 -B bench.py 500 --rev > "$O/bench500_h4242_rev.txt" 2>&1; echo bench_rev rc=$?
date; python3 -I -B custom.py 20 > "$O/custom.txt" 2>&1; echo custom rc=$?
date; echo done
