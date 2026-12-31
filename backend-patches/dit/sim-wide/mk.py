# mk.py <sim-mm-ex/simtest.c> <htp/dma-queue.c> <cases.c> <out.c>: sim-mm-ex's bench with the engine's own copy for rows 64 KB or more
# apart (dit/177), one large VTCM page as a phone has, the cycles of the stand-in DMA apart, and this folder's cases in place of its own.
import re, sys
s = open(sys.argv[1]).read().replace('\r\n', '\n'); d = open(sys.argv[2]).read().replace('\r\n', '\n')
def r(a, b):
    global s
    assert s.count(a) == 1, (a, s.count(a)); s = s.replace(a, b)
w = re.search(r'^bool dma_queue_push_wide.*?^}', d, re.M | re.S)[0]
body = w[w.index('    const bool fetch'):w.index('    return dma_queue_push_single_2d')]
assert body.count('!dma_is_vtcm(q, dptr.src)') == 1
body = body.replace('!dma_is_vtcm(q, dptr.src)', '((uint32_t) (uintptr_t) dptr.src - sim_vb) >= (16u << 20)')
r('static dma_ptr   sim_q[64];', '''#include <hexagon_sim_timer.h>
static uint32_t sim_vb; static unsigned sim_wide, sim_empty; static unsigned long long sim_dma; static int OLD = 0;
#include "hvx-utils.h"
#include "hex-utils.h"
static void real_wide(dma_ptr dptr, size_t dst_stride, size_t src_stride, size_t row_size, size_t nrows) {
''' + body + '''    sim_wide++;
}
static dma_ptr   sim_q[64];''')
r('    for (size_t i = 0; i < nr; i++) memcpy((uint8_t *) p.dst', '''    const unsigned long long t0 = hexagon_sim_read_pcycles();
    const bool wide = __HVX_ARCH__ < 75 && nr > 1 && (ds > 65535 || ss > 65535);
    if (wide && !OLD) { real_wide(p, ds, ss, rs, nr); sim_q[sim_w++ & 63] = p; return true; }  // the processor's own work: counted
    if (wide) sim_r = sim_w;  // before dit/177: the rows one by one, and a flush, which pops what the caller still has to pop
    for (size_t i = 0; i < nr; i++) memcpy((uint8_t *) p.dst''')
r('    sim_q[sim_w++ & 63] = p;\n    return true;\n}\nstatic dma_ptr sim_pop(void) { return sim_q[sim_r++ & 63]; }',
  '''    sim_q[sim_w++ & 63] = p;
    sim_dma += hexagon_sim_read_pcycles() - t0;
    return true;
}
static dma_ptr sim_pop(void) {  // the engine's own returns NULL here, and its caller reads from it
    if (sim_r == sim_w) { sim_empty++; return sim_q[(sim_w - 1) & 63]; }
    return sim_q[sim_r++ & 63];
}''')
i = s.index('#ifndef CASE\n#error'); s = s[:i] + open(sys.argv[3]).read()
open(sys.argv[4], 'w').write(s)
