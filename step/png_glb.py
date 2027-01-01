# png_glb.py IN.glb OUT.glb : the object with its pictures as PNG, which is what the painter reads
import io,json,struct,sys
from PIL import Image
b=open(sys.argv[1],'rb').read(); n=struct.unpack('<I',b[12:16])[0]; j=json.loads(b[20:20+n]); B=b[28+n:]; views=[B[v.get('byteOffset',0):v.get('byteOffset',0)+v['byteLength']] for v in j['bufferViews']]
for im in j['images']:
    o=io.BytesIO(); Image.open(io.BytesIO(views[im['bufferView']])).save(o,'PNG'); views[im['bufferView']]=o.getvalue(); im['mimeType']='image/png'
for t in j['textures']: t['source']=t.get('source',t.get('extensions',{}).get('EXT_texture_webp',{}).get('source')); t.pop('extensions',None)
for k in ('extensionsUsed','extensionsRequired'):
    j[k]=[e for e in j.get(k,[]) if 'webp' not in e]
    if not j[k]: del j[k]
out=b''
for v,d in zip(j['bufferViews'],views): v['byteOffset']=len(out); v['byteLength']=len(d); out+=d+b'\0'*(-len(d)%4)
j['buffers'][0]['byteLength']=len(out); t=json.dumps(j,separators=(',',':')).encode(); t+=b' '*(-len(t)%4)
open(sys.argv[2],'wb').write(struct.pack('<4sII',b'glTF',2,28+len(t)+len(out))+struct.pack('<II',len(t),0x4E4F534A)+t+struct.pack('<II',len(out),0x004E4942)+out)
