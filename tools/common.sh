# Shared by the build and model preparation commands.
here="$PWD"
mkdir -p "${VOICE_WORK:-$here/.local}"
w="$(cd "${VOICE_WORK:-$here/.local}" && pwd)"
export PYTHONDONTWRITEBYTECODE=1
unset PYTHONOPTIMIZE
fetch() {
    local file="$1" sha="$2" url="$3"
    if [[ ! -f "$file" ]]; then
        curl -q --proto "=https" --proto-redir "=https" -fLsS --retry 3 "$url" -o "$file.part"
        printf '%s  %s\n' "$sha" "$file.part" | shasum -a 256 -c -
        mv "$file.part" "$file"
    fi
    printf '%s  %s\n' "$sha" "$file" | shasum -a 256 -c -
}
