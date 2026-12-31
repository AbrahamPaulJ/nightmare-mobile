"""Why the photo's tokens of Krea 2's text model differ from transformers' from layer 17 on. kdiag.py <tap folder> <photo> <instruction>"""
import sys, struct, math, numpy as np, torch
from PIL import Image
tap, photo, words = sys.argv[1:4]; torch.set_grad_enabled(False)
def rd(name):
    b = open(f'{tap}/{name}.bin', 'rb').read(); n = struct.unpack_from('<i', b)[0]; d = struct.unpack_from(f'<{n}i', b, 4)
    return torch.from_numpy(np.frombuffer(b, 'f4', offset=4 + 4 * n).copy()).reshape(*d[::-1])
def db(a, b): a, b = a.double().flatten(), b.double().flatten(); return 10 * math.log10(float((a ** 2).mean()) / max(float(((a - b) ** 2).mean()), 1e-30))
im = Image.open(photo).convert('RGB'); eng = rd('context.0').reshape(-1, 12, 2560)
# the text with the photo in it, by transformers' Qwen3-VL
from transformers import AutoTokenizer, Qwen3VLForConditionalGeneration, AutoImageProcessor
Q = 'Qwen/Qwen3-VL-4B-Instruct'; tok = AutoTokenizer.from_pretrained(Q); proc = AutoImageProcessor.from_pretrained(Q)
b = min(1, 768 / max(im.size)); w2, h2 = (max(32, round(v * b / 32) * 32) for v in im.size)
g = im if im.size == (w2, h2) else im.resize((w2, h2), Image.BICUBIC); iv = proc(images=[g], return_tensors='pt'); n = int(iv['image_grid_thw'].prod()) // 4
pre = '<|im_start|>system\nDescribe the image by detailing the color, shape, size, texture, quantity, text, spatial relationships of the objects and background:<|im_end|>\n<|im_start|>user\n'
ids = tok(pre + '<|vision_start|>' + '<|image_pad|>' * n + '<|vision_end|>' + words + '<|im_end|>\n<|im_start|>assistant\n', return_tensors='pt').input_ids
te = Qwen3VLForConditionalGeneration.from_pretrained(Q, torch_dtype=torch.bfloat16, low_cpu_mem_usage=True).model.eval()
L = (2, 5, 8, 11, 14, 17, 20, 23, 26, 29, 32, 35); seen = {}
hooks = [lay.register_forward_pre_hook(lambda mod, a, k, i=i: seen.__setitem__(i, (a[0] if a else k['hidden_states']).float().clone()), with_kwargs=True) for i, lay in enumerate(te.language_model.layers)]
extra = {'mm_token_type_ids': (ids == tok.convert_tokens_to_ids('<|image_pad|>')).int()}
def run(**kw):
    try: return te(input_ids=ids, attention_mask=torch.ones_like(ids), use_cache=False, **iv, **kw)
    except TypeError as e: print('without', e); return te(input_ids=ids, attention_mask=torch.ones_like(ids), use_cache=False, **iv)

def ask(): seen.clear(); run(**extra); return torch.stack([seen[i][0, 34:] for i in L], 1)
mine = ask(); pic = (ids[0, 34:] == tok.convert_tokens_to_ids('<|image_pad|>'))
torch.manual_seed(0); iv['pixel_values'] = iv['pixel_values'] + 0.004 * torch.randn_like(iv['pixel_values']); again = ask()  # half a grey level of noise: how far the reference moves by itself
def show(name, a, b):
    print('===', name)
    for k, i in enumerate(L):
        x, y = a[:, k], b[:, k]; nx, ny = x.norm(dim=1), y.norm(dim=1); big = (nx > 5 * nx.median()) | (ny > 5 * ny.median()); cos = torch.cosine_similarity(x, y, dim=1)
        f = lambda m: f'{db(x[m], y[m]):5.1f}' if m.any() else '    -'
        print(f'  layer {i:2}: photo {f(pic)} dB, without the giant tokens {f(pic & ~big)}; words {f(~pic & ~big)}; giants left {(nx > 5 * nx.median()).nonzero().flatten().tolist()} right {(ny > 5 * ny.median()).nonzero().flatten().tolist()}; cosine of the photo tokens: median {float(cos[pic].median()):.4f}, lowest {float(cos[pic].min()):.3f}', flush=True)
show('reference (left) against the engine (right)', mine, eng); show('control: the reference against itself with half a grey level of noise', mine, again); show('control: the reference against the engine one token to the side', mine, eng.roll(1, 0))
