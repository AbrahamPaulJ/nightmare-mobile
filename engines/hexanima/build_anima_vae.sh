#!/bin/bash
# Anima's tiny decoder (TAEHV taew2_1, one 64x96 latent = 512x768 px) as fp16 QNN context binaries, one per Hexagon arch.
#   build_anima_vae.sh QAIRT_ROOT HEXANIMA_DIR TAEW_DIR WORKDIR "v69:36 v79:69"
# QAIRT_ROOT = an unpacked SDK; HEXANIMA_DIR = the pinned HexAnima checkout (export/export_vae.py, taehv_torch.py);
# TAEW_DIR holds taew2_1.safetensors; each ARCH:SOC pair is a dsp_arch and its soc_model (v69:36 = SM8450, the
# 8 Gen 1 the route is for; v79:69 = SM8750, the S25 Ultra, for plumbing and timing tests only).
# Output: WORKDIR/anima_vae_<arch>.bin (+ the ONNX, the fp32 DLC input, reference tensors, info json).
# Converter and generator settings are HexAnima's (export/build_vae.sh): fp16 DLC, vtcm_mb 8, O 3, fp16_relaxed_precision,
# burst. Called by .github/workflows/hexanima-vae.yml, job anima.
set -euo pipefail
Q=$1; HX=$2; T=$3; W=$4; ARCHES=${5:-"v69:36"}
HERE=$(cd "$(dirname "$0")" && pwd)
N=anima_vae
mkdir -p "$W"; cd "$W"
set +u; source "$Q/bin/envsetup.sh" >/dev/null; set -u
export QNN_SDK_ROOT=$Q
LIB=$Q/lib/x86_64-linux-clang

echo "::group::export $N.onnx (HexAnima's static TAEHV decoder, opset 13)"
python -I "$HERE/export_vae_anima.py" "$HX/export" "$T" "$N.onnx"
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
