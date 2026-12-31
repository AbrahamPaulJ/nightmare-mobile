# ref.py text <folder> <part>, or draw|emu16|emu16old|k8|k8dit|k8nr|k4|k4turn|range|big <folder>: NetaYume Lumina by diffusers' own transformer in 32-bit float, or with every matrix product rounded as the NPU rounds it.
# text: Gemma 2 2B's last layer but one. draw: the picture the engine is held against. emu16: input, weight and result of each product in 16-bit float, with
# dit/320's scales; emu16old: without its division by token (must break). k8, k4: the INT8 route with a Q8_0 or Q4_0
# file; k8dit: Gemma in 32 bit; k8nr: the noise refiner in 16 bit; k4turn: Q4_0 turned too.
# <part>30: 30 steps and not 6; half30: guidance on the first half of them only. onepass: how far one pass is off with only some of it rounded, every time on the same input.
# range, big: the largest value every linear layer takes and gives over other seeds, a long prompt and 1024x1024 (the matrix unit ends at 65504).
import json, os, sys, time, collections
import numpy as np, torch
from safetensors import safe_open
what, W = sys.argv[1:3]; long30 = sys.argv[-1].endswith('30') or what.endswith('30'); what = what[:-2] if what.endswith('30') else what; torch.set_grad_enabled(False); peak = collections.defaultdict(lambda: [0., 0., 0., 0.]); F = torch.nn.functional; TOP = 65504.
def f16(x): return x.half().float()
# the INT8 matrix unit as dit/115 uses it: a scale for every token, and for every weight row, over each 2048 inputs; Q8_0 is turned by a 32-wide Hadamard matrix first
def i8(x, w=2048): return torch.cat([(g / s).round().clamp(-127, 127) * s for g in x.split(w, -1) for s in [g.abs().amax(-1, keepdim=True).clamp_min(1e-30) / 127]], -1)
def block(w, bits):  # Q8_0 and Q4_0: a scale for 32 weights
    b = w.reshape(w.shape[0], -1, 32)
    if bits == 8: s = b.abs().amax(-1, keepdim=True).clamp_min(1e-30) / 127; return ((b / s).round() * s).reshape(w.shape)
    m = b.gather(-1, b.abs().argmax(-1, keepdim=True)); s = m / -8; s = torch.where(s == 0, torch.ones_like(s), s); return ((b / s + 8.5).floor().clamp(0, 15).sub(8) * s).reshape(w.shape)
H = torch.ones(1, 1)
for _ in range(5): H = torch.cat([torch.cat([H, H], 1), torch.cat([H, -H], 1)], 0)
H = H * torch.tensor([(-1.) ** sum((n >> i) & (n >> (i + 1)) & 1 for i in range(4)) for n in range(32)])[:, None] / 32 ** .5  # the signs of Rudin and Shapiro
def turn(x): return (x.reshape(*x.shape[:-1], -1, 32) @ H).reshape(x.shape) if x.shape[-1] % 32 == 0 else x
KIND = {'k8': (8, True), 'k8dit': (8, True), 'k8nr': (8, True), 'k4': (4, False), 'k4turn': (4, True)}
def share(n):  # dit/320, and w2's 1/128 in the other blocks
    if '.to_out.0' in n: return 1 / 16
    if 'noise_refiner' in n and ('linear_1' in n or 'linear_3' in n): return 1 / 16 if what != 'emu16old' else 1.
    if 'feed_forward.linear_2' in n: return 1. if 'noise_refiner' in n and what != 'emu16old' else 1 / 128
    return 1.
def rounded(model):
    k = KIND.get(what); q = i8 if k else f16
    for n, m in model.named_modules():
        if isinstance(m, torch.nn.Linear):
            plain = k is not None and (m.weight.shape[1] % 32 != 0 or (what == 'k8nr' and 'noise_refiner' in n)); t = k is not None and k[1] and not plain; quant = f16 if plain else q
            w = m.weight.data; w = block(w, k[0]) if k and not plain else w; m.weight.data = quant(turn(w) if t else w); s = share(n); token = what != 'emu16old' and 'noise_refiner' in n and 'linear_2' in n
            def f(x, m=m, s=s, token=token, t=t, q=quant):
                if token: x = x / x.pow(2).mean(-1, keepdim=True).add(1e-20).sqrt()
                y = F.linear(q(turn(x * s) if t else x * s), m.weight); y = f16(y) if q is f16 else y; return y / s if m.bias is None else y / s + m.bias
            m.forward = f
mine = []
def watch(model):
    def hook(name):
        def f(m, i, o):
            p = peak[name]; a, b = i[0].abs().amax(-1), o.abs().amax(-1); r = i[0].pow(2).mean(-1).sqrt().clamp_min(1e-20)
            for k, v in enumerate((a, b, a / r, b / r)): p[k] = max(p[k], v.max().item())
        return f
    for n, m in model.named_modules():
        if isinstance(m, torch.nn.Linear): mine.append(m.register_forward_hook(hook(n)))
def told(title):
    print('##', title, '(in, out; then both with every token divided by its own size)')
    for n, v in sorted(peak.items(), key=lambda x: -max(x[1][:2]))[:16]: print('  %-46s %14.0f %14.0f %8.0f %10.0f%s' % (n, *v, '   OVER 16 bit' if max(v[:2]) > TOP else ''))
    left = {}
    for n, v in peak.items():
        s = share(n); t = 'noise_refiner' in n and 'linear_2' in n; left[n] = max(v[2:]) if t else max(v[:2]) * s
    n = max(left, key=left.get); print('  %s: with the scales of dit/320 the largest is %.0f (%s), %.0f times under 65504; without them %d of %d layers are over' % (title, left[n], n, TOP / left[n], sum(max(v[:2]) > TOP for v in peak.values()), len(peak)))
    json.dump(peak, open('%s/range-%s.json' % (W, what), 'w'))
P = json.load(open(W + '/prompts.json')); KEYS = [k for k in P if k in ('p', 'n', 'long')]
if what == 'text':
    import sentencepiece
    from transformers import Gemma2Config, Gemma2Model
    f = safe_open(W + '/gemma.safetensors', 'pt'); sp = sentencepiece.SentencePieceProcessor(model_proto=bytes(f.get_tensor('spiece_model').numpy().tobytes()))
    c = Gemma2Config(vocab_size=256000, hidden_size=2304, intermediate_size=9216, num_hidden_layers=26, num_attention_heads=8, num_key_value_heads=4, head_dim=256, query_pre_attn_scalar=256)
    c._attn_implementation = 'eager'; c.attn_logit_softcapping = None  # as ComfyUI and the pipeline's scaled_dot_product_attention
    with torch.device('meta'): m = Gemma2Model(c)
    s = {k[6:]: f.get_tensor(k).float() for k in f.keys() if k.startswith('model.')}
    r = m.load_state_dict(s, strict=False, assign=True); assert not r.missing_keys and not r.unexpected_keys, r; del s
    m.rotary_emb = type(m.rotary_emb)(c); m.eval()
    if hasattr(m.embed_tokens, 'embed_scale'): m.embed_tokens.embed_scale = torch.tensor(2304 ** .5)
    def read():
        out = {}
        for k in KEYS:
            ids = [2] + sp.encode(P[k]); h = m(torch.tensor([ids]), output_hidden_states=True).hidden_states; assert len(h) == 27
            out[k] = h[-2][0].numpy(); print(k, len(ids), 'tokens, largest', abs(out[k]).max())
        return out
    watch(m); out = read(); np.savez(W + '/text.npz', **out); told('Gemma 2 2B')
    for h in mine: h.remove()  # not the library's own: they are how it hands out the hidden states
    what = sys.argv[3].removesuffix('30')
    if what == 'emu16' or what in KIND and what != 'k8dit':  # in place: there is no room for two of them
        rounded(m); o = read(); np.savez('%s/text-%s.npz' % (W, what), **o)
        for k in KEYS:
            a, b = torch.tensor(out[k]), torch.tensor(o[k]); print('Gemma in %s, %s: cosine a token, least %.5f, mean %.5f' % (what, k, F.cosine_similarity(a, b).min(), F.cosine_similarity(a, b).mean()))
else:
    from diffusers import Lumina2Transformer2DModel, AutoencoderKL
    from diffusers.loaders.single_file_utils import convert_lumina2_to_diffusers
    from PIL import Image
    f = safe_open(W + '/dit.safetensors', 'pt'); s = convert_lumina2_to_diffusers({k: f.get_tensor(k) for k in f.keys()})
    with torch.device('meta'): m = Lumina2Transformer2DModel(cap_feat_dim=2304)
    for k in list(s): s[k] = s[k].float().contiguous()
    r = m.load_state_dict(s, strict=False, assign=True); assert not r.unexpected_keys and not r.missing_keys, r; del s
    m.rope_embedder = type(m.rope_embedder)(theta=10000, axes_dim=[32, 32, 32], axes_lens=[2048, 512, 512], patch_size=2); m.eval()
    emu = what.startswith('emu') or what in KIND; (rounded if emu else watch)(m) if what != 'onepass' else None
    t = np.load(W + ('/text-%s.npz' % what if os.path.exists('%s/text-%s.npz' % (W, what)) else '/text.npz')); e = {k: torch.tensor(t[k])[None] for k in t.files}
    vae = AutoencoderKL.from_pretrained('Alpha-VLLM/Lumina-Image-2.0', subfolder='vae', torch_dtype=torch.float32)
    def go(x, sg, k): return -m(x, torch.tensor([1 - sg]), e[k], torch.ones(1, e[k].shape[1], dtype=torch.bool), return_dict=False)[0]
    def picture(name, seed=P['seed'], side=64, k='p', cfg=4., until=0.):
        x = torch.randn((1, 16, side, side), generator=torch.Generator('cpu').manual_seed(seed)); S = P['sigmas30' if long30 else 'sigmas']; name += '-30' if long30 else ''; t0 = time.time()
        for i in range(len(S) - 1):
            v = go(x, S[i], k)
            if not torch.isfinite(v).all(): print('%s: BROKEN, no number left at step %d' % (name, i + 1), flush=True); open('%s/%s.broken' % (W, name), 'w').close(); return
            if cfg > 1 and S[i] > until: u = go(x, S[i], 'n'); v = u + cfg * (v - u)
            x = x + (S[i + 1] - S[i]) * v
        y = vae.decode(x / vae.config.scaling_factor + vae.config.shift_factor).sample[0].clamp(-1, 1)
        Image.fromarray(((y + 1) * 127.5).round().byte().permute(1, 2, 0).numpy()).save('%s/%s.png' % (W, name)); print(name, '%.0f s' % (time.time() - t0), flush=True)
    def onepass():
        L = {n: l for n, l in m.named_modules() if isinstance(l, torch.nn.Linear)}; use = {}; ffn = lambda n: 'feed_forward' in n; att = lambda n: '.attn.' in n
        def make(n, l):
            s, token, even = share(n), 'noise_refiner' in n and 'linear_2' in n, l.weight.shape[1] % 32 == 0
            def f(x):
                k = use.get(n)
                if k is None: return F.linear(x, l.weight, l.bias)
                bits, turned, which = k; w = l.weight; r = x.pow(2).mean(-1, keepdim=True).add(1e-20).sqrt() if token else None; x = x / r if token else x * s
                if bits == 16: y = f16(F.linear(f16(x), f16(w)))
                else:
                    turned = turned and even
                    if 'w' in which: w = block(w, bits) if even else w; w = i8(turn(w) if turned else w)
                    elif turned: w = turn(w)
                    x = turn(x) if turned else x; y = F.linear(i8(x) if 'x' in which else x, w)
                y = y if token else y / s; return y if l.bias is None else y + l.bias
            return f
        for n, l in L.items(): l.forward = make(n, l)
        first = lambda n: n.startswith(('layers.0.', 'layers.1.', 'layers.2.', 'layers.3.')); last = lambda n: n.startswith(('layers.22.', 'layers.23.', 'layers.24.', 'layers.25.')); rest = lambda n: not (ffn(n) or att(n))
        A = (8, True, 'wx'); every = lambda n: True
        T = [('16 bit, all', every, (16, 0, '')), ('Q8_0, all', every, A), ('  its inputs only', every, (8, True, 'x')), ('  its weights only', every, (8, True, 'w')), ('  attention only', att, A), ('  FFN only', ffn, A),
             ('  FFN, only the way out (w2)', lambda n: 'linear_2' in n and ffn(n), A), ('  the rest only (time, in, out)', rest, A), ('  refiners only', lambda n: 'refiner' in n, A), ('  layers 0 to 3 only', first, A), ('  layers 22 to 25 only', last, A),
             ('Q8_0, not turned', every, (8, False, 'wx')), ('Q4_0, all', every, (4, False, 'wx')), ('Q4_0, turned', every, (4, True, 'wx')), ('Q4_0, its weights only', every, (4, False, 'w'))]
        S = P['sigmas']; x = torch.randn((1, 16, 64, 64), generator=torch.Generator('cpu').manual_seed(P['seed'])); sums = {t[0]: [] for t in T}
        for i in range(len(S) - 1):
            use.clear(); v = go(x, S[i], 'p'); u = go(x, S[i], 'n')
            if i in (0, 2, 4):
                for name, pick, k in T:
                    use.clear(); use.update({n: k for n in L if pick(n)}); d = go(x, S[i], 'p'); sums[name].append(100 * ((d - v).pow(2).sum() / v.pow(2).sum()).sqrt().item()); print('sigma %.3f  %-34s %6.2f %%' % (S[i], name, sums[name][-1]), flush=True)
            x = x + (S[i + 1] - S[i]) * (u + 4 * (v - u))
        print('## one pass, how far its answer is off in % of its size, at the three sigmas')
        for name, v in sums.items(): print('  %-34s' % name, '  '.join('%6.2f' % a for a in v))
    if what == 'draw': picture('ref-cfg')
    elif emu: picture(what)
    elif what == 'half': picture('half', until=6 * .5 / (1 + 5 * .5))
    elif what == 'onepass': onepass()
    elif what == 'big': picture('range-1024', 7, 128, 'p', 1.)
    else: picture('range-seed1', 1); picture('range-seed2', 2, 64, 'p', 1.); picture('range-long', 3, 64, 'long')
    if not emu and what not in ('onepass', 'half'): told('the transformer, ' + what)
