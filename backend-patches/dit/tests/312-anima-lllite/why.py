"""Where the first step's small difference from ComfyUI comes from: one thing changed at a time, on either side. Reads d-<name>/x.bin and out.bin of the engine's runs."""
import importlib, os, sys, traceback
import numpy as np, torch
from PIL import Image
HERE = os.path.dirname(os.path.abspath(__file__)); W = os.environ['WORK']; S = float(sys.argv[1]); sys.argv = ['why']
sys.path[:0] = [os.path.join(W, 'comfy'), os.path.join(W, 'nodes')]
import comfy.cli_args; comfy.cli_args.args.cpu = True
import comfy.sd, comfy.utils, comfy.sample, folder_paths
folder_paths.add_model_folder_path('controlnet', W)
Apply = importlib.import_module('lllite.nodes').AnimaLLLiteApply_sdscripts
p = lambda n: os.path.join(W, n)
body = torch.from_numpy(np.asarray(Image.open(p('body.png')).convert('RGB')).astype('f4') / 255)[None]; h, w = body.shape[1:3]
raw = lambda d, n: torch.from_numpy(np.fromfile(p(f'd-{d}/{n}.bin'), dtype='f4').copy()).view(1, 16, 1, h // 8, w // 8)
E = {d[2:]: raw(d[2:], 'out') for d in sorted(os.listdir(W)) if d.startswith('d-') and os.path.exists(p(d + '/out.bin'))}
noise = raw('usual', 'x')
for d in E: assert torch.equal(raw(d, 'x'), noise), d
text = open(os.path.join(HERE, 'prompt.txt')).read().strip()
def cond(dtype):
    clip = comfy.sd.load_clip([p('te.safetensors')], model_options={'dtype': dtype}); enc = lambda t: clip.encode_from_tokens_scheduled(clip.tokenize(t)); return enc(text), enc('')
class Enough(Exception): pass
def first(model, c, net):
    got = []
    def look(f, a):
        out = f(a['input'], a['timestep'], **a['c']); got.append(((a['input'].double() - out.double()) / a['timestep'].double().view(-1, 1, 1, 1, 1))[:1].clone()); raise Enough
    m = model.clone(); m.set_model_unet_function_wrapper(look)
    if net: m = Apply().apply(m, 'pose.safetensors', body, S, 0., 1., True)[0]
    try: comfy.sample.sample(m, noise, 8, 1., 'euler', 'simple', c[0], c[1], torch.zeros_like(noise), denoise=1., seed=0)
    except Enough: pass
    return got[0]
far = lambda a, b: float((a.double() - b.double()).norm() / b.double().norm())
C = {}
with torch.inference_mode():
    c32, c16 = cond(torch.float32), cond(torch.bfloat16)
    for name, t in (('32 bit', torch.float32), ('bf16', torch.bfloat16), ('fp16', torch.float16)):
        try:
            m = comfy.sd.load_diffusion_model(p('turbo.safetensors'), model_options={'dtype': t})
            C[name, 1], C[name, 0] = first(m, c32, True), first(m, c32, False)
            if t is torch.float32: C['32 bit, text in bf16', 1], C['32 bit, text in bf16', 0] = first(m, c16, True), first(m, c16, False)
            del m
        except Exception: traceback.print_exc(); print('ComfyUI could not run', name)
R = {1: C['32 bit', 1], 0: C['32 bit', 0]}
print(f'WHY the net itself moves the first step by {far(R[1], R[0]):.5f}')
for d in E: k = 0 if d.startswith('zero') else 1; print(f'WHY engine, {d:22s} {"with" if k else "without"} the net: {far(E[d], R[k]):.5f} from ComfyUI in 32 bit')
for (n, k), v in C.items():
    if n != '32 bit': print(f'WHY ComfyUI, {n:21s} {"with" if k else "without"} the net: {far(v, R[k]):.5f} from ComfyUI in 32 bit')
for a, b in (('usual', 'zero'), ('all32', 'zero-all32')):   # what the net adds, by itself
    if a in E and b in E: print(f'WHY what the net adds, engine {a}: {far(E[a].double() - E[b].double(), R[1] - R[0]):.5f} from what it adds in ComfyUI')
