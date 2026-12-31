#!/bin/bash
# run.sh <ggml tree>: dit/321. The Adreno 6xx compiler E031.38 cannot build a program in which a kernel follows one with a subgroup sum, scan,
# shuffle or broadcast. Every such .cl file must be guarded kernel by kernel, or not be loaded there; and each guard's number must fit its name.
python3 -I "$(dirname "$0")/check.py" "$1"
