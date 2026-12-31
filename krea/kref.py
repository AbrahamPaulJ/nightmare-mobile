"""Krea 2 edit by the author's recipe, from diffusers' Krea 2 blocks (Apache-2.0) and the edit forward of github.com/lbouaraba/comfyui-krea2edit (Apache-2.0),
on the engine's own inputs. kref.py <tap folder> <photo> <instruction> <boost> <lora url or -> <calls, e.g. 0,4>
The 26 GB of weights are read over the net a block at a time and never stored."""
import sys, json, struct, math, time, urllib.request, numpy as np, torch, torch.nn.functional as F
from PIL import Image
tap, photo, words, boost, lora, calls = sys.argv[1:7]; boost = float(boost); calls = [int(c) for c in calls.split(',')]
DIT = 'https://huggingface.co/Comfy-Org/Krea-2/resolve/main/diffusion_models/krea2_turbo_bf16.safetensors'
torch.set_grad_enabled(False)
def rd(name):
    b = open(f'{tap}/{name}.bin', 'rb').read(); n = struct.unpack_from('<i', b)[0]; d = struct.unpack_from(f'<{n}i', b, 4)
    return torch.from_numpy(np.frombuffer(b, 'f4', offset=4 + 4 * n).copy()).reshape(*d[::-1])
def db(a, b):
    a, b = a.double().flatten(), b.double().flatten(); return 10 * math.log10(float((a ** 2).mean()) / max(float(((a - b) ** 2).mean()), 1e-30))
class Net:
    """a safetensors file over HTTP ranges"""
    def __init__(s, url):
        s.url = url; n = struct.unpack('<Q', s.get(0, 8))[0]; s.h = json.loads(s.get(8, n)); s.h.pop('__metadata__', None); s.o = 8 + n
    def get(s, a, n):
        for k in range(6):
            try:
                r = urllib.request.Request(s.url, headers={'Range': f'bytes={a}-{a + n - 1}'}); b = urllib.request.urlopen(r, timeout=120).read()
                if len(b) == n: return b
            except Exception as e: print('again:', type(e).__name__, flush=True); time.sleep(5)
        raise SystemExit('download failed')
    def many(s, names):
        lo = min(s.h[x]['data_offsets'][0] for x in names); hi = max(s.h[x]['data_offsets'][1] for x in names); out = {}
        whole = hi - lo < 1.3 * sum(s.h[x]['data_offsets'][1] - s.h[x]['data_offsets'][0] for x in names); buf = s.get(s.o + lo, hi - lo) if whole else None
        for x in names:
            a, b = s.h[x]['data_offsets']; raw = buf[a - lo:b - lo] if whole else s.get(s.o + a, b - a); t = s.h[x]['dtype']
            v = torch.frombuffer(bytearray(raw), dtype={'BF16': torch.bfloat16, 'F16': torch.float16, 'F32': torch.float32}[t]); out[x] = v.float().reshape(s.h[x]['shape'])
        return out
# ---- 1. what the model was given
x0 = rd('x.0'); ctx = rd('context.0'); ref = rd('ref0.0')
print('=== shapes: picture', tuple(x0.shape), 'text', tuple(ctx.shape), 'photo', tuple(ref.shape), 't', [round(float(rd(f't.{c}').flatten()[0]), 5) for c in calls], flush=True)
im = Image.open(photo).convert('RGB'); H, W = x0.shape[-2] * 8, x0.shape[-1] * 8
# the photo's latent, by diffusers' VAE
from diffusers import AutoencoderKLQwenImage
vae = AutoencoderKLQwenImage.from_pretrained('Qwen/Qwen-Image', subfolder='vae', torch_dtype=torch.float32)
s = max(H / im.height, W / im.width); cw, ch = min(im.width, round(W / s)), min(im.height, round(H / s)); l, t = (im.width - cw) // 2, (im.height - ch) // 2
px = torch.from_numpy(np.asarray(im.crop((l, t, l + cw, t + ch)), 'f4') / 255).permute(2, 0, 1)[None]
if px.shape[-2:] != (H, W): px = F.interpolate(px, size=(H, W), mode='bicubic', antialias=True).clamp(0, 1)
z = vae.encode((px * 2 - 1)[:, :, None]).latent_dist.mode()[:, :, 0]
m, d = (torch.tensor(v).view(1, -1, 1, 1) for v in (vae.config.latents_mean, vae.config.latents_std)); z = (z - m) / d; del vae
print(f'=== photo latent: {db(z, ref):.1f} dB; control, one step to the side: {db(z, ref.reshape(z.shape).roll(1, -1)):.1f} dB', flush=True)
# the text with the photo in it, by transformers' Qwen3-VL
from transformers import AutoTokenizer, Qwen3VLForConditionalGeneration, AutoImageProcessor
Q = 'Qwen/Qwen3-VL-4B-Instruct'; tok = AutoTokenizer.from_pretrained(Q); proc = AutoImageProcessor.from_pretrained(Q)
b = min(1, 768 / max(im.size)); w2, h2 = (max(32, round(v * b / 32) * 32) for v in im.size)
g = im if im.size == (w2, h2) else im.resize((w2, h2), Image.BICUBIC); iv = proc(images=[g], return_tensors='pt'); n = int(iv['image_grid_thw'].prod()) // 4
pre = '<|im_start|>system\nDescribe the image by detailing the color, shape, size, texture, quantity, text, spatial relationships of the objects and background:<|im_end|>\n<|im_start|>user\n'
ids = tok(pre + '<|vision_start|>' + '<|image_pad|>' * n + '<|vision_end|>' + words + '<|im_end|>\n<|im_start|>assistant\n', return_tensors='pt').input_ids
te = Qwen3VLForConditionalGeneration.from_pretrained(Q, torch_dtype=torch.bfloat16, low_cpu_mem_usage=True).model.eval()
L = (2, 5, 8, 11, 14, 17, 20, 23, 26, 29, 32, 35); seen = {}
hooks = [lay.register_forward_pre_hook(lambda mod, a, k, i=i: seen.__setitem__(i, (a[0] if a else k['hidden_states']).float().clone()), with_kwargs=True) for i, lay in enumerate(te.language_model.layers)]
extra = {'mm_token_type_ids': (ids == tok.convert_tokens_to_ids('<|image_pad|>')).int()}
def run(**kw):
    try: return te(input_ids=ids, attention_mask=torch.ones_like(ids), use_cache=False, **iv, **kw)
    except TypeError as e: print('without', e); return te(input_ids=ids, attention_mask=torch.ones_like(ids), use_cache=False, **iv)
run(**extra); mine = torch.stack([seen[i][0, 34:] for i in L], 1); del te; seen.clear()  # tokens, 12, 2560; the layer's input = after the tower's side outputs were added
eng = ctx.reshape(-1, 12, 2560); print('=== tokens of the text: reference', mine.shape[0], 'engine', eng.shape[0], 'of them the photo', n, flush=True)
if mine.shape == eng.shape:
    pic = (ids[0, 34:] == tok.convert_tokens_to_ids('<|image_pad|>'))
    print(f'=== text and photo as Qwen3-VL gives them: all {db(mine, eng):.1f} dB, photo tokens {db(mine[pic], eng[pic]):.1f}, word tokens {db(mine[~pic], eng[~pic]):.1f}; control, one token to the side {db(mine, eng.roll(1, 0)):.1f}')
    print('    by layer:', ' '.join(f'{i}:{db(mine[:, k], eng[:, k]):.0f}' for k, i in enumerate(L)), flush=True)
# ---- 2. one step of the model on the engine's own inputs
import diffusers.models.transformers.transformer_krea2 as K
net = Net(DIT); lo = Net(lora) if lora != '-' else None; used = set()
def weights(prefix, strip):
    names = [k for k in net.h if k.startswith(prefix)]; w = net.many(names); out = {}
    for k, v in w.items():
        base = 'diffusion_model.' + k.removeprefix('model.diffusion_model.').removeprefix('diffusion_model.').removesuffix('.weight')
        if lo and base + '.lora_A.weight' in lo.h:
            q = lo.many([base + e for e in ('.lora_A.weight', '.lora_B.weight', '.alpha') if base + e in lo.h]); A, B = q[base + '.lora_A.weight'], q[base + '.lora_B.weight']
            v = v + float(q.get(base + '.alpha', torch.tensor(float(A.shape[0]))).flatten()[0]) / A.shape[0] * (B @ A); used.add(base)
        out[k[len(prefix):]] = v
    return out
P = 'model.diffusion_model.' if any(k.startswith('model.diffusion_model.') for k in net.h) else ''
R = [('attn.wq.', 'attn.to_q.'), ('attn.wk.', 'attn.to_k.'), ('attn.wv.', 'attn.to_v.'), ('attn.gate.', 'attn.to_gate.'), ('attn.wo.', 'attn.to_out.0.'), ('attn.qknorm.qnorm.scale', 'attn.norm_q.weight'),
     ('attn.qknorm.knorm.scale', 'attn.norm_k.weight'), ('prenorm.scale', 'norm1.weight'), ('postnorm.scale', 'norm2.weight'), ('mlp.', 'ff.'), ('mod.lin', 'scale_shift_table')]
def put(mod, w, table=()):
    o = {}
    for k, v in w.items():
        for a, c in table: k = k.replace(a, c)
        o[k] = v.reshape(6, -1) if k == 'scale_shift_table' and v.numel() == 6 * 6144 else v
    mod.load_state_dict(o, strict=True); return mod.eval().float()
def pack(v): v = v.reshape(1, 16, v.shape[-2], v.shape[-1]); h, w = v.shape[-2:]; return v.view(1, 16, h // 2, 2, w // 2, 2).permute(0, 2, 4, 1, 3, 5).reshape(1, h * w // 4, 64)
def grid(f, v): h, w = v.shape[-2] // 2, v.shape[-1] // 2; return torch.stack([torch.full((h, w), float(f)), torch.arange(h).float()[:, None].expand(h, w), torch.arange(w).float()[None].expand(h, w)], -1).reshape(-1, 3)
first = put(torch.nn.Linear(64, 6144), weights(P + 'first.', 0)); te1 = put(K.Krea2TimestepEmbedding(256, 6144), weights(P + 'tmlp.', 0), [('0.', 'linear_1.'), ('2.', 'linear_2.')])
tp = put(torch.nn.Linear(6144, 36864), {k.replace('1.', ''): v for k, v in weights(P + 'tproj.', 0).items()})
fus = put(K.Krea2TextFusion(12, 2560, 20, 20, 6912, 2, 2, 1e-5), weights(P + 'txtfusion.', 0), R); ti = put(K.Krea2TextProjection(2560, 6144, 1e-5), weights(P + 'txtmlp.', 0), [('0.scale', 'norm.weight'), ('1.', 'linear_1.'), ('3.', 'linear_2.')])
last = put(K.Krea2FinalLayer(6144, 64, 1e-5), weights(P + 'last.', 0), [('norm.scale', 'norm.weight'), ('modulation.lin', 'scale_shift_table')])
txt = lambda c: ti(fus(c.reshape(1, -1, 12, 2560)))
T, r = txt(ctx), first(pack(ref)); nt, nr = T.shape[1], r.shape[1]; np_ = pack(x0).shape[1]; full = nt + nr + np_
bias = torch.zeros(1, 1, full, full); bias[:, :, nt + nr:, nt:nt + nr] = math.log(boost)
rope = K.Krea2RotaryPosEmbed(1000.0, [32, 48, 48]); pos = lambda f: rope(torch.cat([torch.zeros(nt, 3), grid(f, ref), grid(0, x0)]))
runs = [(f'call {c}', c, bias, pos(1), T) for c in calls]; c0 = calls[0]
runs += [(f'control: call {c0} without the boost', c0, None, pos(1), T), (f'control: call {c0}, photo at frame 0', c0, bias, pos(0), T)]
if mine.shape == eng.shape: runs.append((f'call {c0} with the reference\'s own text and photo latent', c0, bias, pos(1), txt(mine)))
st = []
for name, c, b_, p_, T_ in runs:
    t = rd(f't.{c}').flatten()[:1]; e = te1(t, dtype=torch.float32); own = 'own' in name
    st.append([torch.cat([T_, first(pack(z)) if own else r, first(pack(rd(f'x.{c}')))], 1), e, tp(F.gelu(e, approximate='tanh')), p_, b_])
blk = K.Krea2TransformerBlock(6144, 16384, 48, 12, 1e-5)
for i in range(28):
    put(blk, weights(f'{P}blocks.{i}.', 0), R); t0 = time.time()
    for q in st: q[0] = blk(q[0], q[2], q[3], q[4])
    print(f'block {i}: {time.time() - t0:.0f} s', end=' ', flush=True)
print()
for (name, c, *_), q in zip(runs, st):
    o = last(q[0][:, nt + nr:], q[1]); e = pack(rd(f'out.{c}')); print(f'=== {name}: {db(o, e):.1f} dB from the engine\'s 8-bit step')
if lo: print('=== LoRA pairs used', len(used), 'of', sum(k.endswith('.lora_A.weight') for k in lo.h))
