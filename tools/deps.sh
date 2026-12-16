# Sourced from build.sh
mkdir -p "$w/cache"
cd "$w/cache"
fetch iro-android.tar.gz ee74ea5766491497aab0c7af05f96f4f793b39e47dd2a1f0754c8782bfb853c5 https://codeload.github.com/nyosegawa/irodori-cpu/tar.gz/635b93f7f54b7ddad1361ac21e20e09f9d63fd10
fetch ort.aar 82048d1f462218adae4ba76477089ab0ba76093d84f733540066db1a8ba6b827 https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.23.2/onnxruntime-android-1.23.2.aar
fetch llama-source.tar.gz 0570c9736b5e2a239b651da18687238eeba7fc2369dcdfd8cbb009dc1321e23f https://files.pythonhosted.org/packages/6c/50/e3eba8a25c3927659da15d80bdc3f5ce8692f4f7cda16eeabde5185e1164/llama_cpp_python-0.3.38.tar.gz
fetch android.patch f5d8ad8fb0866c64e92adc9e5f0752c1f8ed1a3d58c4a31d0c350a80f3e8f357 https://raw.githubusercontent.com/afjk/irodori-android/b1213f67128a3e8e858fdedb709eb436941e10e2/native/android.patch
fetch ThirdPartyNotices.txt e9e90971a8e75a9a8ac0c6412e29c1202d079998389915aa485f46c816c3b4cc https://raw.githubusercontent.com/microsoft/onnxruntime/v1.23.2/ThirdPartyNotices.txt
cd "$w"
if [[ ! -f llama-source/.ready ]]; then
    mkdir -p llama-source
    tar xzf cache/llama-source.tar.gz -C llama-source --strip-components=1 llama_cpp_python-0.3.38/vendor/llama.cpp
    touch llama-source/.ready
fi
if [[ ! -f ort/.ready ]]; then
    unzip -oq cache/ort.aar 'headers/*' 'jni/arm64-v8a/libonnxruntime.so' -d ort
    touch ort/.ready
fi
stamp=$(cat cache/android.patch "$here/native/stream.patch" "$here/native/pdd.patch" | shasum -a 256 | cut -d' ' -f1)
if [[ ! -e iro/.ready || $(cat iro/.ready) != "$stamp" ]]; then
    stage=$(mktemp -d "$w/source.XXXXXX")
    tar xzf cache/iro-android.tar.gz -C "$stage" --strip-components=1
    (cd "$stage" && GIT_CEILING_DIRECTORIES="$w" git apply --no-index "$w/cache/android.patch")
    for patchfile in stream pdd; do
        patch -F 0 -p1 -s -d "$stage/src" < "$here/native/$patchfile.patch"
    done
    for name in codec.cpp codec.h synthesizer.cpp synthesizer.h dit.cpp dit.h sampler.cpp; do
        printf '%s\n' '// Modified for PCM streaming or PDD by afjk with OpenAI Codex. See licenses/NOTICE.txt.' > "$stage/header"
        cat "$stage/src/$name" >> "$stage/header"
        mv "$stage/header" "$stage/src/$name"
    done
    mkdir -p iro
    cp -R "$stage/src" iro/
    echo "$stamp" > iro/.ready
fi
cd "$here"
