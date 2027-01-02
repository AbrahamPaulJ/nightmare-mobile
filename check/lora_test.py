"""LoRAs beside the rows against the same LoRAs merged into the model's full numbers before they are rounded.
lora_test.py merge MODEL.safetensors OUT.safetensors LORA=STRENGTH...
lora_test.py respell LORA.safetensors OUT.safetensors          the other spelling of the names, and an alpha that halves it
lora_test.py ways GPU_STEPS TEXT.f32 FOLDER ROWS LORA RESPELLED MODEL MERGED_ONE MERGED_ONE_ROWS SECOND_LORA      names, strengths, kept parts, and 32 bit
lora_test.py far GPU_STEPS TEXT.f32 FOLDER ROWS MODEL MERGED_ROWS|- NAME [LORA=STRENGTH...]            how far 8 bit is from the truth, for one set of LoRAs
lora_test.py sum FILE...                                                                             all sets together, against the limit
The truth is the merged model in 32 bit, never rounded. In 32 bit both ways must agree; in 8 bit the rows beside a LoRA must be as near to it as the rows are to their own model."""
import json, os, struct, subprocess, sys, time
import numpy as np

def head(path):
    with open(path, 'rb') as f: n = struct.unpack('<Q', f.read(8))[0]; h = json.loads(f.read(n))
    h.pop('__metadata__', None); return h, 8 + n
def read(path, e, base):
    with open(path, 'rb') as f: f.seek(base + e['data_offsets'][0]); b = f.read(e['data_offsets'][1] - e['data_offsets'][0])
    if e['dtype'] == 'BF16': v = (np.frombuffer(b, '<u2').astype('<u4') << 16).view('<f4')
    else: v = np.frombuffer(b, {'F16': '<f2', 'F32': '<f4'}[e['dtype']]).astype('<f4')
    return v.reshape(e['shape'])
def write(path, items):
    """items: name, dtype, shape, bytes as a function"""
    h, at = {}, 0
    size = {'F32': 4, 'BF16': 2, 'F16': 2, 'I64': 8, 'F64': 8}
    for n, t, s, _ in items: k = int(np.prod(s, dtype=np.int64)) * size[t]; h[n] = {'dtype': t, 'shape': s, 'data_offsets': [at, at + k]}; at += k
    b = json.dumps(h).encode(); b += b' ' * (-len(b) % 8)
    with open(path, 'wb') as f:
        f.write(struct.pack('<Q', len(b)) + b)
        for *_, get in items: f.write(get())
DOWN, UP = ('.lora_A.weight', '.lora_down.weight'), ('.lora_B.weight', '.lora_up.weight')
def plain(n):
    for p in ('model.', 'diffusion_model.', 'lora_unet_'): n = n.removeprefix(p)
    return n.replace('.', '_')
def layers(path):
    h, base = head(path); out = {}
    for n in h:
        for k, ends in (('down', DOWN), ('up', UP), ('alpha', ('.alpha',))):
            for e in ends:
                if n.endswith(e): out.setdefault(n[:-len(e)], {})[k] = lambda n=n: read(path, h[n], base)
    return out

if sys.argv[1] == 'merge':
    src, dst = sys.argv[2:4]; h, base = head(src); add = {}
    for a in sys.argv[4:]:
        path, s = a.rsplit('=', 1)
        for n, l in layers(path).items():
            add.setdefault(plain(n), []).append((l, float(s)))
    used = set()
    def item(n):
        e = h[n]; k = plain(n.removesuffix('.weight'))
        if k not in add:
            def raw():
                with open(src, 'rb') as f: f.seek(base + e['data_offsets'][0]); return f.read(e['data_offsets'][1] - e['data_offsets'][0])
            return n, e['dtype'], e['shape'], raw
        used.add(k)
        def sum_():
            w = read(src, e, base).astype('<f8')
            for l, s in add[k]:
                d, u = l['down']().astype('<f8'), l['up']().astype('<f8'); w += u @ d * s * (float(l['alpha']()) / d.shape[0] if 'alpha' in l else 1)
            return w.astype('<f4').tobytes()
        return n, 'F32', e['shape'], sum_
    write(dst, [item(n) for n in sorted(h, key=lambda n: h[n]['data_offsets'][0])])
    print(f'{len(used)} layers changed'); sys.exit(0 if used == set(add) else f'FAILED: not in the model: {sorted(set(add) - used)[:5]}')

if sys.argv[1] == 'respell':
    items = []
    for n, l in layers(sys.argv[2]).items():
        d, u = l['down'](), l['up'](); new = 'lora_unet_' + plain(n); a = float(l['alpha']()) if 'alpha' in l else d.shape[0]
        for end, v in (('.lora_down.weight', d), ('.lora_up.weight', u), ('.alpha', np.array(a / 2))): k = 'F64' if end == '.alpha' else 'F32'; v = v.astype('<f8' if k == 'F64' else '<f4'); items.append((new + end, k, list(v.shape), v.tobytes))
    write(sys.argv[3], items); sys.exit(0)

if sys.argv[1] == 'sum':
    far = {}
    for p in sys.argv[2:]: far.update(json.load(open(p)))
    assert set(far) == {'none', 'one', 'two', 'both'} and all(len(v) == 2 and all(len(x) == 6 for x in v) for v in far.values()), f'a set is missing: {sorted(far)}'
    gap = np.mean([np.mean(far[n][0]) - np.mean(far[n][1]) for n in ('one', 'two', 'both')]); ok = gap > -2
    print('ok    ' if ok else 'FAILED', f'in 8 bit, against that truth: beside the rows is {gap:+.1f} dB from merged and then rounded, over all'); sys.exit(0 if ok else 1)
what, new, text, tmp, rows = sys.argv[1:6]
words = np.fromfile(text, '<f4'); d = f'{tmp}/call'; os.makedirs(d, exist_ok=True); failed = []
def check(ok, what):
    print('ok    ' if ok else 'FAILED', what, flush=True)
    if not ok: failed.append(what)
class Program:
    def __init__(self, model, name, kind=None, more=()):
        self.log = f'{tmp}/{name}.log'
        self.p = subprocess.Popen([new, 'type=' + (kind or 'int8f32'), 'prio=normal', f'model={model}', 'sum=0.0625', *(['parts=4'] if kind else ['parts=2', f'store={tmp}/{os.path.basename(model)}.bin']), 'seconds=3000', *more], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=open(self.log, 'w'), text=True)
        assert self.p.stdout.readline().startswith('ready')
    def step(self, loras='', seed=1, time_=.9, wanted=True):
        np.random.default_rng(seed).standard_normal((16, 32, 32)).astype('<f4').tofile(f'{d}/x.f32'); words.tofile(f'{d}/text.f32'); np.array([time_], '<f4').tofile(f'{d}/t.f32'); open(f'{d}/x.shape', 'w').write('32 32 16\n')
        if os.path.exists(f'{d}/loras.txt'): os.remove(f'{d}/loras.txt')
        if loras: open(f'{d}/loras.txt', 'w').write(loras)
        t = time.time(); self.p.stdin.write(f'dit {d}\n'); self.p.stdin.flush(); a = self.p.stdout.readline().strip()
        if not wanted: return a
        if not a.startswith('done'): print(open(self.log).read()[-3000:]); sys.exit(f'FAILED: {a}')
        return np.fromfile(f'{d}/out.f32', '<f4')
    def end(self): self.p.stdin.close(); self.p.wait(60)
def db(want, got): return 10 * np.log10((want.astype('f8') ** 2).sum() / max(((want.astype('f8') - got) ** 2).sum(), 1e-30))
if what == 'ways':
    lora, other, full32, one32, one, second = sys.argv[6:12]
    a = Program(rows, 'rows')
    none = a.step(); full = a.step(f'1 {lora}\n'); again = a.step(f'2 {other}\n'); zero = a.step(f'0 {lora}\n'); back = a.step()
    check(back.tobytes() == none.tobytes(), 'without one again: the bytes of before'); check(zero.tobytes() == none.tobytes(), 'at strength 0: the same bytes')
    check(db(full, again) > 60, f'the other spelling, its alpha halved and twice the strength: {db(full, again):.1f} dB')
    said = a.step(f'1 {rows}\n', wanted=False); a.p.wait(60); check(said.startswith('error lora'), f'a file that is no LoRA: "{said}"')
    # Kept parts: a LoRA with the same layers and ranks takes the part of the one before, and its own numbers must be in it.
    def kept(name, model, l, used):
        p = Program(model, name, more=[f'ready={tmp}/part']); got = p.step(l); p.end(); log = open(p.log).read()
        check(log.count('kept part') == used and log.count('ready part: written') == 2 - used, f'{name}: {used} of 2 parts from their files'); return got
    p = Program(rows, 'half'); half = p.step(f'0.5 {lora}\n'); p.end()
    check(kept('kept-one', rows, f'1 {lora}\n', 0).tobytes() == full.tobytes(), 'the parts are made: the same bytes')
    check(kept('kept-half', rows, f'0.5 {lora}\n', 2).tobytes() == half.tobytes() != full.tobytes(), 'the same LoRA at half strength from those parts: its own bytes')
    check(kept('kept-none', rows, '', 0).tobytes() == none.tobytes(), 'none: other parts, and the bytes without one')
    p = Program(rows, 'second'); want = p.step(f'0.8 {second}\n'); p.end()
    check(kept('kept-second', rows, f'0.8 {second}\n', 0).tobytes() == want.tobytes() != full.tobytes(), 'a LoRA of another shape takes none of them')
    kept('kept-none-again', rows, '', 0)
    p = Program(one, 'other-model'); want = p.step(); p.end()
    check(kept('kept-model', one, '', 0).tobytes() == want.tobytes() != none.tobytes(), 'another model under the same names takes none of them')
    b = Program(full32, 'full', 'fp32'); m = Program(one32, 'one-32', 'fp32'); exact, wrong = db(m.step(), b.step(f'1 {lora}\n')), db(m.step(), b.step()); m.end()
    check(exact > 60 and wrong < 30, f'in 32 bit: beside the layers and merged into them agree to {exact:.1f} dB; control, without it: {wrong:.1f}')
    b.end(); print(f'{len(failed)} failed'); sys.exit(1 if failed else 0)
# In 8 bit: how far each way is from that truth, over several starts and times, as one input and one LoRA say little.
full32, merged_rows, name = sys.argv[6:9]; l = ''.join(f'{x.rsplit("=", 1)[1]} {x.rsplit("=", 1)[0]}\n' for x in sys.argv[9:]); points = [(s, t) for s in (1, 2, 3) for t in (.9, .4)]
def over(model, file, kind, l):
    p = Program(model, file, kind); v = [p.step(l, s, t) for s, t in points]; p.end(); return v
truth, got = over(full32, 'full', 'fp32', l), over(rows, 'rows', None, l); merged = over(merged_rows, 'merged', None, '') if merged_rows != '-' else got
far = [[float(db(w, g)) for w, g in zip(truth, x)] for x in (got, merged)]; json.dump({name: far}, open(f'{tmp}/far-{name}.json', 'w'))
print(f'{name}: beside the rows {" ".join(f"{v:.1f}" for v in far[0])}, mean {np.mean(far[0]):.1f}; merged, then rounded {" ".join(f"{v:.1f}" for v in far[1])}, mean {np.mean(far[1]):.1f} dB')
