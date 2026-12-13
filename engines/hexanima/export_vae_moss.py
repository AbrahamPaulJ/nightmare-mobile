"""FLUX.2 small decoder tile for QNN: z [1,32,T,TW] -> [1,3,8T,8TW]  (post_quant_conv + decoder; the BatchNorm
de-normalisation and the 2x2 unpatchify of the latent stay on the host, in mossrun).

Derived from moss/export_vae_moss.py of HexAnima (github.com/ayanoby/hexanima, MIT, commit 12b51a78). Changes: the vae
directory is an argument, the state dict is loaded strictly (a missing or unexpected key stops the job), the reference
output is optional, and the legacy exporter's ONNX gets ir_version 9 here (HexAnima did it in a second step).

usage: python export_vae_moss.py VAE_DIR OUT.onnx T [TW]
  VAE_DIR holds config.json (black-forest-labs/FLUX.2-small-decoder) and diffusion_pytorch_model.safetensors
  (MOSS-VAE.safetensors, the same weights).  T = latent tile height (64 = a 512 px tile).
env NOREF=1 skips the fp32 reference run.
"""
import os
import sys

import torch
from diffusers import AutoencoderKLFlux2
from safetensors.torch import load_file

vae_dir, out, T = sys.argv[1], sys.argv[2], int(sys.argv[3])
TW = int(sys.argv[4]) if len(sys.argv) > 4 else T

vae = AutoencoderKLFlux2.from_config(AutoencoderKLFlux2.load_config(vae_dir))
sd = load_file(os.path.join(vae_dir, "diffusion_pytorch_model.safetensors"))
res = vae.load_state_dict(sd, strict=False)
print("state dict: %d tensors in the file, missing %d, unexpected %d" % (len(sd), len(res.missing_keys), len(res.unexpected_keys)))
for k in res.missing_keys[:10]:
    print("  missing   ", k)
for k in res.unexpected_keys[:10]:
    print("  unexpected", k)
if res.missing_keys or res.unexpected_keys:
    sys.exit("state dict does not match the config")
vae = vae.to(torch.float32).eval()


class D(torch.nn.Module):
    def __init__(s, v):
        super().__init__()
        s.pq = v.post_quant_conv
        s.dec = v.decoder

    def forward(s, z):
        return s.dec(s.pq(z))


m = D(vae).eval()
torch.manual_seed(0)
z = torch.randn(1, 32, T, TW)
if not os.environ.get("NOREF"):
    with torch.no_grad():
        ref = m(z)
    print("out", tuple(ref.shape), float(ref.abs().max()))
torch.onnx.export(m, z, out, input_names=["z"], output_names=["img"], opset_version=17, dynamo=False)

import onnx  # after the export: the exporter's own copy is used first

mo = onnx.load(out)
mo.ir_version = 9
onnx.save(mo, out)
z.numpy().tofile(out + ".z.bin")
if not os.environ.get("NOREF"):
    ref.numpy().tofile(out + ".ref.bin")
print("wrote", out, os.path.getsize(out), "bytes, ir_version 9, opset", [o.version for o in mo.opset_import])
