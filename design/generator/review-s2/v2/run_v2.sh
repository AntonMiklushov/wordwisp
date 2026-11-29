#!/bin/sh
# S2 verification of FINAL v2. Run from review-s2/. S1's files are read only:
# scripts that write (certify.py, bloom.py) run in a scratch copy $C of final-proto.
set -x
P="python3 -I -B"
R=../final-proto
C=${C:-/tmp/claude-1000/-srv-ai-kit-word-tracer/9198bd8c-d7fb-4c2c-a621-99c97ed5d54f/scratchpad/v2/final-proto}
OA=${OA:-/tmp/claude-1000/-srv-ai-kit-word-tracer/9198bd8c-d7fb-4c2c-a621-99c97ed5d54f/scratchpad/oldattach}
(cd $R && $P selftest.py) > out/v2_selftest.txt
(cd $R && $P bench.py 500 --json "$OLDPWD/out/v2_bench.json") > out/v2_bench.txt
(cd $R && PYTHONHASHSEED=4242 python3 -B bench.py 500 --rev) > out/v2_bench_h4242_rev.txt
$P v2/regress_v2.py 500 > out/v2_regress.txt
(cd $C && $P certify.py) > out/v2_certify.txt
for t in easy medium hard expert; do cmp $C/data/built/viable_$t.txt $R/data/built/viable_$t.txt && echo "$t certified list identical to S1"; done >> out/v2_certify.txt
(cd $R && $P custom.py 20) > out/v2_custom.txt
$P v2/bloomcheck_v2.py 200 12 > out/v2_bloomcheck.txt
BLOOM_BOX=9x7 $P v2/bloomcheck_v2.py 200 12 >> out/v2_bloomcheck.txt
PYTHONHASHSEED=777 python3 -B v2/bloomcheck_v2.py 200 12 >> out/v2_bloomcheck.txt
$P v2/bloomcheck_v2.py 50 60 >> out/v2_bloomcheck.txt
BLOOM_SCOWL3=35 $P v2/bloomcheck_v2.py 200 12 $OA > out/v2_bloomcheck_oldattach.txt
(cd $C && $P bloom.py 200 12) > out/v2_bloom_s1.txt
(cd $R && $P ablate.py 200 hang,strip,loops,elbow,blocks,fullx,s3,family,ndup) > out/v2_ablation.txt
echo DONE
