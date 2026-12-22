#!/bin/bash
# run.sh <ggml tree> <213|214|215>: the DSP's real dma-queue.h and .c on the host, with a DMA engine in software that reads the same descriptor
# bitfields the chip reads. 213: 16 MB or more in one piece on v73. 214: past the 24-bit fields on v75. 215: a wide push into a full queue.
set -e
H=$(cd "$(dirname "$0")" && pwd); S=$1/src/ggml-hexagon/htp; B=$(mktemp -d)
for f in dma-queue.h dma-queue.c; do tr -d '\r' < "$S/$f" > $B/$f; done; cp "$H/t.c" $B; cd $B
# the chip's instructions, in software
sed -i 's/asm volatile(" dmlink(%0, %1)".*/test_dma(next);/; s/asm volatile(" dmstart(%0)".*/test_dma(next);/; s/asm volatile(" release(%0):at".*/(void) next;/; s/asm volatile(" %0 = dm[a-z]*".*/ret = 0;/' dma-queue.h
grep -q 'test_dma(next)' dma-queue.h || { echo "the place for the DMA engine was not found"; exit 3; }
if grep -q 'asm volatile' dma-queue.h dma-queue.c; then echo "an instruction was left"; exit 3; fi
echo '#define FARF(...) ((void) 0)' > HAP_farf.h
cat > hexagon_types.h <<'Y'
#pragma once
#include <stddef.h>
#include <stdint.h>
typedef struct { uint8_t b[128]; } HVX_UVector;
void test_dma(void * desc);
Y
cat > hex-utils.h <<'Y'
#pragma once
#include <stddef.h>
#include <stdint.h>
#define HEX_L2_LINE_SIZE 128
static inline void hex_l2fetch(const void * p, uint32_t w, uint32_t s, uint32_t h) { (void) p; (void) w; (void) s; (void) h; }
Y
cat > hex-profile.h <<'Y'
#pragma once
struct htp_thread_trace { int x; };
enum { HTP_TRACE_EVT_DMA };
#define htp_trace_event_start(...) ((void) 0)
#define htp_trace_event_stop(...)  ((void) 0)
Y
case $2 in 214) A=75 ;; 213|215) A=73 ;; *) echo "which test?"; exit 3 ;; esac
${CC:-gcc} -std=gnu11 -O1 -w -D__HVX_ARCH__=$A -DTEST=$2 -I. t.c dma-queue.c ${CFLAGS_EXTRA:-} -o t
if [ -z "$SYNTAX_ONLY" ]; then ./t; fi
