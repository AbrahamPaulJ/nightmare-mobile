"""The engine against ComfyUI with kohya-ss's own node (ComfyUI-Anima-LLLite, Apache-2.0), from the engine's own noise.
parity.py DUMP ENGINE.png STEPS SCENE POSE      strengths; 0 leaves a net out. In $WORK: the weights, scene.png, mask.png, body.png, comfy/, nodes/lllite
Two things are compared: what the model says in the first step, and the finished picture. The control: without the nets, and with either one
alone, ComfyUI must be further from itself than the engine is from it. The two in the other order are printed only."""
import importlib, os, sys
import numpy as np, torch
from PIL import Image
dump, picture, steps, s_scene, s_pose = sys.argv[1], sys.argv[2], int(sys.argv[3]), float(sys.argv[4]), float(sys.argv[5])
HERE = os.path.dirname(os.path.abspath(__file__)); W = os.environ['WORK']; sys.argv = ['parity']
sys.path[:0] = [os.path.join(W, 'comfy'), os.path.join(W, 'nodes')]
import comfy.cli_args; comfy.cli_args.args.cpu = True
import comfy.sd, comfy.utils, comfy.sample, folder_paths
folder_paths.add_model_folder_path('controlnet', W)
Apply = importlib.import_module('lllite.nodes').AnimaLLLiteApply_sdscripts

p = lambda n: os.path.join(W, n)
img = lambda n: torch.from_numpy(np.asarray(Image.open(p(n)).convert('RGB')).astype('f4') / 255)[None]
scene, body, mask = img('scene.png'), img('body.png'), img('mask.png')[..., 0]
h, w = mask.shape[1:]
raw = lambda n: torch.from_numpy(np.fromfile(os.path.join(dump, n + '.bin'), dtype='f4').copy()).view(1, 16, 1, h // 8, w // 8)
noise, said = raw('x'), raw('out')
clip = comfy.sd.load_clip([p('te.safetensors')])
enc = lambda t: clip.encode_from_tokens_scheduled(clip.tokenize(t))
pos, neg = enc(open(os.path.join(HERE, 'prompt.txt')).read().strip()), enc('')
sd, meta = comfy.utils.load_torch_file(p('vae.safetensors'), return_metadata=True)
vae = comfy.sd.VAE(sd=sd, metadata=meta); latent = vae.encode(scene)
base = comfy.sd.load_diffusion_model(p('turbo.safetensors'), model_options={'dtype': torch.float32})
hole = mask[:, 4::8, 4::8][:, None]
first = []
nudge = [0., None]  # the same small error, by chance, put into each of ComfyUI's own steps

def look(apply_model, a):  # the innermost wrapper: the model's own words
    out = apply_model(a['input'], a['timestep'], **a['c'])
    if not first:
        t = a['timestep'].view(-1, 1, 1, 1, 1); first.append((a['input'].clone(), ((a['input'] - out) / t).clone(), float(a['timestep'][0])))
    if nudge[0]:
        v = a['input'] - out; r = torch.randn(v.shape, generator=nudge[1]); out = out + r * (nudge[0] * v.norm() / r.norm())
    return out

def run(order, n):
    m = base.clone(); m.set_model_unet_function_wrapper(look)
    for net in order:
        if net == 'scene' and s_scene: m = Apply().apply(m, 'scene.safetensors', scene, s_scene, 0., 1., True, mask)[0]
        if net == 'pose' and s_pose: m = Apply().apply(m, 'pose.safetensors', body, s_pose, 0., 1., True)[0]
    first.clear()
    class Enough(Exception): pass
    def stop(i, x0, x, total):
        if n == 1: raise Enough
    out = None
    try: out = comfy.sample.sample(m, noise, steps, 1., 'euler', 'simple', pos, neg, latent, denoise=1., noise_mask=hole if s_scene else None, callback=stop, seed=0)
    except Enough: pass
    return first[0], out

far = lambda a, b: float((a.double() - b.double()).norm() / b.double().norm())
ok = True
with torch.inference_mode():
    (x, v, sigma), out = run(('scene', 'pose'), steps)
    e = far(said, v); print(f'the first call: sigma {sigma:.4f}, input error {far(noise, x):.6f}, output error {e:.5f}'); ok &= far(noise, x) < 1e-3 and e < .06
    tests = {'without the nets': ()}
    if s_scene and s_pose: tests.update({'the other order': ('pose', 'scene'), 'the scene net alone': ('scene',), 'the pose net alone': ('pose',)})
    for name, order in tests.items():
        d = far(run(order, 1)[0][1], v); print(f'control, {name}: ComfyUI is {d:.5f} from itself'); ok &= d > e or name == 'the other order'
    if not s_scene:  # nothing holds the rest of the picture here: how far does ComfyUI's own picture move for an error as small as ours
        nudge[:] = [e, torch.Generator().manual_seed(1)]; moved = (vae.decode(run(('pose',), steps)[1]).reshape(h, w, 3).clamp(0, 1) * 255).round().numpy(); nudge[0] = 0.
    got = (vae.decode(out).reshape(h, w, 3).clamp(0, 1) * 255).round().numpy()
a = np.asarray(Image.open(picture).convert('RGB')).astype('f4'); d = np.abs(a - got).mean(2); m = mask[0].numpy() > .5
print(f'the picture, 0 to 255: mean difference {d.mean():.2f}, in the hole {d[m].mean():.2f}, around it {d[~m].mean():.2f}')
ok &= d.mean() < 12
if not s_scene: print(f'control, ComfyUI against itself with an error of {e:.5f} in each step: mean difference {np.abs(moved - got).mean():.2f}')
Image.fromarray(np.concatenate([img('scene.png')[0].numpy() * 255, img('body.png')[0].numpy() * 255, a, got] + ([] if s_scene else [moved]), 1).astype('u1')).save(picture + '.look.jpg', quality=92)
print('PARITY OK' if ok else 'PARITY FAILED'); sys.exit(not ok)
