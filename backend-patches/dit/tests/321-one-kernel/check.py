import glob, os, re, sys
d = os.path.join(sys.argv[1], 'src', 'ggml-opencl'); bad = []
cpp = open(os.path.join(d, 'ggml-opencl.cpp'), encoding='utf8').read().replace('\r', '')
BAD = re.compile(r'\b(?:qcom_)?sub_group_(?:reduce|scan|shuffle|broadcast|non_uniform)\w*')
KERNEL = re.compile(r'^\s*(?:__)?kernel\s+void\s+(\w+)', re.M)
seen = guarded = skipped = 0
for p in sorted(glob.glob(os.path.join(d, 'kernels', '*.cl'))):
    n = os.path.basename(p)[:-3]; s = open(p, encoding='utf8').read().replace('\r', '')
    s = re.sub(r'//[^\n]*', '', s); ks = list(KERNEL.finditer(s))
    if not any(BAD.search(s, a.end(), b.start()) for a, b in zip(ks, ks[1:])): continue
    seen += 1
    if n.startswith('flash_attn_'): continue  # built apart: one kernel alone, checked below
    at = cpp.index(f'#include "{n}.cl.h"'); head = cpp[:at].rsplit('\n    // ', 1)[1]
    if 'if (!backend_ctx->split_kernel_programs)' in head: skipped += 1; continue
    part = {m.group(1): int(i) for i, body in re.findall(r'GGML_CL_ONLY == (\d+)\n(.*?)(?=GGML_CL_ONLY ==|\Z)', s, re.S) for m in KERNEL.finditer(body)}
    if len(part) != len(ks) or len(set(part.values())) != len(ks): bad.append(f'{n}: {len(ks)} kernels, guards {part}'); continue
    block = cpp[at:cpp.index('\n    }\n', at)]
    if 'clCreateKernel(' in block: bad.append(f'{n}: a kernel is still made from the whole file')
    for i, k in re.findall(r', (\d+), "(\w+)", &\w+\)', block):
        if part.get(k) != int(i): bad.append(f'{n}: {k} is asked for as number {i}, it is {part.get(k)}')
    guarded += 1
if seen and 'opts + " -D FA_PREFILL_ONLY",' not in cpp: bad.append('flash attention: no build with the one tile')
print(f'{seen} files with a kernel after a subgroup call: {guarded} built kernel by kernel, {skipped} left out there')
for b in bad: print('WRONG', b)
if seen < 8: print('too few files found, the check is blind'); sys.exit(3)
sys.exit(1 if bad else 0)
