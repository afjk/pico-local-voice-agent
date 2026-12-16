import struct, json, sys
from collections import Counter
def gg(path):
 with open(path,'rb') as f:
    def r(fmt):
        return struct.unpack('<'+fmt,f.read(struct.calcsize('<'+fmt)))[0]
    def st():return f.read(r('Q')).decode()
    def val(t):
        if t==8:return st()
        if t==9:
            t2=r('I');n=r('Q');return [val(t2) for i in range(n)]
        return r('B b H h I i f ? s A Q q d'.split()[t])
    assert f.read(4)==b'GGUF' and r('I')==3
    nt=r('Q'); nk=r('Q'); k={}; info={};tensors={}
    for i in range(nk):
        name=st();t=r('I');start=f.tell();k[name]=val(t);info[name]=(t,start,f.tell())
    for i in range(nt):
        name=st();pos=f.tell();dims=[r('Q') for _ in range(r('I'))];typ=r('I');off=r('Q')
        tensors[name]=(dims,typ,off,pos)
    al=k.get('general.alignment',32);data=(f.tell()+al-1)//al*al
    return k,info,tensors,data

def safe(path):
 with open(path,'rb') as f:
    n=int.from_bytes(f.read(8),'little'); d=json.loads(f.read(n));return d,n+8
if __name__=='__main__':
 for f in sys.argv[1:]:
    if f.endswith('.gguf'):
        k,info,t,data=gg(f)
        print(f,len(t),data,Counter(x[1] for x in t.values()))
        print({a:v for a,v in k.items() if len(str(v))<128 and any(s in a for s in ['flow','pdd','step','hop','sample','name','rates','latent','dit.','scale'])})
        print([(a,b[:2]) for a,b in t.items() if ('out_proj' in a and 'blk' not in a) or a.startswith('codec.dec.in') or 'cond.0.' in a][:22])
    else:
        d,n=safe(f); print(n,len(d));print(list(d)[:6]);print([(k,x['shape']) for k,x in d.items() if 'out_proj' in k and 'blocks' not in k][:7])
