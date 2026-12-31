# yardstick.py <folder> <text|draw>: Z-Image Turbo, which the app ships in INT8, with the same rounding as ref.py: how far one pass is off, and its 8-step picture in 32 bit and in 8.
import gc, json, os, sys, time
import numpy as np, torch
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__))); from rounding import switchable, TABLE
W, what = sys.argv[1:3]; torch.set_grad_enabled(False); R = 'Tongyi-MAI/Z-Image-Turbo'
P = json.load(open(W + '/prompts.json')); say = P['p'].split('<Prompt Start> ')[1]
if what == 'text':
    from transformers import AutoTokenizer, AutoModel
    t = AutoTokenizer.from_pretrained(R, subfolder='tokenizer'); m = AutoModel.from_pretrained(R, subfolder='text_encoder', torch_dtype=torch.bfloat16)
    s = t.apply_chat_template([{'role': 'user', 'content': say}], tokenize=False, add_generation_prompt=True, enable_thinking=True)
    h = m(**t(s, return_tensors='pt'), output_hidden_states=True).hidden_states[-2][0].float(); np.save(W + '/z.npy', h.numpy()); print('text', tuple(h.shape)); sys.exit(0)
from diffusers import ZImagePipeline, ZImageTransformer2DModel, AutoencoderKL, FlowMatchEulerDiscreteScheduler
m = ZImageTransformer2DModel.from_pretrained(R, subfolder='transformer', torch_dtype=torch.bfloat16); m.eval()
for l in m.modules():  # the big matrices stay in 16 bit in memory (12 GB), the sums are done in 32
    if not isinstance(l, torch.nn.Linear) or l.weight.numel() < 5e6:
        for q in l.parameters(recurse=False): q.data = q.data.float()
for n, q in list(m.named_parameters(recurse=False)): q.data = q.data.float()
L, use = switchable(m); print(len(L), 'linear layers', flush=True)
pipe = ZImagePipeline(transformer=m, vae=AutoencoderKL.from_pretrained(R, subfolder='vae', torch_dtype=torch.float32), text_encoder=None, tokenizer=None, scheduler=FlowMatchEulerDiscreteScheduler.from_pretrained(R, subfolder='scheduler'))
type(m).dtype = property(lambda s: torch.float32)
real, seen, table = m.forward, [], {}
def spy(x, t, c, *a, **k):
    k['return_dict'] = False
    o = real(x, t, c, *a, **k)
    if watch and len(seen) in (0, 3, 6):
        for name, how in TABLE.items():
            use.update({n: how for n in L}); d = real(x, t, c, *a, **k)[0][0]; use.clear()
            table.setdefault(name, []).append(100 * ((d - o[0][0]).pow(2).sum() / o[0][0].pow(2).sum()).sqrt().item()); print('step', len(seen) + 1, name, '%.2f %%' % table[name][-1], flush=True)
    seen.append(1); return o
m.forward = spy; e = [torch.tensor(np.load(W + '/z.npy'))]
for name, how, watch in (('z-32', None, True), ('z-k8', 'Q8_0', False), ('z-k4', 'Q4_0', False), ('z-seed', None, False)):
    seen.clear(); use.clear(); t0 = time.time()
    if how: use.update({n: TABLE[how] for n in L})
    pipe(prompt=None, prompt_embeds=e, negative_prompt_embeds=[], height=512, width=512, num_inference_steps=9, guidance_scale=0., generator=torch.Generator('cpu').manual_seed(P['seed'] + (name == 'z-seed'))).images[0].save('%s/%s.png' % (W, name)); print(name, len(seen), 'passes, %.0f s' % (time.time() - t0), flush=True)
print('## Z-Image Turbo, one pass, how far its answer is off in % of its size, at three steps')
for n, v in table.items(): print('  %-34s' % n, '  '.join('%6.2f' % a for a in v))
