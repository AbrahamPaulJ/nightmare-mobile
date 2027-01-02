"""DreamLite2 Mobile as its makers publish it, in 32-bit on a processor: the pictures our engine's are held against, and the numbers on the way.

original.py <their repo> <their weights> <out>
"""
import json, sys, time
from pathlib import Path

import torch
from PIL import Image
from safetensors.torch import save_file

sys.path.insert(0, sys.argv[1])
from dreamlite2 import DreamLite2MobilePipeline  # noqa: E402

out = Path(sys.argv[3]); out.mkdir(parents=True, exist_ok=True)
pipe = DreamLite2MobilePipeline.from_pretrained(sys.argv[2], dtype=torch.float32, device_backend="cpu").to("cpu")

# Objects and landscapes only.
CASES = [
    ("lighthouse", "A white lighthouse on a rocky coast at sunset, waves breaking on the rocks, dramatic orange clouds", 1024, 1024, None),
    ("teapot", "A red ceramic teapot on a wooden table beside a bowl of lemons, soft window light, photo", 1024, 1024, None),
    ("sign", 'A small wooden shop sign that says "OPEN", hanging on a green door', 1024, 1024, None),
    ("village", "Anime style painting of a mountain village in spring, cherry trees, a river with a stone bridge", 1280, 768, None),
    ("lighthouse-winter", "Make it winter, with snow on the rocks and a grey sky", 1024, 1024, "lighthouse"),
    ("teapot-blue", "Change the teapot's colour to blue", 1024, 1024, "teapot"),
]
times = {}
for name, prompt, w, h, source in CASES:
    seen = {"steps": []}

    def keep(module, args, kwargs, result):
        if not seen["steps"]:
            seen["text"] = kwargs["encoder_hidden_states"].clone()
            seen["noise"] = kwargs["hidden_states"].clone()
            if kwargs.get("ref_latents"):
                seen["reference"] = kwargs["ref_latents"]["latents"][0].clone()
        seen["steps"].append((kwargs["timestep"].clone(), kwargs["hidden_states"].clone(), result[0].clone()))

    hook = pipe.transformer.register_forward_hook(keep, with_kwargs=True)
    t = time.time()
    picture = pipe(
        prompt=prompt, width=w, height=h, generator=torch.Generator().manual_seed(42),
        image=Image.open(out / f"{source}.png").convert("RGB") if source else None,
    )[0]
    times[name] = round(time.time() - t, 1)
    hook.remove()
    picture.save(out / f"{name}.png")
    numbers = {k: seen[k].contiguous() for k in ("text", "noise", "reference") if k in seen}
    for i, (ts, x, v) in enumerate(seen["steps"]):
        numbers |= {f"t{i}": ts.contiguous(), f"x{i}": x.contiguous(), f"v{i}": v.contiguous()}
    save_file(numbers, str(out / f"{name}.safetensors"))
    print(name, picture.size, times[name], "s, timesteps", [round(float(s[0]), 3) for s in seen["steps"]], "text", tuple(numbers["text"].shape), flush=True)
(out / "cases.json").write_text(json.dumps([dict(name=n, prompt=p, width=w, height=h, source=s, seconds=times[n]) for n, p, w, h, s in CASES], indent=1))
