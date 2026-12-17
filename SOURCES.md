# 出典と変更点 · Sources and modifications

[日本語](README.md) · [English](README.en.md) · [NOTICE](licenses/NOTICE.txt)

このリポジトリはソースと手順のみを公開しています。第三者のライセンスはそれぞれの対象に適用されます。独自コード全体に適用するライセンスは未設定です。モデルを入手・利用・再配布する際は各配布元の最新条件を確認し、必要な著作権表示とライセンス文を保持してください。

This repository publishes source and instructions. Third-party terms apply to their respective works. No blanket license has been selected for the original integration. Review upstream conditions before downloading, using or redistributing weights. Preserve applicable copyrights, licenses and notices.

## 入手と照合 · Acquisition and verification

- [prepare-models.sh](prepare-models.sh) and [model-set.sh](tools/model-set.sh) pin the model URLs and SHA-256 digests, including the two Python files used to unpack Haas. [tools/deps.sh](tools/deps.sh) pins build inputs. These commands run on the development machine. No download code runs on the headset.
- [models2.sha256](models2.sha256) and [models4.sha256](models4.sha256) cover every on-device model file for the default 1.7B model. For `4b`, both preparation and staging replace only the `qwen.gguf` digest with the one pinned in [model-set.sh](tools/model-set.sh). The ONNX graphs, vocabulary and four-step GGUF are locally generated outputs. The corresponding hashes are reference results of this conversion.
- The [GGUF validator](tools/verify-model.py) checks the fixed digest, flow type, step count, projection shape, decoder geometry, tensor ranges and sample rate. The JNI code uses the model's rate and checks AudioTrack configuration. Only trusted files matching the manifest should be staged.
- 音声プリセットの再配布は行いません。以前の実測で使用した合成プリセットについては [irodori-android](https://github.com/afjk/irodori-android/tree/b1213f67128a3e8e858fdedb709eb436941e10e2) を参照してください。公開版はプリセットを取得せず、参照音声なしの条件を使います。
- The earlier preset is outside this distribution. The public build uses the model's null speaker and fetches only the ARM64 patch from irodori-android. Test recordings are user supplied.

## 認識と返答 · Speech recognition and replies

| Component and primary sources | License and local changes |
|---|---|
| [Third Intelligence Haas-ja-v1.0](https://huggingface.co/third-intelligence/Haas-ja-v1.0/tree/660728d39019e5e065046154beca44ac9a66a540) → [StudioYebisu-ship-it unofficial ternary derivative](https://huggingface.co/StudioYebisu-ship-it/Haas-ja-v1.0-Ternary/tree/ca524571ffb88d048abf3fba3211e2e2d1fad9e4) | [Apache-2.0](licenses/Haas-Apache-2.0.txt). [Exporter](tools/export_haas.py) unpacks the ternary checkpoint, implements STFT with real convolutions, splits encoder, predictor and joint graphs, then applies dynamic per-channel int8 to encoder matrices. [JNI](native/engine.cpp) handles TDT decoding. |
| [Microsoft ONNX Runtime Android 1.23.2](https://github.com/microsoft/onnxruntime/tree/v1.23.2) | [MIT](licenses/ONNXRuntime-MIT.txt). The unmodified arm64 runtime and [third-party notices](https://github.com/microsoft/onnxruntime/blob/v1.23.2/ThirdPartyNotices.txt) are included at build time. |
| [Qwen3-1.7B](https://huggingface.co/Qwen/Qwen3-1.7B) → [Unsloth Q4_K_M GGUF](https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/tree/d7f544eead698dbd1f15126ef60b45a1e1933222) | [Apache-2.0](licenses/Qwen-Apache-2.0.txt). Unchanged GGUF. The agent reuses matching prompt tokens and limits replies to short Japanese utterances. |
| [Qwen3-4B-Instruct-2507](https://huggingface.co/Qwen/Qwen3-4B-Instruct-2507) → [Unsloth Q4_K_M GGUF](https://huggingface.co/unsloth/Qwen3-4B-Instruct-2507-GGUF/blob/892322e1c0d25bf63f43c26df479b666d74e7a1b/Qwen3-4B-Instruct-2507-Q4_K_M.gguf) | [Apache-2.0](licenses/Qwen-Apache-2.0.txt). Optional non-thinking model. Unchanged GGUF. |
| [llama.cpp / ggml](https://github.com/ggml-org/llama.cpp) | [MIT](licenses/llama.cpp-MIT.txt). Builds the vendored native source in the [llama-cpp-python 0.3.38 source distribution](https://pypi.org/project/llama-cpp-python/0.3.38/). See the [JSON library notice](licenses/jsonhpp-MIT.txt). |

## 音声生成 · Speech synthesis

| Component and primary sources | License and local changes |
|---|---|
| Aratako [Irodori-TTS v5 Small](https://huggingface.co/Aratako/Irodori-TTS-v5-Small), [Small MF](https://huggingface.co/Aratako/Irodori-TTS-v5-Small-MF) and [Semantic-DACVAE](https://huggingface.co/Aratako/Semantic-DACVAE-Japanese-32dim) | [MIT](https://github.com/Aratako/Irodori-TTS/blob/main/LICENSE) and ethical restrictions in the model cards. The original text encoder derives from [SB Intuitions ModernBERT](https://huggingface.co/sbintuitions/modernbert-ja-310m) under [MIT](licenses/ModernBERT-MIT.txt). |
| DeNA [PDD 2-step](https://huggingface.co/dena-ai/Irodori-TTS-v5-Small-PDD-2step/tree/13233a00063cfd5fd7b8252fcc9a489771fba70e) and [PDD 4-step](https://huggingface.co/dena-ai/Irodori-TTS-v5-Small-PDD-4step/tree/a18e2a2f21398e3b870af86110804d551a6d216c) | [MIT with original Aratako notice](licenses/DeNA-PDD-MIT.txt). The [local sampler patch](native/pdd.patch) follows the model cards' cosine grid and per-step velocity heads. It rejects mismatched step counts and additional guidance. |
| DeNA [distilled decoder](https://huggingface.co/dena-ai/Semantic-DACVAE-Japanese-32dim-Distilled-Decoder/tree/6f0939ff6f9b87319d0d813390e1b08f8cdf64b1) | [MIT and Apache-2.0 text](licenses/DeNA-Decoder.txt) for the lineage including [facebook/dacvae-watermarked](https://huggingface.co/facebook/dacvae-watermarked). Both variants use the w768 F32 decoder, 960 samples per frame at 24 kHz. |
| [sakasegawa MF GGUF](https://huggingface.co/sakasegawa/Irodori-TTS-v5-Small-MF-GGUF) → [withgumi PDD2 GGUF](https://huggingface.co/withgumi/Irodori-TTS-v5-PDD2-GGUF/tree/5af5a859d7b48e7ee337e4dd14a012512f0b16b4) | [MIT](licenses/withgumi-MIT.txt). PDD2 uses withgumi's file directly. [PDD4 conversion](tools/convert4.py) reuses its frontend and codec, replaces 440 DiT tensors with the separate DeNA checkpoint, quantizes selected matrices to Q8_0 and changes the projection from 64 to 128 outputs. |
| nyosegawa [irodori-cpu](https://github.com/nyosegawa/irodori-cpu/tree/635b93f7f54b7ddad1361ac21e20e09f9d63fd10) and afjk [irodori-android ARM64 patch](https://github.com/afjk/irodori-android/blob/b1213f67128a3e8e858fdedb709eb436941e10e2/native/android.patch) | [Apache-2.0](licenses/irodori-Apache-2.0.txt). The build applies afjk's port, then the project's [ordered PCM callbacks](native/stream.patch) and local PDD changes. The PDD patch was written for this project. |
| nyosegawa [speech.cpp conversion](https://github.com/nyosegawa/speech.cpp/blob/cada7450294d428390737296067faa742cb79d5f/reference/irodori-tts-v5/convert.py) and [tensor mapping](https://github.com/nyosegawa/speech.cpp/blob/cada7450294d428390737296067faa742cb79d5f/reference/irodori-tts/parts.py) | [MIT](licenses/speech.cpp-MIT.txt). GGUF format references for the local converter. |

DeNA's [model collection](https://huggingface.co/collections/dena-ai/irodori-tts-distill), [PDD article](https://engineering.dena.com/blog/2026/12/irodori-tts-pdd-distillation/) and [decoder article](https://engineering.dena.com/blog/2026/12/irodori-decoder-distill/) describe the upstream training and architecture.

## 音声の扱い · Voice use

MIT と Apache-2.0 の対象には商用利用を一律に禁じる条項はありません。対象ごとの条件、権利表示、変更表示、音声の利用条件を守ってください。本人の明示的な同意なしに声を模倣したり、人物になりすましたり、人を欺く音声や偽情報を作成したりしないでください。参照音声を使わなくても偶然実在の人物に似る可能性があります。

The MIT and Apache-2.0 components allow commercial use subject to their respective terms. Preserve required notices and identify modifications. Follow the [original ethical restrictions](https://huggingface.co/Aratako/Irodori-TTS-v5-Small) and [converter's conditions](https://huggingface.co/withgumi/Irodori-TTS-v5-PDD2-GGUF). Never clone or impersonate someone without explicit consent or create misleading synthetic audio. A synthetic voice can resemble a person by chance. Users remain responsible for their use of generated speech.
