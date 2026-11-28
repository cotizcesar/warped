"""Reproduce app/src/main/assets/imagegen/taesd_encoder.tflite.

TAESD (https://github.com/madebyollin/taesd, MIT) encoder: RGB [1,3,512,512]
in [0,1] -> SD latents [1,4,64,64] already in the UNet's scaled space.

    uv venv --python 3.12 && . .venv/bin/activate
    uv pip install litert-torch ai-edge-litert numpy
    # next to taesd.py + taesd_encoder.pth from the TAESD repo:
    python convert_taesd_encoder.py taesd_dir out.tflite

Validated: max |tflite - torch| ~1e-5 on random inputs.
"""
import sys
import numpy as np
import torch
import litert_torch

sys.path.insert(0, sys.argv[1])
from taesd import Encoder  # noqa: E402

enc = Encoder()
enc.load_state_dict(torch.load(f"{sys.argv[1]}/taesd_encoder.pth", map_location="cpu", weights_only=True))
enc.eval()
litert_torch.convert(enc, (torch.rand(1, 3, 512, 512),)).export(sys.argv[2])

from ai_edge_litert.interpreter import Interpreter  # noqa: E402
it = Interpreter(model_path=sys.argv[2]); it.allocate_tensors()
run = it.get_signature_runner("serving_default")
x = torch.rand(1, 3, 512, 512)
err = float(np.abs(enc(x).detach().numpy() - run(args_0=x.numpy())["output_0"]).max())
print("max abs err vs torch:", err)
assert err < 1e-3
