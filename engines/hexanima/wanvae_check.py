"""What wanvae.cpp must return, from TAEHV itself (github.com/madebyollin/taehv, MIT).
  wanvae_check.py tile LATENTS.f32 H W S OUT.f32               the first S x S tile, mirrored where the frame is smaller (for export_vae_wan.py)
  wanvae_check.py cut LATENTS.f32 H W T OUT.f32 [turn]         the first T latent frames, turned to portrait with "turn"
  wanvae_check.py compare TAEHV_DIR LATENTS.f32 H W PICTURES.u8 MIN_DB   the runner's pictures against a decode of the whole frame
LATENTS: float32 [48,T,H,W]. PICTURES: u8 [4T-3][3][16H][16W]."""
import sys
import numpy as np

mode, a = sys.argv[1], sys.argv[2:]
if mode == "tile":
    H, W, S = map(int, a[1:4]); z = np.fromfile(a[0], np.float32).reshape(48, -1, H, W)
    mir = lambda L: [min(max(2 * L - 2 - i if i >= L else i, 0), L - 1) for i in range(S)]
    z[:, :, mir(H)][:, :, :, mir(W)].astype(np.float32).tofile(a[4])
elif mode == "cut":
    H, W, T = map(int, a[1:4]); z = np.fromfile(a[0], np.float32).reshape(48, -1, H, W)[:, :T]
    (z.transpose(0, 1, 3, 2) if a[5:] == ["turn"] else z).astype(np.float32).copy(order="C").tofile(a[4])
else:
    import torch
    from safetensors.torch import load_file
    sys.path.insert(0, a[0])
    from taehv import TAEHV  # noqa: E402
    H, W = int(a[2]), int(a[3]); z = torch.from_numpy(np.fromfile(a[1], np.float32)).reshape(48, -1, H, W)
    m = TAEHV(None, patch_size=2, latent_channels=48); m.load_state_dict({**m.state_dict(), **{k: v.float() for k, v in load_file(a[0] + "/taew2_2.safetensors").items()}})
    with torch.no_grad(): want = m.eval().decode_video(z.permute(1, 0, 2, 3)[None], parallel=False, show_progress_bar=False)[0].clamp(0, 1).numpy()
    got = np.fromfile(a[4], np.uint8)
    if got.size != want.size: sys.exit(f"{got.size} values, expected {want.size}")
    d = got.reshape(want.shape) / 255.0 - want; db = [-10 * np.log10(max(float((f * f).mean()), 1e-12)) for f in d]
    print("each picture, dB:", " ".join(f"{x:.1f}" for x in db)); print(f"lowest {min(db):.1f} dB (limit {a[5]}), largest difference {abs(d).max() * 255:.0f} of 255")
    if not min(db) >= float(a[5]): sys.exit("the runner's pictures are wrong")
