<p align="center">
  <img src="docs/assets/banner.png" alt="Morrow" width="900">
</p>

<p align="center">
  <a href="#features"><img src="https://img.shields.io/badge/voice-100%25%20on--device-00d4ff?style=flat-square" alt="on-device voice"></a>
  <a href="#monorepo-layout"><img src="https://img.shields.io/badge/stack-AOSP%20LatinIME%20%2B%20TinyASR-7c3aed?style=flat-square" alt="stack"></a>
  <a href="#verification"><img src="https://img.shields.io/badge/network-zero%20Google%20STT%20calls-22c55e?style=flat-square" alt="no google stt"></a>
  <a href="#build"><img src="https://img.shields.io/badge/JDK-17-2563eb?style=flat-square" alt="jdk 17"></a>
  <a href="#license"><img src="https://img.shields.io/badge/license-MIT%20vendored%20deps-64748b?style=flat-square" alt="license"></a>
</p>

An Android keyboard in the style of Gboard with **100% local voice dictation**.
Speech recognition runs on the device with **TinyASR**, the open model
published by Telegram, with no dependency on Google's speech service. Everything works offline,
including swipe typing and local dictionary correction.

---

## Features

- **Fully offline.** The model (~37 MB) is bundled in the app and executed on
  the device through JNI (`libtinyasr_jni.so`). No network round-trip is
  required at any point.
- **Fast.** On a desktop CPU with two threads it runs about 25 times faster
  than real time. An optional OpenAI-compatible server backend can be enabled in
  the setup screen, with automatic fallback to the local model.
- **Portuguese by default.** Transcription uses `pt`. The bundled pack also
  recognizes English, Spanish and Italian, one language per dictation.
- **Local dictionary correction.** Unknown ASR words are compared with a
  3,000-word pt-BR frequency dictionary (edit distance 1-2, accent-insensitive)
  and replaced by the most frequent candidate. This is the local analogue of
  Gboard's SmartDictation layer, implemented in `DictionaryCorrector.java`.
- **Neural swipe typing.** A trained model decodes the gesture trace into real
  dictionary words. The canonical model and the training data live in
  `packages/ai-model`.
- **Gboard-like UI.** Suggestion strip, Material key caps, light/dark themes,
  accented-character popups, double-tap Shift for caps lock, spacebar cursor
  glide, emoji picker and a three-page symbol layout.
- **Adaptive silence detection.** Dictation stops after ~1 s of silence using
  the measured background noise level, so a fan or air conditioner does not
  cut speech off.
- **Local usage log.** Typed keys, swipe traces, dictation results, commits and
  user corrections are appended to a JSONL file in the app cache so future
  training runs can pair model output with what the user actually kept.
  Nothing is uploaded. See [Usage telemetry](#usage-telemetry).

## Models

Speech recognition uses a third-party model. The swipe model is trained for this
project and published on Hugging Face under the `gtihq` account. Both run fully
on-device.

| Model | Source | File | What it does |
| --- | --- | --- | --- |
| **TinyASR** | [`dkaraush/tinyasr`](https://github.com/dkaraush/tinyasr) (Telegram, Apache-2.0) | `en-es-it-pt.tzf` (~37 MB, 31 MB compressed) | Speech recognition in English, Spanish, Italian and Portuguese |
| **Omniglide** | [`gtihq/omniglide`](https://huggingface.co/gtihq/omniglide) | `swipe_model.bin` (~2 MB) | Neural swipe decoder trained on real Portuguese and English gesture traces |

`packages/ai-model/fetch-model.sh` downloads the speech models from a pinned
commit and checks them. The swipe model is versioned in this repository.

Word error rate on 120 clips of spontaneous Brazilian Portuguese (NURC-SP),
measured on a desktop CPU:

| Model | Size | Word error rate |
| --- | --- | --- |
| TinyASR | 37 MB | 14.4% |
| Parakeet TDT 0.6B v3 int8 | 487 MB | 13.6% |
| Fluid Speech Pro int8 | 801 MB | 10.9% |

Earlier versions used Whisper base (OmniVox Lite,
[`gtihq/omnivox-lite`](https://huggingface.co/gtihq/omnivox-lite)). On 25 of
those clips it had 30.0% of errors, against 17.9% for TinyASR.

Model cards and license notes live in [`releases/omnivox-lite`](releases/omnivox-lite/README.md)
and [`releases/omniglide`](releases/omniglide/README.md). The release binaries
are kept out of git; only the cards are versioned.

## What this project is (REA)

This repository contains reverse-engineering analyses of the reference
products:

1. **`docs/REA_VOICE_CURSOR.md`**: analysis of Voice Cursor, its speech model
   (faster-whisper `base`/int8), its interaction model (push-to-talk plus live
   transcript) and the decision to run speech recognition on the device.
2. **`docs/REA_GBOARD.md`**: analysis of the real Gboard APK (decompiled with
   jadx), showing where Gboard calls Google STT and the exact replacement point
   implemented here.
3. **`docs/REA_GBOARD_UI.md`**: analysis of the Gboard keyboard UI, reconstructed
   in `aosp-base`.

The project reproduces the *behaviour* of Gboard, not its proprietary binary.
Google's code cannot be redistributed, so the integration points are documented
and independently reimplemented here.

## Monorepo layout

```
morrow/
├── packages/
│   ├── app/                          # setup/launcher app (dev.gti.gboard)
│   │   ├── build.gradle              # Android module (AGP 8.5.2, NDK 28, CMake)
│   │   ├── settings.gradle           # standalone Gradle build for this package
│   │   ├── gradlew, gradle/          # Gradle 8.9 wrapper
│   │   ├── src/main/
│   │   │   ├── AndroidManifest.xml   # activities, provider, RECORD_AUDIO
│   │   │   ├── jni/voice/            # CMakeLists.txt of the voice engine
│   │   │   ├── java/dev/gti/gboard/  # SetupActivity, VoiceEngine, etc.
│   │   │   └── res/                  # strings, theme, icons
│   │   └── aosp-base/                # AOSP LatinIME (the installed keyboard)
│   │       ├── java/                 # LatinIME, KeyboardState, UsageLog, etc.
│   │       ├── native/               # AOSP dictionaries (JNI)
│   │       ├── morrow-jni/           # voice, swipe and AOSP JNI (CMakeLists)
│   │       └── gradlew               # independent wrapper
│   └── ai-model/                     # everything related to AI
│       ├── tinyasr/                  # vendored TinyASR engine in Rust (Apache-2.0)
│       ├── tinyasr-jni/              # JNI bridge shared by both apps
│       ├── models/                   # speech models (~39 MB, gitignored)
│       ├── openswipe-engine/         # vendored swipe engine (MIT)
│       ├── emoji-words/              # words that suggest emojis, and the script that builds the list
│       ├── gesture-training/         # swipe model training data and scripts
│       ├── swipe_model.bin           # trained neural swipe model (~2 MB)
│       └── fetch-model.sh            # downloads the speech models
└── docs/                             # REA artifacts, evidence and this README
    └── assets/banner.png             # rendered ASCII-art banner
```

## Prerequisites

- JDK 17 (`JAVA_HOME`)
- Android SDK with `platforms;android-34`, `build-tools;36.0.0`,
  `ndk;28.2.13676358`, `cmake;3.22.1` and `platform-tools`
- Rust, with the Android targets: `rustup target add aarch64-linux-android
  armv7-linux-androideabi x86_64-linux-android`
- A Gradle wrapper is included in `packages/app` (Gradle 8.9), so no global
  Gradle installation is needed

## Build

Run the commands from `packages/app`, which owns its own Gradle build:

```powershell
cd packages/app

# 1. first build only: download the speech models (Git Bash)
sh ../ai-model/fetch-model.sh

# 2. build the debug APK (3 ABIs: arm64-v8a, armeabi-v7a, x86_64)
.\gradlew.bat assembleDebug
# -> packages\app\build\outputs\apk\debug\app-debug.apk

# 3. optional: signed release APK
.\gradlew.bat assembleRelease
```

The keyboard itself is a separate Android application:

```powershell
cd packages\app\aosp-base
.\gradlew.bat assembleDebug
# -> packages\app\aosp-base\build\outputs\apk\debug\LatinIME-debug.apk
```

Both debug APKs are signed with Gradle's debug keystore and can be installed
directly with ADB.

## Install (ADB)

```bash
adb devices
adb install -r packages\app\build\outputs\apk\debug\app-debug.apk
adb install -r packages\app\aosp-base\build\outputs\apk\debug\LatinIME-debug.apk
adb shell ime set com.android.inputmethod.latin/.LatinIME
```

## Device setup

1. Open the **Gboard Local Voice** setup app.
2. **1) Enable keyboard** and tick "Gboard · Local Voice" under
   *Settings → Keyboard → Virtual keyboards*.
3. **2) Grant microphone** to allow `RECORD_AUDIO`.
4. **3) Test local dictation**: speak for about 4 s in Portuguese. The app
   records and transcribes **on the device** and displays the result, proving
   that Google's speech server is not involved.
5. Select the keyboard in any text field, press the mic key, speak, release,
   and the text is committed.

## Gboard-style interface

- Suggestion strip with three frequency-ranked words, toolbar and a colored mic
  button.
- Material key caps with rounded corners, pressed states and light/dark themes
  following the system.
- Tap inserts a character, long press opens accented popups, double-tap Shift
  toggles caps lock, spacebar glide moves the cursor, and horizontal swipe on
  the suggestion strip picks a word.
- A neural glide decoder replaces the geometric AOSP gesture fallback.
- Live stroke overlay shows the finger path and the decoded word while gliding.
- Three symbol pages (`ABC`, `?123`, `=\<`) plus an emoji picker.
- Dictation can be cancelled with an ✕ button before committing.
- Backspace repeats character by character when held.
- `TranscriptCleaner` removes speech-model artifacts such as `[BACKGROUND MUSIC]`.
- The waveform is driven by real microphone RMS, not a random animation.

## Usage telemetry

The IME appends structured events to
`/data/data/com.android.inputmethod.latin/cache/usage/usage_events.jsonl`:

| Event | Meaning |
| --- | --- |
| `key` | a key press, with code point and label |
| `swipe_decode` | downsampled gesture trace and raw decoder candidates |
| `swipe_top` | the top suggestion offered for the gesture |
| `voice` | raw dictation transcript, backend and measured inference time |
| `commit` | final text with its origin (`typed`, `swipe`, `voice`, `suggestion`) |
| `backspace` | deleted characters, linked to the commit being corrected |
| `suggestion_pick` | chosen word versus the original typed/swiped word |

Every event carries a timestamp, session id and sequence number, and ids link a
commit back to its gesture or dictation and forward to the corrections it
received. This is the structure needed to train the swipe model and the
corrector from real usage.

Data stays on the device. The log rotates at 4 MB. It can be disabled with the
`gti_usage_log` toggle in the setup app. A future release will add an opt-in
upload path to a server.

## Verification

- No Google STT socket is opened: the app never binds to a system speech
  service and never uses `android.speech.SpeechRecognizer`. The path is
  `AudioRecord → 16 kHz PCM → libtinyasr_jni.so (JNI) → text`.
- The setup screen self-test and the WAV test run the same pipeline as the
  keyboard. Trigger the WAV test headlessly with:
  `adb shell am start -n dev.gti.gboard/.SetupActivity --ez wavtest 1`.
- An emulator run in airplane mode produced a full transcription, which would
  be impossible with a network dependency. See
  `docs/evidence/device_selftest.md` and
  `docs/evidence/device_selftest_airplane.log`.
- `docs/VERIFICATION.md` and the evidence files were recorded with the earlier
  Whisper engine. With TinyASR, the setup app transcribed a 4.1 s clip in
  0.33 s on an x86_64 emulator. A run on a real phone is still missing.

## Unit tests

```powershell
cd packages/app
.\gradlew.bat testDebugUnitTest
```

26 JUnit tests cover transcript cleanup, waveform levels, glide tracking,
dictionary Levenshtein scoring and spatial decoder scoring. No device or
emulator is required.

## Notes and limitations

- The voice model recognizes one language per dictation and has a higher error
  rate in English than in Portuguese.
- It often misses rare names and nicknames.
- Live partial transcription uses the same context; on slow devices, increase
  `PARTIAL_EVERY_MS` in `DictationController.java`.
- The original Google Gboard and Samsung keyboards remain installed and are
  never modified.

## Extra vocabulary

`packages/app/aosp-base/java/res/raw/extra_words.tsv` holds chat, technology, infrastructure and
furry fandom words. Typing corrections and swipe both read it, so a new word goes in one line:
word, frequency (0 to 255) and, when it only makes sense in Portuguese, `pt`.

## Swiping in Portuguese and English

`swipe_words.tsv` holds the words of both languages. Its third column says how much more likely a
word is in English than in Portuguese. `SwipeLanguage` reads the last three words of the sentence and
favors the language they are in, so "we want to" and "eu tô" both work without switching keyboards.

**English must not get worse.** Before changing the model or the word list, score both languages with
whole sentences, English included. Checking only words shared by both languages hid a loss once.

The model is trained on about one million real swipes from the FUTO dataset (MIT), plus Portuguese
words built from pieces of those same real swipes. Steps, in `packages/ai-model/gesture-training/`:
`prep_big.py`, `stitch.py`, `train_big.py`.

## License

Third-party components are vendored under their own licenses:
TinyASR (Apache 2.0), Silero VAD model (MIT), OpenSwipe engine (MIT), and AOSP LatinIME
(Apache 2.0). See each vendored directory for its license file.

The swipe word and word pair lists were counted from the Portuguese and English transcripts
of Common Voice (CC0), and of FLEURS, Multilingual LibriSpeech and BRSpeech (CC BY 4.0).
They hold counts only, no sentences. `packages/ai-model/gesture-training/build_swipe_words.py`
builds them again.

## Coleta de dataset (apenas builds de debug)

O coletor em `packages/backend/` recebe, de builds **debug**, os dados brutos usados para
melhorar o teclado: áudio WAV do ditado, o texto original do reconhecimento e o
resultado da correção, gestos de swipe com o trace e a palavra decodificada, e
eventos da faixa de sugestões (qual posição foi escolhida, sugestões ignoradas,
bursts de backspace etc.). Nada disso é coletado em release, que não tem
permissão `INTERNET`. Não há botão de consentimento: debug envia sempre.

Os registros são gravados como JSONL em `/data` (com retenção de 30 dias).
`GET /v1/export` devolve todo o dataset e exige o header `X-Collector-Token`,
configurado no servidor por `COLLECTOR_EXPORT_TOKEN`. Sem token configurado,
o export fica desligado. Os uploads (`POST /v1/voice` com `meta` + `audio`,
`POST /v1/swipe`, `POST /v1/correction`) e `GET /healthz` continuam abertos
para o teclado de debug.

### Sistema de coordenadas dos swipes

Cada registro em `POST /v1/swipe` contém:

- `points`: `[x, y, t_ms]` por amostra, com `x` e `y` em **0..1 da área das
  letras** (a caixa que envolve os centros das teclas a-z e seus meios-tamanhos)
  e `t_ms` relativo ao início do gesto.
- `area`: `[minx, miny, maxx, maxy]`, a caixa das letras em 0..1 da caixa do
  teclado.
- `keys`: `[code, cx, cy, half_w, half_h]` por tecla, também em 0..1 da caixa do
  teclado, onde `code` é o código da letra.

O app normaliza os pontos antes de enviar, usando a geometria real capturada em
`SwipeDecoder.setLayoutFromKeyboard`. Assim o consumidor não precisa adivinhar
a caixa de conversão. O campo `kb` mantém as dimensões do teclado em pixels
(`largura x altura`) apenas como referência.

### Execução local

```powershell
powershell -ExecutionPolicy Bypass -File tools/run-collector.ps1
```

Isso escuta **apenas em `127.0.0.1:8080`**, sobre HTTP, com os dados em
`%TEMP%\gboard-collector-local`. É somente para teste local. Para apontar o
app debug para outro host, use o dialog "Voz: backend de transcrição" na tela
de setup (campos de URL e token do coletor).

### Deploy

O serviço roda na **h-server-1** (Tailscale `100.69.33.118`) como Swarm service,
com a imagem construída de `packages/backend/Dockerfile`. O Traefik em `c-oracle-server`
publica `https://morrow.gti.dev` (porta 443, sem porta customizada) e encaminha
para a porta publicada no routing mesh. Os manifests Terraform e as regras do
Grafana ficam no repositório `infra`, não aqui.

Configuração que **não** versionamos (executar no `c-oracle-server`):

1. `${HOME}/traefik/dynamic/routes.yml`: rota `morrow-collector` com
   `Host(\`morrow.gti.dev\`)`, `entryPoints: [web, websecure]`, `tls: {}` e
   upstream `http://100.87.110.100:<porta>`. O file provider recarrega sozinho.
2. Cloudflare: CNAME `morrow.gti.dev` -> `server.gti.dev`, **proxied**, zona em
   SSL **Full (strict)**. O Origin Certificate do Traefik precisa cobrir
   `morrow.gti.dev` (use o wildcard `*.gti.dev`).
3. O token `X-Collector-Token` vem de `secret/infra/morrow-collector` via
   `scripts/vault-env.sh` e é injetado no serviço pelo Terraform. Nunca entre
   com o token no repositório.

Verificação:

```bash
curl -H "X-Collector-Token: ..." https://morrow.gti.dev/healthz
curl -H "X-Collector-Token: ..." http://100.69.33.118:<porta>/healthz   # via Tailscale
```

O coletor é um serviço de **debug**. Não publique a porta em roteador e não
instale APKs de debug em aparelhos de terceiros: o token fica no APK e pode ser
extraído.

## Notas e limitações

- O modelo de voz reconhece um idioma por ditado e erra mais em inglês do que em
  português. Também costuma errar nomes raros e apelidos.
- A transcrição parcial ao vivo (a cada ~2,5 s) usa o mesmo contexto; em
  aparelhos muito modestos aumente `PARTIAL_EVERY_MS` em
  `DictationController.java`.
- O projeto replica o *comportamento* do Gboard (teclado + ditado local), não
  o binário proprietário do Gboard (código Google sob licença proprietária ,
  não pode ser redistribuído; por isso o REA documenta os pontos de
  integração e este app os reimplementa de forma independente).
