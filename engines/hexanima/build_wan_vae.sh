#!/bin/bash
# Wan 2.2's tiny decoder (TAEHV taew2_2), one latent frame with its 9 states, as fp16 QNN context binaries, one per Hexagon arch.
#   build_wan_vae.sh QAIRT_ROOT TAEHV_DIR WORKDIR "v69:36 v79:69" H W [LATENTS.f32]
# TAEHV_DIR holds taehv.py and taew2_2.safetensors; H W: the latent frame (832x480 px = 30 52). Settings as build_anima_vae.sh.
# Output: WORKDIR/wan_vae_<H>x<W>_<arch>.bin (+ the ONNX, the DLC, its frames and reference tensors, info json).
set -euo pipefail
Q=$1; T=$2; W=$3; ARCHES=$4; LH=$5; LW=$6; LAT=${7:-}
HERE=$(cd "$(dirname "$0")" && pwd)
N=wan_vae_${LH}x${LW}
mkdir -p "$W"; cd "$W"
set +u; source "$Q/bin/envsetup.sh" >/dev/null; set -u
export QNN_SDK_ROOT=$Q
LIB=$Q/lib/x86_64-linux-clang

echo "::group::export $N.onnx"
python "$HERE/export_vae_wan.py" "$T" "$T/taew2_2.safetensors" "$LH" "$LW" "$N.onnx" $LAT
ls -l "$N.onnx"
echo "::endgroup::"

echo "::group::qairt-converter"
qairt-converter --onnx_no_simplification --input_network "$N.onnx" --output_path "$N.dlc" --float_bitwidth 16
ls -l "$N.dlc"
echo "::endgroup::"

for pair in $ARCHES; do
  A=${pair%%:*}; SOC=${pair##*:}; B=${N}_$A
  echo "::group::context $B (dsp_arch $A, soc_model $SOC)"
  cat > "htp_config_$B.json" <<EOF
{"graphs":[{"vtcm_mb":8,"graph_names":["$N"],"O":3.0,"fp16_relaxed_precision":1}],"devices":[{"dsp_arch":"$A","soc_model":$SOC,"cores":[{"perf_profile":"burst","rpc_control_latency":100}]}]}
EOF
  cat > "htp_backend_$B.json" <<EOF
{"backend_extensions":{"shared_library_path":"libQnnHtpNetRunExtensions.so","config_file_path":"$PWD/htp_config_$B.json"}}
EOF
  mkdir -p out; rm -f "out/$B.bin"
  qnn-context-binary-generator --dlc_path "$N.dlc" --model "$LIB/libQnnModelDlc.so" --backend "$LIB/libQnnHtp.so" \
    --output_dir out --binary_file "$B" --config_file "htp_backend_$B.json" --log_level warn
  cp "out/$B.bin" "$B.bin"
  qnn-context-binary-utility --context_binary "$B.bin" --json_file "$B.info.json" >/dev/null
  python -I - "$B.info.json" <<'EOF'
import json, sys
j = json.load(open(sys.argv[1]))
def walk(o):
    if isinstance(o, dict):
        if "dimensions" in o and "name" in o:
            print("tensor", o.get("name"), "dims", o.get("dimensions"), "type", o.get("dataType"))
        for v in o.values():
            walk(v)
    elif isinstance(o, list):
        for v in o:
            walk(v)
walk(j)
EOF
  ls -l "$B.bin"; sha256sum "$B.bin"
  echo "::endgroup::"
done
