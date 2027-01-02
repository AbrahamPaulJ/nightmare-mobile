"""stub.py MODEL.safetensors STUB.safetensors: the model's own list of tensors with an empty body, and one more entry that says so. It takes the storage of the list alone."""
import json, os, struct, sys
with open(sys.argv[1], 'rb') as f:
    n = struct.unpack('<Q', f.read(8))[0]; head = json.loads(f.read(n))
end = max(v['data_offsets'][1] for k, v in head.items() if k != '__metadata__')
root = 'model.diffusion_model.' if any(k.startswith('model.diffusion_model.') for k in head) else ''
head[root + 'nm_stub'] = {'dtype': 'F32', 'shape': [1], 'data_offsets': [end, end + 4]}
h = json.dumps(head, separators=(',', ':')).encode(); h += b' ' * (-len(h) % 8)
with open(sys.argv[2], 'wb') as f: f.write(struct.pack('<Q', len(h)) + h); f.truncate(8 + len(h) + end + 4)
s = os.stat(sys.argv[2]); print(f'{sys.argv[2]}: {s.st_size} bytes long, {s.st_blocks * 512} of them on the disk')
