"""Make a separate PDD4 speech.cpp GGUF. Replace every DiT tensor from dena-ai.
The tokenizer, frontends, speaker conditioning and w768 decoder are kept byte-identical.
"""
import hashlib,struct,math,sys
from pathlib import Path
import numpy as np
from container_info import gg,safe

root=Path(sys.argv[1]).resolve()
base=root/'weights/pdd2.gguf'
src=root/'weights/dena4.safetensors'
out=root/'weights/pdd4.gguf'
def sha(p):
    with p.open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()

def source(name):
    suffix=name[4:]
    if suffix.startswith('cond.'):return 'cond_module.'+str(int(suffix[-1])*2)+'.weight'
    if not suffix.startswith('blk.'):return suffix+'.weight' if suffix=='out_norm' else suffix
    _,idx,tail=suffix.split('.',2)
    prefix='blocks.'+idx+'.'
    if tail.startswith(('attn_ada','ffn_ada')):
        kind,part,rest=tail.split('.',2)
        typ={'attn_ada':'attention_adaln','ffn_ada':'mlp_adaln'}[kind]
        return prefix+typ+'.'+part+'_'+(rest if '.' in rest else rest+'.weight')
    if tail.startswith('ffn_'):
        return prefix+'mlp.'+{'ffn_gate':'w1','ffn_up':'w3','ffn_down':'w2'}[tail]+'.weight'
    x=tail.removeprefix('attn_').replace('_prefix','_latent').replace('_caption','_voice')
    if x not in ('gate','q_norm','k_norm'): x='w'+x
    return prefix+'attention.'+x+'.weight'

def q8_0(x):
    blocks=x.reshape(-1,32)
    scale=np.max(np.abs(blocks),axis=1)/np.float32(127.)
    inv=np.divide(np.float32(1.),scale,out=np.zeros_like(scale),where=scale!=0)
    v=blocks*inv[:,None]
    q=np.copysign(np.floor(np.abs(v)+np.float32(.5)),v).clip(-127,127).astype('i1')
    data=np.empty((len(blocks),34),dtype='u1')
    data[:,:2]=scale.astype('<f2').view('u1').reshape(-1,2)
    data[:,2:]=q.view('u1')
    return data.tobytes()

assert sha(base)=='8de190917efe9dfd765dcc41b6228e142aee56fa299f4143017adbe11cba7b92'
assert sha(src)=='d012100123a4ac959a6911d3137a015a8dffd00d639e0e6050193442f96a6ddd'
k,meta,t,start=gg(base);weights,begin=safe(src)
assert len(t)==1388 and k['irodori-tts.sampler.default_steps']==2
with base.open('rb') as original,src.open('rb') as fp,out.with_suffix('.tmp').open('wb+') as dest:
    header=bytearray(original.read(start))
    for key in ('general.name','general.finetune','general.source.url','general.source.repo_url'):
        ty,a,b=meta[key]; assert ty==8
        header[a:b]=header[a:b].replace(b'2step',b'4step')
    ty,a,b=meta['irodori-tts.sampler.default_steps'];assert ty==4
    struct.pack_into('<I',header,a,4)
    dest.write(header)
    used=set()
    for name,(shape,typ,off,pos) in sorted(t.items(),key=lambda z:z[1][2]):
        dest.write(bytes((-dest.tell())%32))
        struct.pack_into('<Q',header,pos+8+8*len(shape),dest.tell()-start)
        if name.startswith('dit.'):
            key=source(name)
            assert key not in used
            used.add(key)
            item=weights[key]
            if name.startswith('dit.out_proj.'):
                assert shape[-1]==64
                shape[-1]=128
                struct.pack_into('<Q',header,pos+4+8*(len(shape)-1),128)
            assert item['shape']==shape[::-1] and item['dtype']=='F32',(key,shape,item)
            a,b=item['data_offsets']
            fp.seek(begin+a)
            values=np.frombuffer(fp.read(b-a),dtype='<f4')
            assert np.isfinite(values).all() and typ in (0,8)
            payload=values.tobytes() if typ==0 else q8_0(values)
        else:
            original.seek(start+off)
            n=math.prod(shape)*{0:128,1:64,8:34}[typ]//32
            payload=original.read(n);assert len(payload)==n
        dest.write(payload)
    assert len(used)==440
    assert all(name in used or name.endswith(('.wk_voice.weight','.wv_voice.weight')) for name in weights if name.startswith('blocks.'))
    dest.seek(0);dest.write(header)
out.with_suffix('.tmp').replace(out)
digest=sha(out)
assert digest=='2be9d13657f16e323afb9ef058a96a3ec48facaee9bccfab26b198fcf1b842c8'
print(len(used),'DiT tensors replaced,',out.stat().st_size,digest)
