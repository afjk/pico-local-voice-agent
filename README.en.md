# PICO Local Voice Agent · 星空ガイド

[日本語](README.md) · [Sources and terms](SOURCES.md) · [Credits](licenses/NOTICE.txt)

An Android library for short, spoken Japanese conversations inside a VR application on PICO 4 Ultra Enterprise. The included 2D demo plays a night-sky guide and shows how long each stage took for the last reply.

| Stage | On-device implementation |
|---|---|
| Listen | 16 kHz mono, 20 ms VAD frames, three ONNX graphs derived from Haas-ja-v1.0-Ternary |
| Respond | Qwen3-1.7B (default) or Qwen3-4B-Instruct-2507, both Q4_K_M via llama.cpp, retaining up to three exchanges |
| Speak | Irodori-TTS v5 Small PDD2 or PDD4, Japanese phrase splitting, ordered 24 kHz PCM callbacks to AudioTrack |

All three models stay loaded. The agent is half duplex and releases the mic while speaking. Runtime inference requires no Mac, USB or network. The demo requests only microphone access. It does not save audio or transcripts or send them anywhere. A host application is responsible for its own handling of callbacks.

## Build on a Mac

The tested host used Apple Silicon, JDK 21, Python 3.11, uv, CMake 4.1.2, Git and the standard command line tools. Install Android SDK Platform 35, Build Tools 35.0.1, NDK 28.1.13356709 and platform-tools. Put adb on PATH. Set `ANDROID_HOME` if the SDK is outside `$HOME/Library/Android/sdk`.

Target Android 9 or later, arm64-v8a with Armv8.2-A, FP16 and dot product instructions. Each 1.7B variant needs about 3 GiB of model files on device. Budget RAM for the VR host as well. Allow at least 25 GiB of free space on the Mac for preparing both variants.

Read the [model terms](SOURCES.md) first. From the repository root, start with PDD2 for lower initial speech latency.

```sh
uv venv --python 3.11 .venv
source .venv/bin/activate
uv pip install -r requirements.txt
./test.sh
./build.sh
./prepare-models.sh 2
```

- `test.sh` checks silence, clicks, resumed speech, cancellation of speculative recognition as well as phrase boundaries, history trimming and model-specific prompts without a device or models.
- `build.sh` downloads and verifies [native dependencies](tools/deps.sh) before patching. It writes `VoiceAgentPDD.aar`, `VoiceDemoPDD2.apk` and `VoiceDemoPDD4.apk` to `.local/dist/`. Keep the locally generated signing key and password private. Signatures and timestamps vary between builds.
- [Model preparation](prepare-models.sh) pins upstream revisions and checks SHA-256 before using downloaded weights or importing the Haas Python code. For PDD4, also run `./prepare-models.sh 4`. The converter replaces 440 DiT tensors using DeNA's separately trained four-step checkpoint. See the final manifests for [PDD2](models2.sha256) and [PDD4](models4.sha256).
- The default cache and output directory is `.local/`. For a fresh build set `VOICE_WORK` to the absolute path of an empty workspace and adjust the paths below. Stop on any digest mismatch and check the pinned versions and sources.

## Run the demo

Connect one USB device with debugging enabled. These commands assume a fresh installation. Before updating a demo, close it and verify the package name and signing identity.

```sh
adb -d install .local/dist/VoiceDemoPDD2.apk
./tools/stage.sh 2
adb -d shell am start -n jp.localvoice.demo.pdd2/.Demo
```

For PDD4, substitute `PDD4`, `4` and `pdd4` in the respective commands. The staging script verifies all six files on the device in the app's external files directory. Check available memory and model files if initialization fails. Run only one variant at a time for comparisons.

1. Press **会話開始**. If prompted, grant mic permission and press again. When **マイク ON** appears, try “月には空気がありますか” (Does the Moon have air?). Press **停止** to stop.
2. **音声テスト** runs one file through VAD without opening the mic. Optionally supply an authorized utterance named `test.pcm` beside the models. Use headerless 16 kHz mono signed little-endian PCM16, 20 ms to 10 seconds. For example, run `adb -d push test.pcm /sdcard/Android/data/jp.localvoice.demo.pdd2/files/test.pcm`.
3. To check standalone operation, disconnect USB, disable connectivity and reopen **星空ガイド • PDD2** from the launcher.

## Compare conversations and models

Live chat asks the guide to answer questions directly and respond to details in casual remarks. It samples with temperature 0.7, top-k 20 and top-p 0.8. The prompt keeps up to three exchanges, dropping the oldest complete pair first to fit 440 tokens. If the current input still cannot fit, live chat signals `onState("inputTooLong")` and listens again. Replies have a 64-token limit. Starting again clears history. **音声テスト** uses greedy decoding and an empty history for each replay.

For an optional comparison, the 4B language model file is about 2.50 GB versus 1.14 GB for 1.7B. Install the APK built from this version, then close the demo and run the following commands. Use `4` as the first argument to both commands for PDD4.

```sh
./prepare-models.sh 2 4b
./tools/stage.sh 2 4b
```

This prepares `.local/pdd2-4b/` on the Mac and replaces the model in the same app on the headset. At startup the agent selects the prompt format from the GGUF chat template. To switch back to a previously prepared 1.7B model, close the demo and run `./tools/stage.sh 2`.

Keep the PDD variant fixed and repeat the [Japanese conversation sequence](README.md#会話とモデルの比較) several times on each model. Check recall after an intervening turn, a correction and a change of topic. Compare first-audio latency, pauses after a short acknowledgement and time until the microphone reopens. Quality, latency and memory use with 4B have not been measured on the headset.

## Embed the AAR

Copy `VoiceAgentPDD.aar` to the host app module's `libs/` directory and add `implementation(files("libs/VoiceAgentPDD.aar"))` to Gradle dependencies. JNI and ONNX Runtime are included. Avoid loading duplicate copies. Place the six verified files from either `.local/pdd2/` or `.local/pdd4/` (directory suffix `-4b` for 4B) in a directory accessible to the host app.

The [demo](demo/Demo.java) implements [VoiceAgent.Listener](core/VoiceAgent.java). Manage the agent on the main thread. Inference and playback run on workers. Callbacks return to the main thread.

```java
// Keep the agent as a field of your Activity.
VoiceAgent agent = new VoiceAgent(listener, "あなたは星空の案内人。");
agent.initialize(modelDir);
// In response to a user action, after onReady(initMs) and RECORD_AUDIO permission
agent.start();
// In onPause or when the user stops
agent.stop();
// In onDestroy
agent.close();
```

Read the transcript, reply, timings and underrun count from `onResult`. Handle failures in `onError`, state changes in `onState` and optional input metering in `onLevel`. The reserved `commandJson` field is always null. The agent does not control scenes.

## Recorded-input measurements on PICO 4 Ultra Enterprise

These measurements predate the conversation changes and use Qwen3-1.7B. The development build on 2026-12-16 replayed five synthetic Japanese utterances twice in real time through VAD. Each trial reset conversation history. Warm statistics cover trials 2–10. Android 14, screen capture and Wi-Fi were on, with USB connected. The development build used a synthetic preset. The public source uses no voice reference, so voice and latency can differ.

| Synthesis | Initialization | First turn | Warm median / slowest | Warm first PCM median | Within 2 s | Peak RSS |
|---|---:|---:|---:|---:|---:|---:|
| Small MF 4 steps, 48 kHz baseline | 12.586 s | 3.177 s | 2.217 / 3.028 s | 872 ms | 2/10 | 4.266 GiB |
| PDD2, 24 kHz | 12.692 s | 2.308 s | 1.728 / 2.318 s | 375 ms | 6/10 | 4.306 GiB |
| PDD4, 24 kHz | 11.711 s | 2.664 s | 1.846 / 2.616 s | 547 ms | 6/10 | 4.246 GiB |

Turn latency runs from the end of the last voiced VAD frame until the playback head crosses the first non-silent region, including roughly 400 ms of endpoint detection. First PCM runs from the first speakable phrase until its first audio callback. Overlapping work cannot be summed. A multi-phrase reply still had a supply gap of up to 692 ms with PDD2.

The previous public build and both conversation paths were checked on a Mac with simulated audio I/O. Live headset microphone latency, acoustic output, voice quality, performance under VR load and a disconnected offline headset run remain unverified for this version.

## Rights and credits

No weights, voice presets, recordings or compiled packages are included. Do not imitate someone without explicit consent, impersonate anyone or generate misleading speech. See [sources and terms](SOURCES.md) and [NOTICE](licenses/NOTICE.txt). No license has been selected for the original integration code. Android integration by afjk, with AI implementation assistance from OpenAI Codex.
