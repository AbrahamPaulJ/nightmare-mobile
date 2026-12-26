"""The author's control branch (torch, CPU) against the engine's dump of its first step: the same input, text and files.
oracle.py text | oracle.py compare <strength> <dump folder>
The text comes from ComfyUI's encoder, the model and the branch from the author's own training code. The control: without the
branch, and at another strength, torch must be further away than the engine is."""
import os, sys
import numpy as np, torch
args = sys.argv[1:]; sys.argv = ['oracle']; W = os.environ['WORK']; HERE = os.path.dirname(os.path.abspath(__file__))
CP = os.path.join(W, 'conds.pt'); H, WD = 768, 512

def near(a, b):
    a, b = a.double().flatten(), b.double().flatten()
    return float(a @ b / (a.norm() * b.norm())), float((a - b).norm() / b.norm())

def text():
    sys.path.insert(0, os.path.join(W, 'comfy'))
    import comfy.cli_args; comfy.cli_args.args.cpu = True
    import comfy.sd, comfy.utils, comfy.latent_formats
    from PIL import Image
    clip = comfy.sd.load_clip([os.path.join(W, 'te.safetensors')])
    c, extra = clip.encode_from_tokens_scheduled(clip.tokenize(open(os.path.join(HERE, 'prompt.txt')).read().strip()))[0]
    sd, meta = comfy.utils.load_torch_file(os.path.join(W, 'vae.safetensors'), return_metadata=True)
    img = torch.from_numpy(np.asarray(Image.open(os.path.join(W, 'depth.png')).convert('RGB')).astype('float32') / 255)[None]
    lat = comfy.latent_formats.Wan21().process_in(comfy.sd.VAE(sd=sd, metadata=meta).encode(img).float())
    print('text', tuple(c.shape), {k: tuple(v.shape) for k, v in extra.items() if torch.is_tensor(v)}, 'depth latent', tuple(lat.shape))
    torch.save({'c': c, 'ids': extra['t5xxl_ids'], 'w': extra['t5xxl_weights'], 'depth': lat}, CP)

def compare(strength, dump):
    sys.path.insert(0, os.path.join(W, 'author'))
    from library import anima_utils
    from networks.control_net_vace_anima import attach_vace_to_dit
    bf = torch.bfloat16
    f = lambda n: torch.from_numpy(np.fromfile(os.path.join(dump, n + '.bin'), dtype='f4').copy())
    # the author's loader knows the training names, without ComfyUI's prefix
    from safetensors.torch import load_file, save_file
    named = os.path.join(W, 'turbo-named.safetensors')
    save_file({k.removeprefix('model.diffusion_model.').removeprefix('net.'): v for k, v in load_file(os.path.join(W, 'turbo.safetensors')).items()}, named)
    dit = anima_utils.load_anima_model('cpu', named, 'torch', False, 'cpu', bf).eval()
    wrap = attach_vace_to_dit(dit, os.path.join(W, 'control.safetensors'), strength, strict_load=True); wrap.vace.to(bf).eval()
    t = torch.load(CP, weights_only=False)
    ids = t['ids'].reshape(1, -1).long(); weights = t['w'].reshape(1, -1, 1).to(bf)
    ctx = dit.llm_adapter(t['c'].to(bf), ids) * weights
    ctx = torch.nn.functional.pad(ctx, (0, 0, 0, 512 - ctx.shape[1]))
    shape = (1, 16, 1, H // 8, WD // 8); x = f('x').view(shape); control = f('control').view(shape)
    ok = True
    def line(name, a, b, limit):
        nonlocal ok; c, e = near(a, b); good = c > limit; ok = ok and good; print(f'{name:22s} cos {c:.6f} err {e:.5f}{"" if good else "   BELOW %g" % limit}'); return e
    line('depth latent', control, t['depth'], .999)
    seen = []; keep = wrap._set_hints; wrap._set_hints = lambda h: (seen.append([v.float().clone() for v in h]), keep(h))[1]
    def step(s, on=True):
        wrap.control_context_scale = s
        return wrap(x.to(bf), torch.ones(1, dtype=bf), ctx, control_latent=control.to(bf) if on else None, padding_mask=torch.zeros(1, 1, H // 8, WD // 8, dtype=bf)).float()
    want = step(strength); out = f('out')
    for i, h in enumerate(seen[0]): line(f'what block {i} adds', f(f'hint{i}'), h, .995)
    e = line(f'the step, at {strength}', out, want, .999)
    for name, other in (('without the branch', step(strength, False)), ('at another strength', step(strength - .3))):
        c, d = near(out, other); print(f'control, {name}: cos {c:.6f} err {d:.5f}'); ok = ok and d > 2 * e
    print('PARITY OK' if ok else 'PARITY FAILED'); sys.exit(not ok)

with torch.inference_mode():
    text() if args[0] == 'text' else compare(float(args[1]), args[2])
