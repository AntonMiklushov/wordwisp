#!/bin/sh
# Full v4 measurement. ~1 h on 16 processes. Outputs in out/.
set -x
P="python3 -I -B"
$P selftest.py > out/selftest.txt
$P bench.py 500 --json out/bench500.json > out/bench500.txt
PYTHONHASHSEED=7 python3 -B bench.py 500 --rev > out/bench500_h7_rev.txt
PYTHONHASHSEED=99 python3 -B bench.py 500 > out/bench500_h99.txt
$P custom.py 20 > out/custom.txt
$P bloom.py 200 12 > out/bloom.txt
BLOOM_BOX=9x7 $P bloom.py 200 12 > out/bloom_9x7.txt
PYTHONHASHSEED=5 python3 -B bloom.py 200 12 > out/bloom_h5.txt
BLOOM_SCOWL3=50 $P bloom.py 200 12 > out/bloom_scowl3_50.txt
$P bloom.py 50 60 > out/bloom_long.txt
$P ablate.py 200 hang,strip,loops,elbow,blocks,fullx,s3,family,ndup > out/ablation.txt
$P gallery.py
$P out/v4/reset_diag.py 1000 12 > out/v4/resets_1000x12_final.txt
$P out/v4/reset_diag.py 200 60 > out/v4/resets_200x60_final.txt
$P golden.py > out/v4/golden.txt
