#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
source tools/common.sh
steps="${1:-2}"
case "$steps" in 2|4) ;; *) echo "Usage: ./prepare-models.sh [2|4]" >&2; exit 2 ;; esac
cd "$w"
mkdir -p models/haas device weights
haas=https://huggingface.co/StudioYebisu-ship-it/Haas-ja-v1.0-Ternary/resolve/ca524571ffb88d048abf3fba3211e2e2d1fad9e4
fetch models/haas/haas.py 5733df2da5ab9d17ba96c24b6e0ab60792af1ff45ae40d6231712cbc4d01b4ef "$haas/haas.py"
fetch models/haas/packing.py df43988f09d8e2f092c3a9b2cce4a05914744e0753bc2861e7ec15ca56b77b63 "$haas/packing.py"
fetch models/haas/haas-ja-ternary.safetensors d213d05ce39b86a345ed165eec036d3620b040c0945ca66508297b98d3b5d84f "$haas/haas-ja-ternary.safetensors"
fetch device/qwen.gguf b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897 https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/d7f544eead698dbd1f15126ef60b45a1e1933222/Qwen3-1.7B-Q4_K_M.gguf
fetch weights/pdd2.gguf 8de190917efe9dfd765dcc41b6228e142aee56fa299f4143017adbe11cba7b92 https://huggingface.co/withgumi/Irodori-TTS-v5-PDD2-GGUF/resolve/5af5a859d7b48e7ee337e4dd14a012512f0b16b4/Irodori-TTS-v5-PDD2-w768-24k-Q8_0.gguf
if [[ "$steps" = 4 ]]; then
    fetch weights/dena4.safetensors d012100123a4ac959a6911d3137a015a8dffd00d639e0e6050193442f96a6ddd https://huggingface.co/dena-ai/Irodori-TTS-v5-Small-PDD-4step/resolve/a18e2a2f21398e3b870af86110804d551a6d216c/model.safetensors
    if [[ ! -s weights/pdd4.gguf ]]; then python3 "$here/tools/convert4.py" "$w"; fi
fi
python3 "$here/tools/verify-model.py" "$steps" "$w"
if [[ ! -s device/encoder.onnx || ! -s device/predict.onnx || ! -s device/joint.onnx || ! -s device/vocab.txt ]]; then
    python3 "$here/tools/export_haas.py" "$w"
fi
dir="$w/pdd$steps"
mkdir -p "$dir"
for file in encoder.onnx joint.onnx predict.onnx vocab.txt qwen.gguf; do
    ln -f "$w/device/$file" "$dir/$file"
done
ln -f "$w/weights/pdd$steps.gguf" "$dir/irodori.gguf"
(cd "$dir" && shasum -a 256 -c "$here/models$steps.sha256")
