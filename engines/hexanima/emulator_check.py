"""Latents of real pictures for the shipped Anima and MOSS decoder contexts, and what the decoders' own PyTorch makes of them.
  emulator_check.py prep  anima|moss WEIGHTS_DIR OUTDIR PICTURE...   OUTDIR/<n>.z.f32 and <n>.ref.f32 ([3][H][W]); the last n is seeded noise
  emulator_check.py compare anima|moss REF.f32 GOT.f32 MIN_DB [PNG]  GOT is vaerun's or vaetile's output; PNG: the two side by side
WEIGHTS_DIR: anima taehv.py + taew2_1.safetensors (one 64x96 latent = 512x768 px); moss config.json + diffusion_pytorch_model.safetensors (64x64 = 512x512)."""
import os, sys
import numpy as np
from PIL import Image

mode, kind, a = sys.argv[1], sys.argv[2], sys.argv[3:]
W, H = (512, 768) if kind == "anima" else (512, 512)
if mode == "prep":
    import torch
    from safetensors.torch import load_file
    torch.set_grad_enabled(False); os.makedirs(a[1], exist_ok=True)
    pics = []
    for p in a[2:]:
        i = Image.open(p).convert("RGB"); k = max(W / i.width, H / i.height); i = i.resize((max(W, round(i.width * k)), max(H, round(i.height * k))), Image.LANCZOS)
        x = (i.width - W) // 2; pics.append(torch.from_numpy(np.asarray(i.crop((x, 0, x + W, H))).copy()).permute(2, 0, 1)[None].float() / 255)
    g = torch.Generator().manual_seed(0)
    if kind == "anima":
        sys.path.insert(0, a[0]); from taehv import TAEHV
        m = TAEHV(None); m.load_state_dict({**m.state_dict(), **{k: v.float() for k, v in load_file(a[0] + "/taew2_1.safetensors").items()}}); m.eval()
        enc = lambda x: m.encode_video(x[None].repeat(1, 4, 1, 1, 1), parallel=True, show_progress_bar=False)[0, :1]
        dec = lambda z: m.decode_video(z[None], parallel=True, show_progress_bar=False)[0, -1:]
        shape = (1, 16, 96, 64)
    else:
        from diffusers import AutoencoderKLFlux2
        m = AutoencoderKLFlux2.from_config(AutoencoderKLFlux2.load_config(a[0])); m.load_state_dict(load_file(a[0] + "/diffusion_pytorch_model.safetensors"), strict=True); m.eval()
        enc = lambda x: m.encode(x * 2 - 1).latent_dist.mode()
        dec = lambda z: m.decoder(m.post_quant_conv(z)); shape = (1, 32, 64, 64)
    zs = [enc(x) for x in pics]; zs.append(torch.randn(shape, generator=g) * (torch.cat(zs).std() if zs else 1))
    for n, z in enumerate(zs):
        assert tuple(z.shape) == shape, (tuple(z.shape), shape)
        y = dec(z); assert tuple(y.shape) == (1, 3, H, W), tuple(y.shape)
        z.numpy().astype(np.float32).tofile(f"{a[1]}/{n}.z.f32"); y.numpy().astype(np.float32).tofile(f"{a[1]}/{n}.ref.f32")
        back = f", {-10 * np.log10(float(((y - (pics[n] if kind == 'anima' else pics[n] * 2 - 1)) ** 2).mean()) / (1 if kind == 'anima' else 4)):.1f} dB against the picture it came from" if n < len(pics) else ""
        print(f"{n}: latent std {float(z.std()):.2f}, largest {float(z.abs().max()):.1f}; picture {float(y.min()):.2f} to {float(y.max()):.2f}{back}")
else:
    p01 = lambda f: np.clip(v if kind == "anima" else v / 2 + 0.5, 0, 1) if np.isfinite(v := np.fromfile(f, np.float32)).all() else sys.exit(f"{f} holds NaN or infinity")
    want, got = p01(a[0]), p01(a[1])
    if want.size != got.size or want.size != 3 * H * W: sys.exit(f"{got.size} values, expected {3 * H * W}")
    db = -10 * np.log10(max(float(((want - got) ** 2).mean()), 1e-12)); print(f"{db:.1f} dB (limit {a[2]}), largest difference {abs(want - got).max() * 255:.0f} of 255, the output runs from {got.min():.2f} to {got.max():.2f}")
    if len(a) > 3: Image.fromarray((np.concatenate([want.reshape(3, H, W), got.reshape(3, H, W)], 2).transpose(1, 2, 0) * 255).round().astype(np.uint8)).save(a[3])
    if not db >= float(a[2]): sys.exit("not the decoder's picture")
