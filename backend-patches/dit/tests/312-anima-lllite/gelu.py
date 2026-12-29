"""Is it the GELU? ComfyUI with the exact curve (as published) and with the approximate one (as ggml has it), against the engine; and how far ComfyUI's own picture moves between the two."""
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
    clip = comfy.sd.load_clip([p('te.safetensors')], model_options={'dtype': dtype}); enc = lambda t: clip.encode_from_tokens_scheduled(clip.tokenize(t)); return enc(globals()["text"]), enc('')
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
def curve(m, how):
    n = 0
    for x in m.model.modules():
        if isinstance(x, torch.nn.GELU): x.approximate = how; n += 1
    return n
def draw(model, c, net):
    m = Apply().apply(model.clone(), 'pose.safetensors', body, S, 0., 1., True)[0] if net else model.clone()
    o = comfy.sample.sample(m, noise, 8, 1., 'euler', 'simple', c[0], c[1], torch.zeros_like(noise), denoise=1., seed=0)
    return (vae.decode(o).reshape(h, w, 3).clamp(0, 1) * 255).round().numpy()
apart = lambda a, b: f'mean difference {np.abs(a - b).mean():.2f} of 255, {100 * (np.abs(a - b).max(2) > 16).mean():.1f} % of the pixels by more than 16'
say = lambda t: print('GELU ' + t, flush=True)
OTHER = '1boy, solo, adult, broad shoulders, muscular, short black hair, beard, orange work jacket, blue trousers, brown boots, full body, standing, harbor, day, masterpiece, best quality'
with torch.inference_mode():
    texts = {'first prompt': cond(torch.float32)}; clean = text; text = OTHER; texts['second prompt'] = cond(torch.float32); text = clean
    sd, meta = comfy.utils.load_torch_file(p('vae.safetensors'), return_metadata=True); vae = comfy.sd.VAE(sd=sd, metadata=meta)
    m = comfy.sd.load_diffusion_model(p('turbo.safetensors'), model_options={'dtype': torch.float32}); c = texts['first prompt']; V = {}
    for how in ('none', 'tanh'):
        n = curve(m, how); say(f'{n} GELU modules set to {how}'); assert n
        for net in (0, 1): V[how, net] = first(m, c, net)
    for net, d in ((0, 'zero'), (1, 'usual')):
        for how, t in (('none', 'exact'), ('tanh', 'approximate')): say(f'first step, {"with" if net else "without"} the net: the engine is {far(E[d], V[how, net]):.5f} from ComfyUI with the {t} GELU')
        say(f'first step, {"with" if net else "without"} the net: ComfyUI approximate is {far(V["tanh", net], V["none", net]):.5f} from ComfyUI exact')
    G = {}
    for name, c in texts.items():
        for how in ('none', 'tanh'): curve(m, how); G[name, how] = draw(m, c, 0)
        say(f'picture without a net, {name}: ComfyUI exact against approximate, ' + apart(G[name, 'none'], G[name, 'tanh']))
        Image.fromarray(np.concatenate([G[name, 'none'], G[name, 'tanh']], 1).astype('u1')).save(p('out/' + name.split()[0] + '.jpg'), quality=93)
    ours = np.asarray(Image.open(p('full.png')).convert('RGB')).astype('f4'); N = {}
    for how, t in (('none', 'exact'), ('tanh', 'approximate')): curve(m, how); N[how] = draw(m, texts['first prompt'], 1); say(f'picture with the net at {S}: the engine against ComfyUI {t}, ' + apart(ours, N[how]))
    Image.fromarray(np.concatenate([ours, N['tanh'], N['none']], 1).astype('u1')).save(p('out/net.jpg'), quality=93)
say('done')
