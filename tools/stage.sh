#!/bin/bash
# Run after installing the demo. One connected USB Android device only.
set -euo pipefail
cd "$(dirname "$0")/.."
source tools/common.sh
keep_both=0
if [[ $# == 3 && "$3" == "--keep-both" ]]; then
    keep_both=1
    set -- "$1" "$2"
fi
source tools/model-set.sh
pkg="jp.localvoice.demo.pdd$steps"
dst="/sdcard/Android/data/$pkg/files"
(cd "$dir" && shasum -a 256 -c - <<< "$manifest")
usb() { adb -d "$@" </dev/null; }
usb shell pm path "$pkg" | grep '^package:' >/dev/null || {
    echo "Install $pkg first on a single USB device." >&2; exit 1;
}
if [[ -n "$(usb shell pidof "$pkg" || true)" ]]; then
    echo "Close $pkg before staging models." >&2; exit 1
fi
usb shell mkdir -p "$dst"
count=0
while read -r expected file; do
    case "$file" in encoder.onnx|predict.onnx|joint.onnx|qwen.gguf|irodori.gguf|vocab.txt) ;; *) exit 1 ;; esac
    name="$file"
    if [[ "$keep_both" == 1 && "$file" == qwen.gguf ]]; then
        name="qwen-$llm.gguf"
    fi
    usb push "$dir/$file" "$dst/$name.part"
    actual=$(usb shell sha256sum "$dst/$name.part" | cut -d' ' -f1)
    [[ "$actual" == "$expected" ]] || { echo "$file: SHA-256 mismatch" >&2; exit 1; }
    usb shell mv "$dst/$name.part" "$dst/$name"
    count=$((count+1))
done <<< "$manifest"
[[ "$count" == 6 ]]
echo "$pkg (Qwen $llm): all six model files verified"
