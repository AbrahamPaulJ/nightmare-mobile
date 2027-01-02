"""Where does a MOSS-Image picture of the 8 Gen 1's route lose its fine detail: the speed-up, our rounding of it, or the decoder? HexAnima's own PyTorch
reference of the model (moss_ref.py, qwen35_ref.py; MIT) draws it with the route's sampler, and the same latents go through several decoders.
  moss_detail.py words  LLM.gguf TOKENIZER OUTDIR                     the prompts' embeddings
  moss_detail.py draw   DIT.gguf LORADIR WORDS.f32 WAY OUT.npz        WAY now | fixed | full: the speed-up at 0.7 as the packs have it, 0.7 and 1.0 with B x 8, A / 8
  moss_detail.py decode IN.npz SMALLDIR FULLDIR PREVIEW.bin OUTDIR    pictures and how much fine detail each has
  moss_detail.py crop   IN.npz SMALLDIR OUTDIR                        a 512 x 512 piece of the last latent and the small decoder's answer, for the emulated NPU
Run with HexAnima's moss/ folder on PYTHONPATH. Not in here: the NPU's 16-bit sums."""
import os, sys
import numpy as np, torch
torch.set_grad_enabled(False); H, W, SEED = 768, 512, 1809
PROMPTS = {
    "wool": "A close-up photograph of a folded hand-knitted wool blanket in cream and rust red on a wooden bench, every strand and stitch visible, soft window light",
    "fox": "A close-up photograph of a red fox sleeping in dry grass, fine fur with single hairs visible, morning light, sharp focus",
    "shop": "A photograph of a small old bookshop front, a painted wooden sign above the window reads \"MOON LANE BOOKS\", brick wall, stacks of books behind the glass",
}
mode, a = sys.argv[1], sys.argv[2:]
def q8(m):   # HexAnima's tiles: one fp16 scale for 32 inputs, never under 6.2e-5
    m = m.half().float().reshape(m.shape[0], -1, 32); s = (m.abs().amax(2, keepdim=True) / 127).clamp(min=6.2e-5).half().float()
    return ((m / s).round().clamp(-127, 127) * s).reshape(m.shape[0], -1)
if mode == "words":
    from qwen35_ref import Q, encode
    from tokenizers import Tokenizer
    tok = Tokenizer.from_file(a[1]); q = Q(a[0])
    for n, p in PROMPTS.items():
        ids = tok.encode("<|im_start|>user\n" + p + "<|im_end|>\n<|im_start|>assistant\n<think>\n", add_special_tokens=False).ids
        h = encode(q, ids); assert h.isfinite().all(); h.numpy().astype(np.float32).tofile(f"{a[2]}/{n}.f32"); print(n, len(ids), "tokens", flush=True)
elif mode == "draw":
    import time
    from moss_ref import W as Weights, dit_forward
    from safetensors import safe_open
    g0 = Weights(a[0]); small = {}
    def g(n):   # the large block matrices are read anew each time, they do not fit
        if "layers." in n and ".proj." in n: return g0(n)
        if n not in small: small[n] = g0(n)
        return small[n]
    f = safe_open(a[1] + "/lora_latest.safetensors", "pt"); tp = safe_open(a[1] + "/time_embedding.safetensors", "pt"); ds = safe_open(a[1] + "/dataspace.safetensors", "pt")
    strength = 1.0 if a[3] == "full" else 0.7; shift = 1 if a[3] == "now" else 8; halves = {}; lost = []
    for i in range(42):
        for n in ("q", "k", "v", "o", "ffn_up_gate", "ffn_down"):
            k = f"diffusion_model.layers.{i}.proj.{n}."; A = f.get_tensor(k + "lora_down.weight").float(); B = f.get_tensor(k + "lora_up.weight").float() * (float(f.get_tensor(k + "alpha")) / A.shape[0] * strength)
            a8, b8 = q8(A / shift), q8(B * shift); halves[i, n] = (a8, b8, 1.0)
            x = torch.randn(16, A.shape[1], generator=torch.Generator().manual_seed(1)); w = x @ A.T @ B.T; lost.append(float((x @ a8.T @ b8.T - w).norm() / w.norm()))
    print(f"{a[3]}: strength {strength}, {100 * np.mean(lost):.1f} % of the speed-up lost on average, {100 * max(lost):.1f} % at most", flush=True)
    Q, codes = ds.get_tensor("latent_mix.Q").float(), ds.get_tensor("step_codes").float(); words = torch.from_numpy(np.fromfile(a[2], np.float32)).view(-1, 4096)
    z = torch.randn(128, H // 16, W // 16, generator=torch.Generator().manual_seed(SEED)); x0 = torch.zeros_like(z); out = {}
    for s in range(8):
        t = time.time(); v = dit_forward(z + torch.einsum("oc,chw->ohw", Q, x0), codes[s], words, g, lambda i, n: halves[i, n], tp); x0 = z - v; assert x0.isfinite().all()
        out[f"x{s + 1}"] = x0.numpy(); print(f"step {s + 1}: {time.time() - t:.0f} s, |x0| {float(x0.abs().mean()):.3f}", flush=True)
    np.savez(a[4], **out)
else:
    from diffusers import AutoencoderKLFlux2
    from safetensors.torch import load_file
    from PIL import Image
    def vae(d):
        m = AutoencoderKLFlux2.from_config(AutoencoderKLFlux2.load_config(d)); m.load_state_dict(load_file(d + "/diffusion_pytorch_model.safetensors"), strict=True); return m.eval()
    d = np.load(a[0]); m = vae(a[1])
    def unpack(x):
        x = torch.from_numpy(x)[None]; x = x * (m.bn.running_var + m.config.batch_norm_eps).sqrt().view(1, -1, 1, 1) + m.bn.running_mean.view(1, -1, 1, 1); _, c, h, w = x.shape
        return x.reshape(1, c // 4, 2, 2, h, w).permute(0, 1, 4, 2, 5, 3).reshape(1, c // 4, 2 * h, 2 * w)
    dec = lambda m, z: m.decoder(m.post_quant_conv(z))
    if mode == "crop":
        z = unpack(d["x8"])[:, :, 16:80, :64].contiguous(); os.makedirs(a[2], exist_ok=True)
        z.numpy().astype(np.float32).tofile(a[2] + "/0.z.f32"); dec(m, z).numpy().astype(np.float32).tofile(a[2] + "/0.ref.f32"); sys.exit()
    full = vae(a[2]); b = open(a[3], "rb").read(); C, B, passes = np.frombuffer(b, np.int32, 3); k = 3 * B * B; M = np.frombuffer(b, np.float32, C * k, 12).reshape(C, k); bias = np.frombuffer(b, np.float32, k, 12 + 4 * C * k)
    def preview(z):   # HexAnima's Preview.java
        y = torch.from_numpy((z[0].permute(1, 2, 0).numpy() @ M + bias)); h, w, _ = y.shape; y = y.reshape(h, w, B, B, 3).permute(4, 0, 2, 1, 3).reshape(1, 3, h * B, w * B)
        f = torch.tensor([1., 2., 1.]) / 4
        for _ in range(passes): y = torch.nn.functional.conv2d(torch.nn.functional.pad(y, (1, 1, 1, 1), "replicate"), (f[:, None] * f).expand(3, 1, 3, 3), groups=3)
        return y if B == 8 else torch.nn.functional.interpolate(y, size=(8 * h, 8 * w), mode="bilinear")
    def fine(y):   # the spread of what a blur of 1 px (finest) and of 3 px (fine) takes away, in 255ths
        g = y.clamp(-1, 1).mean(1, keepdim=True) * 127.5; o = []
        for s in (1., 3.):
            r = torch.arange(-int(4 * s), int(4 * s) + 1).float(); e = torch.exp(-r * r / 2 / s / s); e /= e.sum(); p = len(r) // 2; t = torch.nn.functional.pad(g, (p,) * 4, "reflect")
            o.append(float((g - torch.nn.functional.conv2d(torch.nn.functional.conv2d(t, e[None, None, None]), e[None, None, :, None])).std()))
        return o
    os.makedirs(a[4], exist_ok=True); name = os.path.basename(a[0])[:-4]
    for s in (1, 2, 4, 6, 7, 8):
        z = unpack(d[f"x{s}"])
        for n, y in (("small", dec(m, z)), ("full", dec(full, z)), ("preview", preview(z))):
            f1, f3 = fine(y); print(f"{name} step {s} {n:8s} finest {f1:5.2f} fine {f3:5.2f}", flush=True)
            Image.fromarray(((y[0].clamp(-1, 1).permute(1, 2, 0).numpy() + 1) * 127.5).round().astype(np.uint8)).save(f"{a[4]}/{name}-{s}-{n}.png")
