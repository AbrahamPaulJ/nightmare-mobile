"""stub.py MODEL.safetensors STUB.safetensors MARK [WORD]: the model's own list of tensors with an empty body, and one more entry that says so and names the weights the GPU program has: MARK,
or of a file its length and a sum over 257 places (weights_file.h, Mark). It takes the storage
of the list alone, and of the tensors with WORD in their name, which keep their numbers."""
import json, os, struct, sys
src = open(sys.argv[1], 'rb'); n = struct.unpack('<Q', src.read(8))[0]; head = json.loads(src.read(n)); base = 8 + n
word = sys.argv[4] if len(sys.argv) > 4 else None
def mark(path):
    if not os.path.exists(path): return path
    f = open(path, 'rb'); size = os.path.getsize(path); base = 8 + struct.unpack('<Q', f.read(8))[0]; h = 1469598103934665603
    for i in range(257):
        f.seek(0 if i == 256 else base + (size - base) // 256 * i)
        for b in f.read(4096): h = (h ^ b) * 1099511628211 & (1 << 64) - 1
    return f'{size}-{h}'
end = max(v['data_offsets'][1] for k, v in head.items() if k != '__metadata__')
root = 'model.diffusion_model.' if any(k.startswith('model.diffusion_model.') for k in head) else ''
kept = [v['data_offsets'] for k, v in head.items() if word and word in k]
head[root + 'nm_stub.' + mark(sys.argv[3])] = {'dtype': 'F32', 'shape': [1], 'data_offsets': [end, end + 4]}
h = json.dumps(head, separators=(',', ':')).encode(); h += b' ' * (-len(h) % 8)
with open(sys.argv[2], 'wb') as f:
    f.write(struct.pack('<Q', len(h)) + h); f.truncate(8 + len(h) + end + 4)
    for a, b in kept: src.seek(base + a); f.seek(8 + len(h) + a); f.write(src.read(b - a))
s = os.stat(sys.argv[2]); print(f'{sys.argv[2]}: {s.st_size} bytes long, {s.st_blocks * 512} of them on the disk, {len(kept)} tensors kept, {sum(b - a for a, b in kept)} bytes')
