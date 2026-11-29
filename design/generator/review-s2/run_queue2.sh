#!/bin/sh
# Second round after the advisor check. Outputs in out/.
set -x
P="python3 -I -B"
# S = any scratch copy of final-proto (bloom.py writes into its own out/); this path was the reviewer's
S=${S:-/tmp/claude-1000/-srv-ai-kit-word-tracer/9198bd8c-d7fb-4c2c-a621-99c97ed5d54f/scratchpad/fp}
$P custom_glue.py glue35 > out/custom_glue35.txt
$P certify2.py out/v_pick1 easy,medium,hard,expert pick:1 > out/certify_pick1.txt
for t in easy medium hard expert; do cmp out/v_pick1/viable_$t.txt ../final-proto/data/built/viable_$t.txt && echo "$t identical to S1"; done >> out/certify_pick1.txt
J='{"easy":{"root_rank":12000},"expert":{"ndup":0,"plural":9}}'
$P certify2.py out/v_joint easy,medium,hard,expert pick:1+glue35 --tier-json "$J" > out/joint.txt
$P bench2.py 500 easy,medium,hard,expert pick:1+glue35 --viable out/v_joint --tier-json "$J" >> out/joint.txt
J8='{"expert":{"ndup":0,"plural":9,"n":[10,14]}}'
$P certify2.py out/v_joint108 expert pick:1+glue35 --box 10x8 --tier-json "$J8" > out/joint108.txt
$P bench2.py 500 expert pick:1+glue35 --viable out/v_joint108 --box 10x8 --tier-json "$J8" >> out/joint108.txt
$P bloom2.py 200 12 none > out/bloom2.txt
$P bloom2.py 200 12 orient >> out/bloom2.txt
$P bloom2.py 200 12 orient --box 10x8 >> out/bloom2.txt
$P bloom2.py 200 12 orient --box 11x8 >> out/bloom2.txt
$P bloom2.py 200 12 none --grow 3 >> out/bloom2.txt
$P bloom2.py 200 12 none --grow 4 >> out/bloom2.txt
(cd $S && $P selftest.py) > out/selftest_rerun.txt
(cd $S && $P bloom.py 50 60) > out/bloom_long_rerun.txt
(cd $S && $P box_table.py expert 200 '{"floors":[8,9,10]}' 9x7 10x8) > out/box_table_rerun.txt
