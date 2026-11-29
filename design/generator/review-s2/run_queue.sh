#!/bin/sh
# Review experiments, run in order (16 processes each). Outputs in out/.
set -x
P="python3 -I -B"
# Easy with a 4-5 letter wheel
$P certify2.py out/v_easy45 easy none --tier-json '{"easy":{"wheel":[4,5]}}' > out/easy45.txt
$P bench2.py 500 easy pick:1 --viable out/v_easy45 --tier-json '{"easy":{"wheel":[4,5]}}' >> out/easy45.txt
# 3-letter answers need SCOWL <= 35 (glue)
$P certify2.py out/v_glue35 hard,expert glue35 > out/glue35.txt
$P bench2.py 500 hard,expert pick:1+glue35 --viable out/v_glue35 --out out/glue35.json >> out/glue35.txt
# Expert: one near-dup cap (ndup 0) instead of plural 0 + ndup 1
$P certify2.py out/v_ndup0 expert none --tier-json '{"expert":{"ndup":0,"plural":9}}' > out/ndup0.txt
$P bench2.py 500 expert pick:1 --viable out/v_ndup0 --tier-json '{"expert":{"ndup":0,"plural":9}}' >> out/ndup0.txt
# Bloom audit: baseline twice (determinism), larger boxes, fixed orientation, growth penalty
$P bloom2.py 200 12 none > out/bloom.txt
$P bloom2.py 200 12 none >> out/bloom.txt
$P bloom2.py 200 12 orient >> out/bloom.txt
$P bloom2.py 200 12 none --grow 3 >> out/bloom.txt
$P bloom2.py 200 12 none --grow 4 >> out/bloom.txt
$P bloom2.py 200 12 orient --box 10x8 >> out/bloom.txt
$P bloom2.py 200 12 orient --box 11x8 >> out/bloom.txt
$P bloom2.py 50 60 orient --box 10x8 >> out/bloom.txt
# Expert in 10x8 with 10-14 effective words
$P certify2.py out/v_x108 expert none --box 10x8 --tier-json '{"expert":{"n":[10,14]}}' > out/expert108.txt
$P bench2.py 500 expert pick:1 --viable out/v_x108 --box 10x8 --tier-json '{"expert":{"n":[10,14]}}' >> out/expert108.txt
