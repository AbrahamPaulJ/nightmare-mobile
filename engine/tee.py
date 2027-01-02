#!/usr/bin/env python3
"""Between the engine and the GPU program: hands every line on, and keeps what went over at every step.  tee.py FOLDER PROGRAM ARGUMENTS..."""
import os, shutil, subprocess, sys, threading
keep, call = sys.argv[1], [0]
p = subprocess.Popen(sys.argv[2:], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, bufsize=1)
def back():
    for a in p.stdout:
        if a.startswith('done'):
            shutil.copytree(folder[0], f'{keep}/{call[0]}', dirs_exist_ok=True, ignore=lambda d, n: [x for x in n if not x.endswith(('.f32', '.shape'))]); call[0] += 1
        sys.stdout.write(a); sys.stdout.flush()
    os._exit(p.wait())
folder = ['']; threading.Thread(target=back).start()
for line in sys.stdin:
    if line.startswith('dit '): folder[0] = line[4:].strip()
    p.stdin.write(line)
p.stdin.close()
