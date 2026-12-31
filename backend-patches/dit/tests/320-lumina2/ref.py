# ref.py text|draw <folder>: NetaYume Lumina by diffusers' own transformer in 32-bit float. text: Gemma 2 2B's last layer but one; draw: the pictures, and the
# largest value every linear layer takes and gives (the NPU's matrix unit ends at 65504).
import json, sys, time, collections
import numpy as np, torch
from safetensors import safe_open
what, W = sys.argv[1:3]; torch.set_grad_enabled(False); peak = collections.defaultdict(lambda: [0., 0.])
def watch(model):
    def hook(name):
        def f(m, i, o): p = peak[name]; p[0] = max(p[0], i[0].abs().max().item()); p[1] = max(p[1], o.abs().max().item())
        return f
    for n, m in model.named_modules():
        if isinstance(m, torch.nn.Linear): m.register_forward_hook(hook(n))
def told(title):
    print('##', title, '(what goes in, what comes out)')
    for n, (a, b) in sorted(peak.items(), key=lambda x: -max(x[1]))[:30]: print('  %-48s %12.0f %12.0f%s' % (n, a, b, '   OVER fp16' if max(a, b) > 65504 else ''))
    print('  over 65504: %d of %d layers' % (sum(max(v) > 65504 for v in peak.values()), len(peak))); json.dump(peak, open('%s/range-%s.json' % (W, what), 'w'))
P = json.load(open(W + '/prompts.json'))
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
    watch(m); out = {}
    for k in ('p', 'n'):
        ids = [2] + sp.encode(P[k]); print(k, len(ids), 'tokens', ids[:40])
        h = m(torch.tensor([ids]), output_hidden_states=True).hidden_states; assert len(h) == 27; out[k] = h[-2][0].numpy(); print('  largest', abs(out[k]).max(), 'layers', [round(x.abs().max().item()) for x in h])
    np.savez(W + '/text.npz', **out); told('Gemma 2 2B')
else:
    from diffusers import Lumina2Transformer2DModel, AutoencoderKL
    from diffusers.loaders.single_file_utils import convert_lumina2_to_diffusers
    from PIL import Image
    f = safe_open(W + '/dit.safetensors', 'pt'); s = convert_lumina2_to_diffusers({k: f.get_tensor(k) for k in f.keys()})
    with torch.device('meta'): m = Lumina2Transformer2DModel(cap_feat_dim=2304)
    for k in list(s): s[k] = s[k].float().contiguous()
    r = m.load_state_dict(s, strict=False, assign=True); print('unused', r.unexpected_keys); assert not r.missing_keys, r; del s
    m.rope_embedder = type(m.rope_embedder)(theta=10000, axes_dim=[32, 32, 32], axes_lens=[300, 512, 512], patch_size=2); m.eval(); watch(m)
    t = np.load(W + '/text.npz'); e = {k: torch.tensor(t[k])[None] for k in ('p', 'n')}; vae = AutoencoderKL.from_pretrained('Alpha-VLLM/Lumina-Image-2.0', subfolder='vae', torch_dtype=torch.float32)
    def go(x, sg, k): return -m(x, torch.tensor([1 - sg]), e[k], torch.ones(1, e[k].shape[1], dtype=torch.bool), return_dict=False)[0]
    for name, cfg, until in (('cfg', 4., 1.), ('half', 4., .5), ('plain', 1., 1.)):
        x = torch.randn((1, 16, 64, 64), generator=torch.Generator('cpu').manual_seed(P['seed'])); S = P['sigmas']; t0 = time.time()
        for i in range(len(S) - 1):
            v = go(x, S[i], 'p')
            if cfg > 1 and i < until * (len(S) - 1): u = go(x, S[i], 'n'); v = u + cfg * (v - u)
            x = x + (S[i + 1] - S[i]) * v
        np.save('%s/ref-%s.npy' % (W, name), x.numpy()); y = vae.decode(x / vae.config.scaling_factor + vae.config.shift_factor).sample[0].clamp(-1, 1)
        Image.fromarray(((y + 1) * 127.5).round().byte().permute(1, 2, 0).numpy()).save('%s/ref-%s.png' % (W, name)); print(name, '%.0f s' % (time.time() - t0), flush=True)
    told('the transformer')
