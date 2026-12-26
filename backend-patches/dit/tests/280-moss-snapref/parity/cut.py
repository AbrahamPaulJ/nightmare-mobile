"""Four real blocks of MOSS-Image Base (Comfy-Org, bf16) with the shared parts, the same four of SnapRef v4 (fp8) and of a speed LoRA, read by
range so that a CI machine holds them: moss_split / moss_qkv, node.safetensors (the author's file, cut), engine.safetensors (as the app
converts it: moss_snapref.*, bf16, one character = the first 64 ranks), lora.safetensors, two pictures, their masks, a text tensor."""
import json, os, struct, urllib.request
from concurrent.futures import ThreadPoolExecutor
import numpy as np, torch
from PIL import Image, ImageDraw, ImageFilter
from safetensors.torch import save_file
W = os.environ['WORK']; HF = 'https://huggingface.co/'
LAYERS = [2, 24, 31, 40]
T = {'BF16': torch.bfloat16, 'F32': torch.float32, 'F8_E4M3': torch.float8_e4m3fn}

def fetch(url, wanted):
    def rng(a, b):
        for i in range(5):
            try:
                d = urllib.request.urlopen(urllib.request.Request(url, headers={'Range': f'bytes={a}-{b}'}), timeout=120).read()
                if len(d) == b - a + 1: return d
            except OSError as e: err = e
        raise SystemExit(f'{url}: range {a}-{b} failed')
    n = struct.unpack('<Q', rng(0, 7))[0]; head = json.loads(rng(8, 7 + n))
    def one(k):
        new, (a, b) = wanted(k), head[k]['data_offsets']
        if new is None: return None
        return new, torch.frombuffer(bytearray(rng(8 + n + a, 8 + n + b - 1)), dtype=T[head[k]['dtype']]).reshape(head[k]['shape'])
    with ThreadPoolExecutor(8) as ex:
        return dict(x for x in ex.map(one, [k for k in head if k != '__metadata__']) if x), head.get('__metadata__', {})

def renumber(k):
    p = k.split('.'); i = p.index('layers') if 'layers' in p else -1
    if i < 0: return k
    if int(p[i + 1]) not in LAYERS: return None
    p[i + 1] = str(LAYERS.index(int(p[i + 1]))); return '.'.join(p)

moss, _ = fetch(HF + 'Comfy-Org/MOSS-Image/resolve/main/diffusion_models/moss_image_base_bf16.safetensors', lambda k: None if k == 'rope.bands' else renumber(k))
save_file(moss, W + '/moss_qkv.safetensors')
split = {}
for k, t in moss.items():
    if '.proj.qkv.' in k:
        for n, part in zip('qkv', t.chunk(3)): split[k.replace('qkv', n)] = part.clone()
    else: split[k] = t
save_file(split, W + '/moss_split.safetensors')

raw, meta = fetch(HF + '0ppxnhximxr/SnapRef-Moss-v4/resolve/05ca53f158e86d431da232d251ebda0e8f11b16b/snapref_moss_v4_fp8.safetensors', renumber)
for k in list(raw):
    if k.endswith('lam'): raw[k] = raw[k][LAYERS].clone()
m = json.loads(meta['snapref']); m['layers'] = m['multi']['layers'] = len(LAYERS)
save_file(raw, W + '/node.safetensors', {'snapref': json.dumps(m)})
out = {}
for k, t in raw.items():
    if k.endswith('_scale') or k == 'lam': continue
    if k + '_scale' in raw: t = t.float() * raw[k + '_scale']
    if k == 'character.lam': out['moss_snapref.lam'] = t.float(); continue
    if k.endswith(('lam', 'role')): out['moss_snapref.' + k] = t.float().flatten() if k.endswith('role') else t.float(); continue
    if not k.startswith('multi.'): t = t[:64] if k.endswith('.A') else t[:, :64]
    out['moss_snapref.' + k[:-1] + ('lora_down' if k.endswith('.A') else 'lora_up')] = t.to(torch.bfloat16).contiguous().clone()
save_file(out, W + '/engine.safetensors')
lora, _ = fetch(HF + 'lodestones/MOSS-Image-SFT-8-steps-dmd/resolve/f95df83b5e90ae91ea412434b3f9b7f1c8c6314f/lora_latest.safetensors', renumber)
save_file({k: t.clone() for k, t in lora.items()}, W + '/lora.safetensors')

rs = np.random.RandomState(5)
for n, (w, h), colour in (('1', (768, 1152), (200, 60, 50)), ('2', (512, 512), (40, 90, 210))):
    im = Image.fromarray((rs.rand(h // 64, w // 64, 3) * 255).astype('u1')).resize((w, h), Image.BICUBIC); d = ImageDraw.Draw(im)
    mask = Image.new('L', (w, h)); md = ImageDraw.Draw(mask)
    for box in ((w * .35, h * .08, w * .65, h * .3), (w * .28, h * .28, w * .72, h * .9)):
        d.ellipse(box, fill=colour, outline=(20, 20, 20), width=9); md.ellipse(box, fill=255)
    im.filter(ImageFilter.GaussianBlur(1)).save(f'{W}/ref{n}.png'); mask.save(f'{W}/keep.pgm' + ('' if n == '1' else '.2'), format='PPM')
rs.randn(37, 4096).astype('f4').tofile(W + '/context.bin')
for f in sorted(os.listdir(W)): print(os.path.getsize(os.path.join(W, f)), f)
