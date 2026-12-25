"""oracle.py <dump folder> <split|qkv> <char|duo> <strength> <mask 0|1> <lora 0|1>
The author's own node code (snapref_moss, 9a4dbf2) on ComfyUI's MOSS-Image in torch f32, from the engine's dumped noise, time, text and
reference latents. The engine must be on the node's velocity, and far from what MOSS draws without a reference."""
import os, sys
import numpy as np, torch
dump, layout, mode, strength, masked, lora = sys.argv[1:7]; sys.argv = ['oracle']
W = os.environ['WORK']; sys.path[:0] = [W + '/comfy', W + '/node/comfyui_nodes']
import comfy.cli_args
comfy.cli_args.args.cpu = True
import comfy.ops
from comfy.ldm.moss_image.model import MOSSImage
from snapref_moss.core import adapter as AD, imaging as IM, runtime as RT
from PIL import Image
from safetensors.torch import load_file
f = lambda n, t='f4': torch.from_numpy(np.fromfile(f'{dump}/{n}.bin', dtype=t).astype('f4'))

def near(a, b):
    a, b = a.double().flatten(), b.double().flatten()
    return float(a @ b / (a.norm() * b.norm())), float((a - b).norm() / b.norm())

def keep(path, w, h):
    m = np.asarray(Image.open(path)); rw, rh = IM.ref_size(m.shape[1], m.shape[0]); assert (rw, rh) == (w * 16, h * 16), (rw, rh, w, h)
    _, g = IM.fit_ref(Image.fromarray(m).convert('RGB'))
    k = torch.from_numpy(IM.token_mask_from_pixels(IM.fit_mask(m, g[:2], g[2:]))).nonzero().flatten()
    print(f'{len(k)} of {w * h} tokens kept'); return k

def fitted(i):
    # the engine's shrunk picture against the node's, and against one that is squeezed: a wrong cut would be nearer to that
    p = f'{dump}/picture{i}.bin'
    if not os.path.exists(p): return True
    im = Image.open(f'{W}/ref{i + 1}.png').convert('RGB'); want, _ = IM.fit_ref(im); n = lambda a: np.asarray(a).astype('f4').transpose(2, 0, 1)
    mine = np.fromfile(p, 'f4').reshape(3, want.size[1], want.size[0]); mine = mine * 255 if mine.max() <= 1.5 else mine
    a, b = np.abs(mine - n(want)).mean(), np.abs(mine - n(im.resize(want.size, Image.LANCZOS))).mean()
    print(f'picture {i}: {a:.3f} of 255 from the node\'s, {b:.3f} from a squeezed one'); return a < 1 and a < b / 2

with torch.inference_mode():
    sd = {k: v.float() for k, v in load_file(f'{W}/moss_{layout}.safetensors').items()}
    if lora == '1':
        L = load_file(W + '/lora.safetensors')
        for k in [k for k in L if k.endswith('.lora_down.weight')]:
            b = k[:-len('.lora_down.weight')]; d, u = L[k].float(), L[b + '.lora_up.weight'].float()
            sd[b.replace('diffusion_model.', '') + '.weight'] += 0.7 * float(L[b + '.alpha']) / d.shape[0] * (u @ d)
    net = MOSSImage(num_layers=4, fused_qkv=layout == 'qkv', dtype=torch.float32, device='cpu', operations=comfy.ops.disable_weight_init)
    miss = net.load_state_dict(sd, strict=False); assert not miss.missing_keys and not miss.unexpected_keys, miss
    x, t, ctx = f('x'), f('t'), f('context').view(1, -1, 4096)
    x = x.view(1, 128, 32, 32)
    shapes = [tuple(int(n) for n in s.split('x')) for s in open(f'{dump}/refs.txt').read().split()]   # w x h
    refs = [RT.Reference(f(f'ref{i}').view(1, 128, h, w), keep(W + '/keep.pgm' + ('' if i == 0 else '.2'), w, h) if masked == '1' else None)
            for i, (w, h) in enumerate(shapes)]
    whole = AD.load(W + '/node.safetensors'); ad = whole.multi if mode == 'duo' else whole.character
    reader = RT.Reader(ad, refs, float(strength))
    v = lambda to: net(x.clone(), t / 1000, ctx, transformer_options=to)
    want = v(reader.direct_options()); assert reader.stats['read'] == 1
    plain = v({})
    kept = RT.STORE.cache.kv[0]                     # layers, k | v, tokens, dim
    n0 = len(refs[0].keep) if masked == '1' else shapes[0][0] * shapes[0][1]
    for i in range(4):
        mine = f(f'v{i}', 'f2').view(24, -1, 128).transpose(0, 1).flatten(1)
        if masked == '1': mine = mine[refs[0].keep]
        print('V %d       cos %.6f err %.5f' % (i, *near(mine, kept[i, 1, :n0])))
    out = f('out'); cos, err = near(out, want); far = near(out, plain)[1]
    print(f'velocity  cos {cos:.6f} err {err:.5f}   ({layout}, {mode}, strength {strength}, mask {masked}, LoRA {lora})')
    print(f'against MOSS without a reference err {far:.5f} (the two torch runs differ by {near(want, plain)[1]:.5f})')
    ok = cos > 0.9995 and err < far / 5
    ok = all([fitted(i) for i in range(len(refs))]) and ok
    print('PARITY OK' if ok else 'PARITY FAILED'); sys.exit(not ok)
