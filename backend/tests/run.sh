#!/usr/bin/env bash
# Build and run the backend's host tests (no NDK, no device): a host C++17 compiler and the
# header-only xtensor/xtl from backend/3rdparty (bash backend/fetch_deps.sh, or a backend build).
#
#   bash backend/tests/run.sh        # CXX picks the compiler, default c++
#
# On Windows run it in WSL or any shell with g++ or clang++; CI runs it after the backend build.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="${NM_TEST_DIR:-$HERE/../build/host-tests}"
mkdir -p "$OUT"

# DitStepCount (TG-052): no dependencies.
"${CXX:-c++}" -std=c++17 -O2 -Wall "$HERE/dit_step_count_test.cpp" -o "$OUT/dit_step_count_test"
"$OUT/dit_step_count_test"

# PromptCache (audit CPP-7): Sha256.hpp only.
"${CXX:-c++}" -std=c++17 -O2 -Wall "$HERE/prompt_cache_test.cpp" -o "$OUT/prompt_cache_test"
"$OUT/prompt_cache_test"

# PromptLayout (audit CPP-5, CPP-6): no dependencies.
"${CXX:-c++}" -std=c++17 -O2 -Wall "$HERE/prompt_layout_test.cpp" -o "$OUT/prompt_layout_test"
"$OUT/prompt_layout_test"

# PromptSyntax (native review 1 and 7): no dependencies.
"${CXX:-c++}" -std=c++17 -O2 -Wall "$HERE/prompt_syntax_test.cpp" -o "$OUT/prompt_syntax_test"
"$OUT/prompt_syntax_test"

# UpscalerFit (native review 3): no dependencies.
"${CXX:-c++}" -std=c++17 -O2 -Wall "$HERE/upscaler_fit_test.cpp" -o "$OUT/upscaler_fit_test"
"$OUT/upscaler_fit_test"

# TensorIo (integer SDXL IO on soc 85): no dependencies.
"${CXX:-c++}" -std=c++17 -O2 -Wall "$HERE/tensor_io_test.cpp" -o "$OUT/tensor_io_test"
"$OUT/tensor_io_test"

TP="${NM_3RDPARTY_DIR:-$HERE/../3rdparty}"
[ -d "$TP/xtensor/include" ] && [ -d "$TP/xtl/include" ] \
    || { echo "!! $TP has no xtensor/xtl: run bash backend/fetch_deps.sh first" >&2; exit 1; }

"${CXX:-c++}" -std=c++17 -O2 -Wall -Wno-unused-variable -Wno-sign-compare \
    -I"$TP/xtensor/include" -I"$TP/xtl/include" \
    "$HERE/pixel_bytes_test.cpp" -o "$OUT/pixel_bytes_test"
"$OUT/pixel_bytes_test"

"${CXX:-c++}" -std=c++17 -O2 -Wall -Wno-unused-variable -Wno-sign-compare \
    -I"$TP/xtensor/include" -I"$TP/xtl/include" \
    "$HERE/scheduler_timesteps_test.cpp" -o "$OUT/scheduler_timesteps_test"
"$OUT/scheduler_timesteps_test"

# StartNoise (native review 2): the seed's noise blocks and the variation seed.
"${CXX:-c++}" -std=c++17 -O2 -Wall -Wno-unused-variable -Wno-sign-compare \
    -I"$TP/xtensor/include" -I"$TP/xtl/include" \
    "$HERE/start_noise_test.cpp" -o "$OUT/start_noise_test"
"$OUT/start_noise_test"
