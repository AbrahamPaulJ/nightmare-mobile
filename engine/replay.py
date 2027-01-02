#!/usr/bin/env python3
"""In the place of the GPU program: gives back the answers the engine itself once calculated, after a look at whether it was asked the same thing.
replay.py FOLDER [same|other|error|silent|gone]"""
import os, sys, time
ref, how = sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else 'same'
say = lambda s: (sys.stdout.write(s + '\n'), sys.stdout.flush())
rd = lambda p: open(p, 'rb').read()
open(os.path.join(ref, 'pid'), 'w').write(str(os.getpid()))
say('ready another' if how == 'other' else 'ready replay'); call = 0
for line in sys.stdin:
    line = line.strip()
    if line == 'quit': break
    if not line.startswith('dit '): continue
    if call == 1 and how == 'error': say('error memory: only 812 MB left'); sys.exit(3)
    if call == 1 and how == 'silent': time.sleep(1000)
    if call == 1 and how == 'gone': os._exit(9)
    d, n = line[4:], f'.{call}' if call else ''
    for mine, theirs in ((f'{d}/x.f32', f'latent{n}'), (f'{d}/t.f32', f'timestep{n}'), (f'{d}/text.f32', 'text')):
        a, b = rd(mine), rd(f'{ref}/{theirs}.f32')
        if a != b[:len(a)] or (theirs == 'text' and len(a) != len(b)): say(f'error asked: {theirs}{n} is not what the engine had'); sys.exit(2)
    print(f'step {call}: {rd(d + "/x.shape").decode().strip()}', file=sys.stderr, flush=True)
    open(f'{d}/out.f32', 'wb').write(rd(f'{ref}/output{n}.f32')); call += 1; say('done 1')
