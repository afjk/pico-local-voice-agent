#!/bin/bash
# Run after installing the demo. One connected USB Android device only.
set -euo pipefail
cd "$(dirname "$0")/.."
source tools/common.sh
steps="${1:-2}"
case "$steps" in 2|4) ;; *) echo "Usage: tools/stage.sh [2|4]" >&2; exit 2 ;; esac
pkg="jp.localvoice.demo.pdd$steps"
dir="$w/pdd$steps"
dst="/sdcard/Android/data/$pkg/files"
manifest="$here/models$steps.sha256"
(cd "$dir" && shasum -a 256 -c "$manifest")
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
    usb push "$dir/$file" "$dst/$file.part"
    actual=$(usb shell sha256sum "$dst/$file.part" | cut -d' ' -f1)
    [[ "$actual" == "$expected" ]] || { echo "$file: SHA-256 mismatch" >&2; exit 1; }
    usb shell mv "$dst/$file.part" "$dst/$file"
    count=$((count+1))
done < "$manifest"
[[ "$count" == 6 ]]
echo "$pkg: all six model files verified"
