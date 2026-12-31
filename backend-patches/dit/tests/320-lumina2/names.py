# names.py <the built names program> <folder>: the three name styles of public Lumina 2 LoRAs, headers alone, must all land on a tensor of the model.
import json, re, struct, subprocess, sys, urllib.parse, urllib.request
exe, W = sys.argv[1:3]; H = 'https://huggingface.co/%s/resolve/main/%s'
def get(url, a, b): return urllib.request.urlopen(urllib.request.Request(url, headers={'User-Agent': 'curl/8', 'Range': 'bytes=%d-%d' % (a, b)}), timeout=60).read()
def header(repo, file):
    u = H % (repo, urllib.parse.quote(file)); n = struct.unpack('<Q', get(u, 0, 7))[0]; h = json.loads(get(u, 8, 7 + n)); h.pop('__metadata__', None); return h
def names(l):
    open(W + '/names.txt', 'w').write('\n'.join(l) + '\n'); o = subprocess.run([exe, W + '/names.txt'], capture_output=True, text=True, check=True).stdout.split('\n')[:len(l)]; assert len(o) == len(l); return o
m = header('duongve/NetaYume-Lumina-Image-2.0', 'Unet/v4/NetaYumev4_unet.safetensors'); P = 'model.diffusion_model.'
model = {n if n.startswith(P) else P + n: v['shape'] for n, v in zip(names([k if k.startswith(P) else P + k for k in m]), m.values())}
print(len(model), 'tensors in the model'); bad = 0
for style, repo, file in (('own names', 'newgenai79/lumina2_lora', 'Art_Style_of_Hitoshi_Ashinano.safetensors'), ('underscores', 'hjhfgfxj/lumina2_lora_lab', 'lumina-step00000250.safetensors'), ('diffusers', 'shreenithi20/lumina_lora_sketch', 'my_first_lumina_lora_v1.safetensors')):
    h = header(repo, file); lost = []; ups = {}
    for a, b in zip(h, names(['lora.' + k for k in h])):
        x = re.fullmatch(r'lora\.(.+\.weight)(\.[12])?\.(lora_down|lora_up|alpha)', b)
        if not x or x[1] not in model: lost.append((a, b)); continue
        if x[3] == 'lora_down' and h[a]['shape'][1] != model[x[1]][1]: lost.append((a, b, h[a]['shape'], model[x[1]]))
        if x[3] == 'lora_up': ups[x[1]] = ups.get(x[1], 0) + h[a]['shape'][0]
    lost += [(k, v, model[k]) for k, v in ups.items() if v != model[k][0]]; bad += bool(lost) or not ups
    print('%s  %-12s %d tensors on %d weights, %d lost %s' % ('BAD' if lost or not ups else 'OK ', style, len(h), len(ups), len(lost), lost[:4]))
sys.exit(bad > 0)
