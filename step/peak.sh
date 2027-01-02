#!/bin/bash
# Runs "$@", writes its words to $LOG, and says for each stage how long it took and how much memory it held at most.
"$@" > "$LOG" 2>&1 & P=$!; declare -A M; S=0
while kill -0 $P 2>/dev/null; do r=$(awk '/VmRSS/{print int($2/1024)}' /proc/$P/status 2>/dev/null); s=$(grep -a '^@3d stage' "$LOG" | tail -1 | cut -d' ' -f3,4); s=${s:-start}; r=${r:-0}; [ "$r" -gt "${M[$s]:-0}" ] && M[$s]=$r; sleep 0.5; done
wait $P; R=$?; for k in "${!M[@]}"; do echo "PEAK $k ${M[$k]} MB"; done | sort; grep -aE "^@3d (end|level|done|error)|active voxels|decoded voxels|runs on the processor|nearly black" "$LOG" | cut -c1-150; echo "exit $R"; [ $R = 0 ] || tail -n 15 "$LOG"; exit $R
