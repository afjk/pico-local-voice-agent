# Sourced by prepare-models.sh and stage.sh after tools/common.sh.
steps="${1-2}"
llm="${2-1.7b}"
if [[ $# -gt 2 || ( "$steps" != 2 && "$steps" != 4 ) || ( "$llm" != 1.7b && "$llm" != 4b ) ]]; then
    echo "Usage: $0 [2|4] [1.7b|4b]" >&2
    exit 2
fi
dir="$w/pdd$steps"
qwen="$w/device/qwen.gguf"
qwen_url=https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/d7f544eead698dbd1f15126ef60b45a1e1933222/Qwen3-1.7B-Q4_K_M.gguf
manifest=$(cat "$here/models$steps.sha256")
if [[ "$llm" == 4b ]]; then
    dir="$dir-4b"
    qwen="$w/device/qwen-4b.gguf"
    qwen_url=https://huggingface.co/unsloth/Qwen3-4B-Instruct-2507-GGUF/resolve/892322e1c0d25bf63f43c26df479b666d74e7a1b/Qwen3-4B-Instruct-2507-Q4_K_M.gguf
    # Only the language model changes. Both variants use qwen.gguf on the device.
    sha4b=3605803b982cb64aead44f6c1b2ae36e3acdb41d8e46c8a94c6533bc4c67e597
    manifest=$(sed "s/^[0-9a-f]*  qwen\.gguf$/$sha4b  qwen.gguf/" <<< "$manifest")
fi
qwen_sha=$(awk '$2 == "qwen.gguf" {print $1}' <<< "$manifest")
