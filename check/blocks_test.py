"""A model of 40 blocks: the 28 of a known one, with twelve copies between them whose last layers are 0. They add nothing, so the answer must be the same, byte for byte;
a program that runs the first 28 only, or takes them in another order, gives another one.
blocks_test.py make MODEL.safetensors OUT.safetensors    the longer model, its layers named as others name them, with a layer of a decoder that is not Anima's
blocks_test.py run GPU_STEPS ROWS LONGER_ROWS TEXT.f32 FOLDER"""
import json, math, os, struct, subprocess, sys
if sys.argv[1] == 'make':
    src, dst = sys.argv[2:4]; root = 'model.diffusion_model.'
    with open(src, 'rb') as f: n = struct.unpack('<Q', f.read(8))[0]; h = json.loads(f.read(n))
    h.pop('__metadata__', None); base = 8 + n; order, at = [], 0
    for i in range(28): order += [(i, True)] + ([(i, False)] if (i + 1) * 12 // 28 > i * 12 // 28 else [])
    assert len(order) == 40; items = []
    for k in h:
        if k.startswith(root + 'blocks.'): continue
        items.append(('net.' + k.removeprefix(root), k, True))
    for new, (i, real) in enumerate(order):
        p = f'{root}blocks.{i}.'
        for k in h:
            if k.startswith(p): r = k.removeprefix(p); items.append((f'net.blocks.{new}.{r}', k, real or r not in ('self_attn.output_proj.weight', 'cross_attn.output_proj.weight', 'mlp.layer2.weight')))
    assert sum(not real for *_, real in items) == 36
    items.append(('first_stage_model.decoder.conv_in.weight', root + 'x_embedder.proj.1.weight', True)); head = {}
    for new, k, _ in items: a, b = h[k]['data_offsets']; head[new] = dict(h[k], data_offsets=[at, at + b - a]); at += b - a
    b = json.dumps(head).encode(); b += b' ' * (-len(b) % 8)
    with open(src, 'rb') as f, open(dst, 'wb') as o:
        o.write(struct.pack('<Q', len(b)) + b)
        for _, k, real in items: x, y = h[k]['data_offsets']; f.seek(base + x); o.write(f.read(y - x) if real else bytes(y - x))
    sys.exit(0)
import numpy as np
new, short, longer, text, tmp = sys.argv[2:7]; os.makedirs(tmp, exist_ok=True); out = []
open(f'{tmp}/text.f32', 'wb').write(open(text, 'rb').read()); np.random.default_rng(5).standard_normal((16, 32, 32)).astype('<f4').tofile(f'{tmp}/x.f32'); np.array([.7], '<f4').tofile(f'{tmp}/t.f32'); open(f'{tmp}/x.shape', 'w').write('32 32 16\n')
for model, parts, blocks in ((short, 4, 28), (longer, 5, 40), (longer, 5, 40), (longer, 4, 40)):  # the second time out of the store
    with open(f'{tmp}/log', 'w') as log:
        p = subprocess.Popen([new, f'model={model}', 'type=int8f32', 'prio=normal', 'sum=0.0625', f'parts={parts}', f'store={tmp}/{blocks}-{parts}.bin', 'seconds=3000'], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=log, text=True)
        first = p.stdout.readline(); p.stdin.write(f'dit {tmp}\n'); p.stdin.flush(); answer = p.stdout.readline().strip(); p.stdin.close(); p.wait(60)  # its input stays open until it has answered
    said = open(f'{tmp}/log').read()
    if not answer.startswith('done'): print(said[-3000:]); sys.exit(f'FAILED: {first}{answer}')
    assert f'{blocks} blocks' in said; out.append(open(f'{tmp}/out.f32', 'rb').read()); print(blocks, 'blocks in', parts, 'parts:', answer, flush=True)
bad = [i for i in (1, 2, 3) if out[i] != out[0]]
print('FAILED: another answer in run ' + str(bad) if bad else 'ok     40 blocks, twelve of which add nothing, give the bytes of the 28'); sys.exit(1 if bad else 0)
