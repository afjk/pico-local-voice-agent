from pathlib import Path
from container_info import gg
import sys,hashlib,math
here=Path(__file__).resolve().parents[1]
work=Path(sys.argv[2]).resolve()
steps=int(sys.argv[1]);assert steps in (2,4)
p=work/f'weights/pdd{steps}.gguf'
expected=next(row.split()[0] for row in (here/f'models{steps}.sha256').read_text().splitlines() if row.endswith('  irodori.gguf'))
with p.open('rb') as f: assert hashlib.file_digest(f,'sha256').hexdigest()==expected
k,_,t,data=gg(p)
def prop(s):return k['irodori-tts.'+s]
assert prop('flow')=='pdd' and prop('sampler.default_steps')==steps and prop('latent_dim')==32
assert k['speech.sample_rate']==24000 and prop('codec.decoder_rates')==[12,10,4,2] and prop('codec.hop_length')==960
assert t['dit.out_proj.weight'][:2]==([1280,32*steps],8) and t['dit.out_proj.bias'][:2]==([32*steps],0)
assert t['codec.dec.conv_in.weight'][:2]==([1024,768,7],0)
assert all(ty==0 for n,(_,ty,_,_) in t.items() if n.startswith('codec.dec.'))
prev=0
for name,(size,typ,off,pos) in sorted(t.items(),key=lambda item:item[1][2]):
    assert off%32==0 and off>=prev and (typ!=8 or size[0]%32==0)
    prev=off+(math.prod(size)*{0:128,1:64,8:34}[typ]//32)
assert data+prev<=p.stat().st_size<data+prev+32
assert prop('duration.null_speaker')
print(f"PDD{steps} {len(t)} tensors, {k['speech.sample_rate']} Hz, {steps} x 32 heads, w768, no_ref")
