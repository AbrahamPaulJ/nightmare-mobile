"""Anima's tiny decoder for QNN: TAEHV (taew2_1, one latent frame) z [1,16,96,64] -> [1,3,768,512], HexAnima's own NPU
decoder (github.com/ayanoby/hexanima, MIT, export/export_vae.py + export/taehv_torch.py at the pinned commit).

Their module is imported unchanged from the HexAnima checkout. Changes here: paths are arguments, the latent is a seeded
random tensor instead of their z.bin dump, their static-vs-generic check must pass (relative error under 1e-4), and the
ONNX gets ir_version 9 like export_vae_moss.py.

usage: python export_vae_anima.py HEXANIMA_EXPORT_DIR TAEW_DIR OUT.onnx
  HEXANIMA_EXPORT_DIR = <hexanima>/export (export_vae.py, taehv_torch.py); TAEW_DIR holds taew2_1.safetensors.
Writes OUT.onnx, OUT.onnx.z.bin (the latent) and OUT.onnx.ref.bin (the fp32 torch output of the static graph).
"""
import os
import sys

hx_export, taew_dir, out = sys.argv[1], sys.argv[2], sys.argv[3]
os.environ["MODELS"] = taew_dir  # taehv_torch reads $MODELS/taew2_1.safetensors at import
sys.path.insert(0, hx_export)

import torch  # noqa: E402
from export_vae import Dec  # noqa: E402
from taehv_torch import decode, load  # noqa: E402

torch.set_grad_enabled(False)
m = Dec().eval()
g = torch.Generator().manual_seed(0)
z = torch.randn(1, 16, 96, 64, generator=g)
ref = decode(load(), z)
o = m(z)
err = ((o - ref).norm() / ref.norm()).item()
print("static vs generic TAEHV: relative error %.3g, out %s, range [%.3f, %.3f]" % (err, tuple(o.shape), float(o.min()), float(o.max())))
if err > 1e-4:
    sys.exit("the static decoder does not match the generic one")
torch.onnx.export(m, z, out, input_names=["z"], output_names=["img"], opset_version=13, dynamo=False)

import onnx  # noqa: E402  (after the export: the exporter's own copy is used first)

mo = onnx.load(out)
mo.ir_version = 9
onnx.save(mo, out)
z.numpy().tofile(out + ".z.bin")
o.numpy().tofile(out + ".ref.bin")
print("wrote", out)
