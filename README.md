# YaBoard

Personal Android keyboard. English QWERTY plus toneless Jyutping input for
Traditional Chinese, dark-only theme, voice dictation panel.

## Install

1. Build: `.\gradlew.bat :app:assembleDebug` (needs JDK 17 and an Android SDK;
   `local.properties` or `ANDROID_HOME` must point at the SDK).
2. Install `app/build/outputs/apk/debug/app-debug.apk`.
3. Open YaBoard, tap "Enable keyboard", then "Grant microphone".
4. Switch to YaBoard, tap `粵` on the bottom row to type Jyutping.

## Cantonese typing

Type romanization without tones, for example `neihou` shows 你好. Space picks
the first candidate. `n`/`l` and `ng`/zero-initial merges are fuzzy-matched.
Tapping a candidate commits it and boosts its future ranking (stored locally).

## Dictionary

`scripts/gen-dict.ps1` rebuilds `app/src/main/assets/cantonese.tsv` from
rime-cantonese plus `scripts/cantonese-extra.txt` hand-curated words. The
engine memory-maps the file as raw bytes with an offset index, so RAM stays at
roughly the file size.

## Voice

The mic button opens a dictation panel backed by the system recognizer
(Cantonese quality depends on the device). `VoicePanel` is the seam for a
sherpa-onnx streaming model later: swap the recognizer, keep the panel.
