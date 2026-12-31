# layers.py <reference file> <file>...: how far each layer's numbers are from the reference's
import sys,numpy as np
def rd(p):
    b=open(p,'rb').read(); i=0; d={}
    while i<len(b):
        j=b.index(b'\n',i); n,c=b[i:j].decode().split(); c=int(c); d[n]=np.frombuffer(b[j+1:j+1+4*c],'f4').astype('f8'); i=j+1+4*c
    return d
a=rd(sys.argv[1])
key=lambda n:(0 if n[:3]=='in_' else 1 if n in('after_input_layer','t_emb_mod') else 2 if n[:4]=='blk0' else 3 if 'block' in n else 4, int(''.join(ch for ch in n if ch.isdigit()) or 0), n)
for p in sys.argv[2:]:
    b=rd(p); print('==',p)
    for n in sorted(a,key=key):
        x,y=a[n],b[n]; print('%-18s rel-err %.5f size %.5f std %.4f / %.4f largest %.1f'%(n,np.linalg.norm(x-y)/np.linalg.norm(x),(x*y).sum()/(x*x).sum(),x.std(),y.std(),abs(x).max()))
