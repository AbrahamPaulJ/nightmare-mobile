"""gpu_steps against the program that draws a whole picture: the same bytes, and what happens when somebody stops it, leaves, or hands it nonsense.
steps_test.py steps|kept anima|klein GPU_STEPS WHOLE_PICTURE_PROGRAM ROWS_FILE DECODER TEXT.f32 FOLDER [STEPS]"""
import json, os, re, select, struct, subprocess, sys, time
import numpy as np

what, kind, new, old, model, decoder, text, tmp = sys.argv[1:9]  # kept: what it keeps between starts
steps = int(sys.argv[9]) if len(sys.argv) > 9 else 2
anima = kind == 'anima'
channels, cell, parts, size = (16, 2, 2, (512, 1024)) if anima else (128, 1, 5, (512, 7680))
common = ['type=int8f32', 'prio=normal', f'model={model}', 'sum=0.0625', f'parts={parts}']
os.makedirs(tmp, exist_ok=True)
words = np.fromfile(text, '<f4').reshape(size)
other = words[::-1].copy()
failed = []
def check(ok, what):
    print('ok    ' if ok else 'FAILED', what, flush=True)
    if not ok: failed.append(what)

def noise(side): return np.random.default_rng(side).standard_normal((channels, side * cell, side * cell)).astype('<f4')
def safetensors(path, parts):
    head, at = {}, 0
    for n, v in parts.items():
        head[n] = {'dtype': 'F32', 'shape': list(v.shape), 'data_offsets': [at, at + v.nbytes]}; at += v.nbytes
    h = json.dumps(head).encode(); h += b' ' * (-len(h) % 8)
    with open(path, 'wb') as f: f.write(struct.pack('<Q', len(h)) + h + b''.join(v.tobytes() for v in parts.values()))

f = np.float32
def times(tokens):
    """The same sums as in the programs, in the same 32 bits."""
    if anima:
        at = []
        for i in range(10):
            u = (f(999) - f(999) / f(9) * f(i) + f(1)) / f(1000)
            at.append(f(3) * u / (f(1) + f(2) * u))
        return at + [f(0)]
    import ctypes, ctypes.util
    m = ctypes.CDLL(ctypes.util.find_library('m')); m.expf.restype, m.expf.argtypes = ctypes.c_float, [ctypes.c_float]
    many, few = f(0.00016927) * f(tokens) + f(0.45666666), f(8.73809524e-05) * f(tokens) + f(1.89833333)
    a = (many - few) / f(190); mu = a * f(steps) + (many - f(200) * a); e = f(m.expf(mu))
    return [f(1)] + [e / (e + (f(1) / (f(1) - f(i) / f(steps)) - f(1))) for i in range(1, steps)] + [f(0)]

class Program:
    def __init__(self, name, *more):
        self.log, self.have = f'{tmp}/{name}.log', b''
        self.p = subprocess.Popen([new, *common, *more], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=open(self.log, 'w'))
    def say(self, line): self.p.stdin.write(line.encode() + b'\n'); self.p.stdin.flush()
    def line(self, seconds):
        end = time.time() + seconds
        while b'\n' not in self.have:
            if not select.select([self.p.stdout], [], [], max(0, end - time.time()))[0]: return 'nothing in time'
            b = os.read(self.p.stdout.fileno(), 4096)
            if not b: return 'closed'
            self.have += b
        l, self.have = self.have.split(b'\n', 1)
        return l.decode()
    def hand(self, z, t, txt):
        d = f'{tmp}/call'; os.makedirs(d, exist_ok=True)
        z.tofile(f'{d}/x.f32'); np.array([t], '<f4').tofile(f'{d}/t.f32'); txt.tofile(f'{d}/text.f32')
        open(f'{d}/x.shape', 'w').write(f'{z.shape[2]} {z.shape[1]} {z.shape[0]}\n')
        open(f'{d}/out.f32', 'w').write('old')  # an answer of the step before must not be taken for this one's
        return d
    def step(self, z, t, txt):
        d = self.hand(z, t, txt); self.say('dit ' + d); a = self.line(3000)
        if not a.startswith('done '): print(open(self.log).read()[-3000:]); sys.exit(f'FAILED: the answer is "{a}"')
        v = np.fromfile(f'{d}/out.f32', '<f4')
        return v.reshape(z.shape)
    def answers(self): return sum(l.startswith('output:') for l in open(self.log))
    def gone(self, seconds):
        try: return self.p.wait(seconds)
        except subprocess.TimeoutExpired: self.p.kill(); return 'still there'

side = 16
z0 = noise(side)
if what == 'steps':
    safetensors(f'{tmp}/words.st', {'noise': z0, 'text': words})
    png = ['seconds=6000', f'words={tmp}/words.st', f'decoder={decoder}', f'png={tmp}/old.png', f'save={tmp}/old.f32', f'tokens={side * side}', f'swap={tmp}/old.bin']
    run = [old, 'picture', *common, *png, 'steps=10', f'stop={steps}'] if anima else [old, *common, *png, f'steps={steps}']
    t0 = time.time()
    r = subprocess.run(run, stdout=open(f'{tmp}/old.log', 'w'), stderr=subprocess.STDOUT)
    if r.returncode: print(open(f'{tmp}/old.log').read()[-3000:]); sys.exit('FAILED: the whole picture program')
    whole = np.fromfile(f'{tmp}/old.f32', '<f4').reshape(z0.shape)
    print(f'the whole picture program: {steps} steps, {time.time() - t0:.0f} s', flush=True)

    a = Program('first', f'store={tmp}/ready.bin', 'seconds=3000')
    check(re.fullmatch(r'ready [0-9]+-[0-9]+', a.line(60)), 'it says that it can be asked, and which weights it has')
    at, z, first = times(side * side), z0.copy(), None
    for i in range(steps):
        v = a.step(z, at[i], words)
        if first is None: first = v
        z = z + (at[i + 1] - at[i]) * v
    off = np.abs(z - whole).max()
    check(z.tobytes() == whole.tobytes(), f'{steps} steps, asked for one by one: the bytes of the whole picture program (at most {off:.1e} apart)')

    before = a.answers(); d = a.hand(z0, at[0], words); a.say('dit ' + d)
    while a.answers() < before + parts - 1 and a.p.poll() is None: time.sleep(.05)
    time.sleep(1)  # into the last part
    t0 = time.time(); a.say('stop'); said = a.line(3000)
    check(said == 'stopped' and a.answers() - before == parts - 1, f'stopped in the middle of the last part: "{said}" after {time.time() - t0:.1f} s, {a.answers() - before} of {parts} parts done')
    check(not os.path.exists(f'{d}/out.f32'), 'a stopped step leaves no answer, and not the old one either')
    check(a.step(z0, at[0], words).tobytes() == first.tobytes(), 'the step after a stopped one: the same bytes as the first time')
    a.say('stop')  # comes when nothing runs
    b = a.step(z0, at[0], other)
    check(b.tobytes() != first.tobytes(), 'other words, another answer')
    check(a.step(z0, at[0], words).tobytes() == first.tobytes(), 'the first words again: the first answer again, and a late "stop" changed nothing')
    big = a.step(noise(20), at[0], words)
    check(big.shape[1] == 20 * cell and np.isfinite(big).all(), 'another size')
    check(a.step(z0, at[0], words).tobytes() == first.tobytes(), 'the first size again: the first answer again')
    d = a.hand(z0, at[0], words); a.say('dit ' + d); time.sleep(1); t0 = time.time(); a.p.stdin.close(); code = a.gone(60)
    check(code == 0 and time.time() - t0 < 10, f'nobody asks any more in the middle of a step: gone after {time.time() - t0:.1f} s, exit {code}')

    c = Program('second', f'store={tmp}/ready.bin', 'seconds=3000'); c.line(60)
    check(c.step(z0, at[0], other).tobytes() == b.tobytes(), 'a new start from the stored weights, with the other words first: the same bytes')
    check('store: written' not in open(c.log).read(), 'and the store was not written again')
    c.say('quit'); check(c.gone(20) == 0, '"quit" ends it')
    def spoil(name, change, want):
        p = Program(name, f'store={tmp}/ready.bin'); p.line(60)
        d = p.hand(z0, at[0], words); change(d); p.say('dit ' + d); said = p.line(600); code = p.gone(20)
        check(said.startswith(want) and code not in (0, 'still there') and not os.path.exists(f'{d}/out.f32'), f'{name}: "{said}", exit {code}')
    def cut(d): os.truncate(f'{d}/x.f32', z0.nbytes - 4)
    def bad(d): y = z0.copy(); y[0, 0, 0] = np.nan; y.tofile(f'{d}/x.f32')
    spoil('a latent that is cut short', cut, 'error input')
    spoil('a latent with a number that is none', bad, 'error input')
    spoil('words that are missing', lambda d: os.remove(f'{d}/text.f32'), 'error input')
    spoil('a shape the model does not have', lambda d: open(f'{d}/x.shape', 'w').write('32 32 4\n'), 'error size')
    def unknown():
        p = Program('unknown'); p.line(60); p.say('draw'); said = p.line(20); check(said.startswith('error asked') and p.gone(20) != 0, f'a line it does not know: "{said}"')
    unknown()
    p = Program('slow', f'store={tmp}/ready.bin', 'seconds=2'); p.line(60); time.sleep(4); p.say('dit ' + p.hand(z0, at[0], words)); said = p.line(60)
    check(said.startswith('error time') and p.gone(20) == 4, f'a step over its time, after a wait that did not count: "{said}"')
    p = subprocess.run([new, *common[:2], f'model={decoder}'], stdin=subprocess.DEVNULL, capture_output=True, text=True)
    check(p.stdout.startswith('error weights') and p.returncode != 0, f'a file of another model: "{p.stdout.strip()}"')
else:
    at = times(side * side); p = Program('plain', f'store={tmp}/ready.bin', 'seconds=3000'); p.line(60)
    first, big = p.step(z0, at[0], words), p.step(noise(20), at[0], words); p.say('quit'); p.gone(20)

    # Parts kept as they were ready for this GPU: the same bytes from them, and from a start that finds them cut, changed, or marked by a start that did not survive them.
    kept = [f'store={tmp}/ready.bin', f'ready={tmp}/part', 'seconds=3000']
    def with_parts(name, anew, why=''):
        p = Program(name, *kept); p.line(60); same = p.step(z0, at[0], words).tobytes() == first.tobytes(); p.say('quit'); p.gone(20); log = open(p.log).read()
        check(same and log.count('ready part: written') == anew and log.count('kept part') == parts - anew and why in log, f'{name}: the same bytes, {anew} of {parts} parts made anew')
    with_parts('parts-made', parts)
    with_parts('parts-used', 0)
    os.truncate(f'{tmp}/part.0', os.path.getsize(f'{tmp}/part.0') // 2)
    with_parts('part-cut', 1, 'the file is not whole')
    with open(f'{tmp}/part.1', 'r+b') as x: x.seek(50000); b0 = x.read(1); x.seek(50000); x.write(bytes([b0[0] ^ 1]))
    with_parts('part-changed', 1, 'the file is not whole')
    open(f'{tmp}/part.0.trying', 'w').close()
    with_parts('part-not-survived', 1, 'did not get through')
    p = Program('parts-size', *kept); p.line(60); check(p.step(noise(20), at[0], words).tobytes() == big.tobytes() and open(p.log).read().count('made for something else') == parts, 'another size takes none of them')
    p.say('quit'); p.gone(20)
    with_parts('parts-size-back', parts, 'made for something else')
    # A start that did not survive a kept part, twice in a row: none is used or kept from then on. A start that went through with all of them in between begins the count anew.
    def falls(): return int(open(f'{tmp}/part.falls').read().split()[1]) if os.path.exists(f'{tmp}/part.falls') else 0
    check(falls() == 1, 'one fall is counted, and starts that made parts anew do not take it back'); with_parts('parts-all-used', 0); check(falls() == 0, 'a start with every part from its file does')
    open(f'{tmp}/part.0.trying', 'w').close(); with_parts('fell-once', 1, 'did not get through'); open(f'{tmp}/part.0.trying', 'w').close()
    def without(name):
        p = Program(name, *kept); p.line(60); same = p.step(z0, at[0], words).tobytes() == first.tobytes(); p.say('quit'); p.gone(20); log = open(p.log).read()
        check(same and 'kept part' not in log and 'ready part: written' not in log and log.count('none is used') == parts and not any(os.path.exists(f'{tmp}/part.{k}') for k in range(parts)), f'{name}: the same bytes, no part used or kept')
    without('fell-twice'); without('fell-twice-after')
    def count(path, n):
        h = open(path).read().split()[0]; open(path, 'w').write(f'{h} {n}\n')
    check(falls() == 4, f'each picture without them is counted: {falls()}'); count(f'{tmp}/part.falls', 2 + 19); without('the-last-without')
    with_parts('parts-tried-again', parts); with_parts('parts-trusted-again', 0); check(falls() == 0, 'after twenty pictures without them they are kept and used again')
    p = Program('killed', *kept); p.line(60); d = p.hand(z0, at[0], words); before = p.answers(); p.say('dit ' + d)
    for _ in range(6000):
        if os.path.exists(f'{tmp}/part.0.trying') or p.p.poll() is not None: break
        time.sleep(.005)
    p.p.kill(); p.p.wait(); check(os.path.exists(f'{tmp}/part.0.trying'), 'killed with a part in use: its mark stays'); with_parts('after-the-kill', 1, 'did not get through')
    p = Program('left', *kept); p.line(60); p.say('dit ' + p.hand(z0, at[0], words))
    for _ in range(6000):
        if os.path.exists(f'{tmp}/part.0.trying') or p.p.poll() is not None: break
        time.sleep(.005)
    p.p.stdin.close(); p.gone(60); check(not any(os.path.exists(f'{tmp}/part.{k}.trying') for k in range(parts)), 'an end of its own choice leaves no mark')

    # The driver's programs, kept the same way. ⚠ A mark beside them that an ordinary end leaves would take them away at the next start, and for a long time after the third.
    K = f'{tmp}/kernels.bin'; mark, sum_ = K + '.trying', K + '.falls'
    def kernels(name, want, *more):
        p = Program(name, f'store={tmp}/ready.bin', f'kernels={K}', 'seconds=3000', *more); p.line(60); same = p.step(z0, at[0], words).tobytes() == first.tobytes(); p.say('quit'); p.gone(20); log = open(p.log).read()
        check(same and want in log and not os.path.exists(mark), f'{name}: the same bytes, "{want}", no mark')
    def start(name, *more):
        p = Program(name, f'store={tmp}/ready.bin', f'kernels={K}', 'seconds=3000', *more); p.line(60); check(os.path.exists(mark), f'{name}: marked while they are first used'); return p
    def unharmed(name): check(not os.path.exists(mark) and not os.path.exists(sum_) and os.path.exists(K), f'{name}: no mark, nothing counted, the file is still there')
    kernels('kernels-made', 'kernels: written'); kernels('kernels-used', ', 0 built')
    p = start('quit-at-once'); p.say('quit'); p.gone(20); unharmed('ended before the first step')
    for i in range(3):
        p = start(f'cancel-{i}'); p.say('dit ' + p.hand(z0, at[0], words)); time.sleep(1); p.say('stop'); said = p.line(3000); p.say('quit'); p.gone(20); check(said == 'stopped', f'cancelled in the first step: "{said}"')
    unharmed('cancelled three times')
    p = start('refused-lora'); d = p.hand(z0, at[0], words); open(f'{d}/loras.txt', 'w').write(f'1 {text}\n'); p.say('dit ' + d); said = p.line(600); p.gone(20); os.remove(f'{d}/loras.txt'); check(said.startswith('error lora'), f'a LoRA it cannot read: "{said}"'); unharmed('after it')
    kernels('kernels-still-used', ', 0 built')
    p = start('kernels-killed'); p.p.kill(); p.p.wait(); check(os.path.exists(mark), 'killed: the mark stays'); kernels('kernels-after-the-kill', 'did not get through')
    for i in (2, 3): open(mark, 'w').close(); kernels(f'kernels-fell-{i}', 'did not get through')
    check(not os.path.exists(K), 'after the third none are kept'); kernels('kernels-given-up', 'none are kept')
    count(sum_, 3 + 19); kernels('kernels-the-last-without', 'none are kept'); kernels('kernels-tried-again', 'kernels: written'); kernels('kernels-trusted-again', ', 0 built'); check(not os.path.exists(sum_), 'the count begins anew')
    open(sum_, 'w').write('1234567 3\n'); os.remove(K); kernels('another-program-fell', 'kernels: written'); os.remove(sum_)
    # An answer that is no picture, here from a picture and words far too large (Anima's norms bring a picture alone back into bounds): what was kept is not called good, and goes.
    huge = lambda v: (v / np.abs(v).max() * 1e38).astype('<f4')
    with_parts('parts-before-it', 0)
    p = Program('no-picture', *kept, f'kernels={K}'); p.line(60); d = p.hand(huge(z0), at[0], huge(words)); p.say('dit ' + d); said = p.line(3000); code = p.gone(20)
    check(said.startswith('error the answer') and code == 2, f'an answer that is no picture: "{said}", exit {code}')
    check(not any(os.path.exists(f'{tmp}/part.{k}') or os.path.exists(f'{tmp}/part.{k}.trying') for k in range(parts)) and not os.path.exists(K) and not os.path.exists(mark) and falls() == 1, 'the kept parts and programs that had a part in it are gone, and it is counted once')
    count(f'{tmp}/part.falls', 0); p = Program('no-picture-again', *kept); p.line(60); p.say('dit ' + p.hand(huge(z0), at[0], huge(words))); p.line(3000); p.gone(20)
    check(not any(os.path.exists(f'{tmp}/part.{k}') for k in range(parts)) and falls() == 0, 'parts made in a start that drew no picture are not kept, and nothing is counted')
    kernels('after-it', 'kernels: written'); os.remove(K)
print(f'{len(failed)} failed')
sys.exit(1 if failed else 0)
