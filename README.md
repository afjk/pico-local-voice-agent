# 星空ガイド · PICO Local Voice Agent

[English](README.en.md) · [モデルと利用条件](SOURCES.md) · [クレジット](licenses/NOTICE.txt)

PICO 4 Ultra Enterprise 上で日本語の短い会話を行う Android ライブラリです。VR アプリに組み込める AAR と、単体で試せる 2D デモを同じソースから作れます。デモは星空の案内人として質問に一文で答え、直前の処理時間を表示します。

| 順序 | 端末で動く処理 |
|---|---|
| 聞く | 16 kHz モノラル入力、20 ms 単位の VAD、Haas-ja-v1.0-Ternary 由来の ONNX 3 グラフ |
| 答える | llama.cpp と Qwen3-1.7B Q4_K_M。直前の 1 往復を保持 |
| 話す | 文節ごとに Irodori-TTS v5 Small PDD2 または PDD4 で合成し、24 kHz PCM を AudioTrack へ順次渡す |

3 モデルは初期化後に常駐します。話している間はマイクを閉じる半二重方式です。準備後の推論に Mac、USB、ネットワークは不要です。デモの要求権限はマイクのみです。音声・文字起こしをファイルに保存したり外部に送信したりしません。ホスト側で取得した結果の扱いは組み込み先が管理してください。

## Mac で準備する

Apple Silicon、JDK 21、Python 3.11、uv、CMake 4.1.2、Git、標準のコマンドラインツールを使いました。Android SDK に Platform 35、Build Tools 35.0.1、NDK 28.1.13356709、platform-tools を入れ、adb を PATH に通してください。SDK の既定の場所は `$HOME/Library/Android/sdk` です。別の場所なら `ANDROID_HOME` を設定します。

端末は Android 9 以上の arm64-v8a、Armv8.2-A の FP16 と dot product 命令が必要です。1 方式のモデルは約 3 GiB です。VR 側と合わせたメモリ消費に注意してください。準備用 Mac には両方式で 25 GiB 以上の空き容量を推奨します。

[モデル条件](SOURCES.md)を確認し、リポジトリ直下で以下を実行します。最初は短い待ち時間を優先した PDD2 を推奨します。

```sh
uv venv --python 3.11 .venv
source .venv/bin/activate
uv pip install -r requirements.txt
./test.sh
./build.sh
./prepare-models.sh 2
```

- `test.sh` は無音、クリック、発話再開、先行処理の破棄、文節区切りを確認します。端末もモデルも使いません。
- `build.sh` は[ネイティブ依存関係](tools/deps.sh)を取得し、SHA-256 確認後にパッチを適用します。`.local/dist/` に `VoiceAgentPDD.aar` と `VoiceDemoPDD2.apk`、`VoiceDemoPDD4.apk` ができます。署名用の鍵はローカル生成です。鍵やパスワードを公開しないでください。署名や日時により成果物のバイト列は変わります。
- [初回準備](prepare-models.sh)で固定リビジョンから重みと Haas の変換用スクリプトを取得し、ハッシュ照合後にローカル変換します。PDD4 は追加で `./prepare-models.sh 4` を実行します。DeNA の専用重みから 440 個の DiT テンソルを置き換えます。生成後の照合表は [PDD2](models2.sha256) と [PDD4](models4.sha256) です。
- キャッシュと出力は `.local/` 配下です。空の作業用ディレクトリの絶対パスを `VOICE_WORK` に設定すれば独立して再作成できます。照合エラーが出たら転送せず、固定バージョンと取得元を確認してください。

## デモを試す

USB デバッグを許可した端末を 1 台だけ接続します。次の例は新規インストール用です。既存のデモを更新するときは先に終了し、同一署名とパッケージ名を確認してください。

```sh
adb -d install .local/dist/VoiceDemoPDD2.apk
./tools/stage.sh 2
adb -d shell am start -n jp.localvoice.demo.pdd2/.Demo
```

PDD4 は上の `PDD2`、`2`、`pdd2` をそれぞれ `PDD4`、`4`、`pdd4` に変更します。転送先は各アプリの外部ファイル領域です。6 ファイルを端末側でも照合します。初期化に失敗したらモデルが揃っているか、端末の空きメモリが十分かを確認してください。比較時は一度に 1 アプリだけ使用します。

1. 「会話開始」を押し、マイクを許可したらもう一度押します。「マイク ON」が出たら、例えば「月には空気がありますか」と話します。「停止」で終了します。
2. 「音声テスト」はマイクを使いません。任意で、利用権のある 1 発話を `test.pcm` としてモデルと同じディレクトリに置きます。形式はヘッダーなし、16 kHz、モノラル、符号付き 16 bit リトルエンディアン、20 ms〜10 秒です。例は `adb -d push test.pcm /sdcard/Android/data/jp.localvoice.demo.pdd2/files/test.pcm` です。
3. 単体動作の確認は、転送後に USB を抜き、通信を切ってからアプリ一覧の「星空ガイド • PDD2」を開き直して行えます。

## VR アプリに組み込む

`VoiceAgentPDD.aar` をアプリモジュールの `libs/` に置き、Gradle の dependencies に `implementation(files("libs/VoiceAgentPDD.aar"))` を加えます。AAR は JNI と ONNX Runtime を含みます。同じライブラリを重複して取り込まないでください。選択した `.local/pdd2/` または `.local/pdd4/` の 6 ファイルをホストが読める専用ディレクトリに用意します。

[デモ](demo/Demo.java)は [VoiceAgent.Listener](core/VoiceAgent.java) を実装しています。主な呼び出しは以下です。ライフサイクルとコールバックはメインスレッドで扱い、推論と音声出力はライブラリのワーカーが担当します。

```java
// Activity のメンバーとして保持する
VoiceAgent agent = new VoiceAgent(listener, "あなたは星空の案内人。");
agent.initialize(modelDir); // 初期化完了は onReady(initMs) に届く
// onReady 後、RECORD_AUDIO 許可済みで、ユーザーが開始を選んだとき
agent.start();
// onPause または停止操作でマイクを解放する
agent.stop();
// onDestroy で常駐モデルを解放する
agent.close();
```

`onResult` は文字起こし、返答、各処理の時間、音切れ回数を返します。`onError` は失敗を通知します。状態は `onState`、入力レベルは任意の `onLevel` で取得します。`commandJson` は予約済みで常に null です。自動でシーンを操作する機能はありません。

## PICO 4 Ultra Enterprise での参考実測

2026-12-16 の開発版で同じ合成済みの質問 5 種を各 2 巡、実時間で VAD に入力しました。各回で履歴をリセットし、初回を除く 9 件をウォームとしました。Android 14、画面キャプチャと Wi-Fi は有効、USB 接続ありです。開発版は合成音声プリセットを使いました。公開版は参照音声なしで発声するため、同じ声や時間は保証できません。

| 音声生成 | 初期化 | 第一声 初回 | ウォーム中央値 / 最遅 | 初 PCM 中央値 | 2 秒以内 | 最大 RSS |
|---|---:|---:|---:|---:|---:|---:|
| Small MF 4 ステップ、48 kHz（比較用） | 12.586 秒 | 3.177 秒 | 2.217 / 3.028 秒 | 872 ms | 2/10 | 4.266 GiB |
| PDD2、24 kHz | 12.692 秒 | 2.308 秒 | 1.728 / 2.318 秒 | 375 ms | 6/10 | 4.306 GiB |
| PDD4、24 kHz | 11.711 秒 | 2.664 秒 | 1.846 / 2.616 秒 | 547 ms | 6/10 | 4.246 GiB |

第一声は VAD 最終有声フレーム末尾から、AudioTrack の再生位置が最初の有音区間を通過するまでです。約 400 ms の終端待ちを含みます。初 PCM は最初の文節から音声データが届くまでです。先行・並行処理があるので各処理時間は合算できません。PDD2 でも複数文節で最長 692 ms の音声供給待ちがありました。

公開ソースからのビルドと、Mac 上で音声入出力を模擬した両方式の会話ループは確認済みです。上表は録音再生によるアプリ内計測です。公開版での実マイク会話、実際の可聴音までの時間、VR 描画中の動作、USB と通信を切った実機での再検証、音質評価は未実施です。

## 権利とクレジット

第三者の重み、プリセット、録音、ビルド成果物は含めていません。無許諾の声の模倣、なりすまし、誤解を誘う音声の生成は禁止です。各配布物の条件は [出典一覧](SOURCES.md) と [NOTICE](licenses/NOTICE.txt) を参照してください。本プロジェクト独自部分の利用許諾は未設定です。Android 統合は afjk、AI 実装支援は OpenAI Codex です。
