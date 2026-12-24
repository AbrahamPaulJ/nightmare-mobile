"""The author's SnapRef node (torch, CPU) against the engine's dump of its first step. Same noise, prompt and files.
oracle.py text | oracle.py compare <mode> <strength> <dump folder>
Beside the wanted variant the node also runs as trained (char, 1): the engine must be on the wanted one, not on that."""
import math, os, sys
import numpy as np, torch
args = sys.argv[1:]; sys.argv = ['oracle']
W = os.environ['WORK']
sys.path.insert(0, os.path.join(W, 'comfy'))
import comfy.cli_args
comfy.cli_args.args.cpu = True
import comfy.sd, comfy.sample, comfy.utils, folder_paths
from PIL import Image
folder_paths.add_model_folder_path('loras', W)
PROMPT = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'prompt.txt')).read().strip()
H, WD, SEED = 768, 512, 20261029
CP = os.path.join(W, 'conds.pt')

class StubClip:   # the node only encodes the reference's caption, which is empty
    def __init__(s, conds): s.c = conds
    def tokenize(s, t): assert t == ''; return t
    def encode_from_tokens_scheduled(s, t): return s.c['empty']

def text():
    clip = comfy.sd.load_clip([os.path.join(W, 'te.safetensors')])
    torch.save({k: clip.encode_from_tokens_scheduled(clip.tokenize(p)) for k, p in {'empty': '', 'prompt': PROMPT}.items()}, CP)

def near(a, b):
    a, b = a.double().flatten(), b.double().flatten()
    return float(a @ b / (a.norm() * b.norm())), float((a - b).norm() / b.norm())

def compare(mode, strength, dump):
    conds = torch.load(CP, weights_only=False)
    model = comfy.sd.load_diffusion_model(os.path.join(W, 'turbo.safetensors'))
    sd, meta = comfy.utils.load_torch_file(os.path.join(W, 'vae.safetensors'), return_metadata=True)
    vae = comfy.sd.VAE(sd=sd, metadata=meta)
    sys.path.insert(0, os.path.join(W, 'node', 'comfyui_nodes')); import snapref
    img = torch.from_numpy(np.asarray(Image.open(os.path.join(W, 'ref.png')).convert('RGB')).astype('float32') / 255)[None]
    lat = torch.zeros(1, 16, 1, H // 8, WD // 8); noise = comfy.sample.prepare_noise(lat, SEED)
    def velocity(mode, strength):
        (m,) = snapref.SnapRef().apply(model, StubClip(conds), vae, img, 'snapref.safetensors', mode, False, 1.0, weight_1=strength)
        got = []
        comfy.sample.sample(m, noise, 1, 1.0, 'euler', 'simple', conds['prompt'], conds['empty'], lat, denoise=1.0, seed=SEED, disable_pbar=True,
                            callback=lambda i, x0, x, n: got.append((x.float().cpu() - x0.float().cpu())))   # sigma 1: v = x - x0
        ad = next(iter(snapref._adapters.values())); kv, _ = next(reversed(ad.cache.values()))
        return got[0], {i: kv[i][1][0].float().cpu().clone() for i in (0, 13, 27)}
    f = lambda n, t: torch.from_numpy(np.fromfile(os.path.join(dump, n + '.bin'), dtype=t).astype('f4'))
    want, v = velocity(mode, strength)
    print('noise     cos %.6f err %.5f' % near(f('x', 'f4'), noise))
    for i, r in v.items():
        print(f'V {i:2d}      cos %.6f err %.5f' % near(f(f'v{i}', 'f2').view(16, r.shape[0], 128).transpose(0, 1), r))
    out = f('out', 'f4'); cos, err = near(out, want)
    print(f'velocity  cos {cos:.6f} err {err:.5f}   ({mode}, strength {strength})')
    ok = cos > 0.999
    if (mode, strength) != ('char', 1.0):
        trained, _ = velocity('char', 1.0); c, e = near(out, trained); d = near(want, trained)[1]
        print(f'as trained cos {c:.6f} err {e:.5f}   (the two torch runs differ by {d:.5f})')
        ok = ok and err < e / 2
    print('PARITY OK' if ok else 'PARITY FAILED'); sys.exit(not ok)

with torch.inference_mode():
    text() if args[0] == 'text' else compare(args[1], float(args[2]), args[3])
