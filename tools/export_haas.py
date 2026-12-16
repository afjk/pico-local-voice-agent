"""Export StudioYebisu's Apache-2.0 Haas ternary checkpoint for on-device CPU use.
The 3 graphs retain the encoder, KDA prediction state, and TDT joint separately.
"""
import sys
from pathlib import Path
import torch
from torch.nn import functional as F
from onnxruntime.quantization import quantize_dynamic, QuantType
from torch import nn

work = Path(sys.argv[1]).resolve()
src = work / "models/haas"
out = work / "device"
out.mkdir(exist_ok=True)
sys.path.insert(0, str(src))
import haas

torch.set_num_threads(4)
m = haas.Haas.load(src / "haas-ja-ternary.safetensors")

# STFT as a pair of real convolutions. The caller pads the waveform on the right
# with zeros to 2560*k-1 samples, so that there are exactly 16*k mel frames.
class Encoder(nn.Module):
    def __init__(self):
        super().__init__()
        w = F.pad(m.w["preprocessor.featurizer.window"], (56, 56))
        dft = torch.fft.rfft(torch.eye(512)).T
        self.register_buffer("bank", (torch.cat([dft.real, dft.imag])*w)[:,None,:])
        for k, v in m.w.items():
            if k.startswith(("encoder.", "preprocessor.", "joint.enc.")):
                self.register_buffer(k.replace(".", "_"), v)

    def forward(self, wave, samples):
        w = m.w
        emph = torch.cat([wave[:,:1], wave[:,1:]-0.97*wave[:,:-1]],1)
        emph = emph.masked_fill(torch.arange(wave.shape[1])[None,:] >= samples[:,None], 0.)
        spec = F.conv1d(emph[:, None, :], self.bank, stride=160, padding=256)
        power = spec[:,:257].square() + spec[:,257:].square()
        mel = (w["preprocessor.featurizer.fb"] @ power + 2**-24).log()
        lengths = samples // 160
        mask = torch.arange(mel.shape[2])[None,None,:] >= lengths[:,None,None]
        avg = mel.masked_fill(mask,0).sum(-1) / lengths[:,None]
        diff = (mel-avg[...,None]).masked_fill(mask,0)
        std = (diff.square().sum(-1)/(lengths-1)[:,None]).sqrt()
        x = (diff / (std[...,None]+1e-5)).transpose(1,2).unsqueeze(1)
        for j in (0,2,3,5,6):
            p = f"encoder.pre_encode.conv.{j}"
            down = j in (0,2,5)
            x = F.conv2d(x,w[p+".weight"],w[p+".bias"],stride=2 if down else 1,
                         padding=int(down),groups=256 if j in (2,5) else 1)
            if j in (0,3,6):
                x = F.relu(x)
        x = F.linear(x.transpose(1,2).flatten(2),w["encoder.pre_encode.out.weight"],w["encoder.pre_encode.out.bias"])
        return m.encode(x*32,(lengths+7)//8)[0]


class Predictor(nn.Module):
    def forward(self, token, hist, mem):
        y,state = m.predict(token,[(hist[i],mem[i]) for i in range(2)])
        return y, torch.stack([s[0] for s in state]), torch.stack([s[1] for s in state])


class Joint(nn.Module):
    def forward(self, audio, pred):
        s = m.joint(audio,pred)
        return torch.cat((s[:,:3073].argmax(-1),s[:,3073:].argmax(-1)))


def export(module, args, path, inputs, outputs, dynamic=None):
    torch.onnx.export(module.eval(), args, str(path), input_names=inputs, output_names=outputs,
                      opset_version=18, dynamo=False, dynamic_axes=dynamic)


F.rms_norm = lambda x, shape, weight, eps: x * torch.rsqrt((x*x).mean(-1,keepdim=True)+eps)*weight
state = (torch.tensor([3072]),torch.zeros(2,1,960,3),torch.zeros(2,1,5,64,64))
pred = Predictor()(*state)[0]
print("joint input", pred.size())
export(Predictor(),state,out/"predict.onnx",["token","hist","mem"],["pred","h","c"])
export(Joint(),(torch.randn_like(pred),pred),out/"joint.onnx",["audio","pred"],["id_dt"])
pieces = [m.tokenizer.id_to_piece(i).replace("▁"," ") if not m.tokenizer.is_control(i) else "" for i in range(3072)]
assert all("\n" not in p for p in pieces)
(out/"vocab.txt").write_text("\n".join(pieces)+"\n")
haas.norm = lambda x,w,p: F.layer_norm(x,(1024,),w[p+".weight"],w[p+".bias"])
if not (work/"encoder-f32.onnx").exists():
    export(Encoder(),(torch.randn(1,40959),torch.tensor([39840])),work/"encoder-f32.onnx",
           ["wave","samples"],["audio"],{"wave":{1:"t"},"audio":{1:"steps"}})
print("quantizing encoder")
# Fold constant Flatten+Transpose before dynamic quantization. Otherwise ORT
# cannot see that the right-hand operands of all dense layers are constant.
import onnx
from onnx import numpy_helper
import numpy as np
model = onnx.load(work/"encoder-f32.onnx")
initial = {i.name:i for i in model.graph.initializer}
nodes = {n.output[0]:n for n in model.graph.node}
drop = set()
for n in model.graph.node:
    if n.op_type != "Transpose" or n.input[0] not in nodes:
        continue
    flat = nodes[n.input[0]]
    if flat.op_type != "Flatten" or flat.input[0] not in initial:
        continue
    mat = initial[flat.input[0]]
    x = numpy_helper.to_array(mat)
    mat.CopyFrom(numpy_helper.from_array(np.ascontiguousarray(x.reshape(x.shape[0],-1).T), n.output[0]))
    drop.update([n.output[0],flat.output[0]])
for i in range(len(model.graph.node)-1,-1,-1):
    if model.graph.node[i].output[0] in drop:
        del model.graph.node[i]
assert len(drop)==528, len(drop)
from tempfile import TemporaryDirectory
with TemporaryDirectory(dir=work) as temp:
    fp=Path(temp)/"fold.onnx"
    onnx.save_model(model, fp, save_as_external_data=True, all_tensors_to_one_file=True,location="fold.data")
    del model,initial,nodes
    quantize_dynamic(fp,out/"encoder.onnx",op_types_to_quantize=["MatMul"],
                 weight_type=QuantType.QInt8,per_channel=True,extra_options={"MatMulConstBOnly":True})
print("done")
