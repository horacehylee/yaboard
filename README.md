# YaBoard

Personal Android keyboard. English QWERTY with autocomplete, Cangjie 3 and
Quick (速成) for Traditional Chinese, Gboard-style dark UI, voice dictation panel.

## Install

1. Build: `.\gradlew.bat :app:assembleDebug` (needs JDK 17 and an Android SDK;
   `local.properties` or `ANDROID_HOME` must point at the SDK).
2. Install `app/build/outputs/apk/debug/app-debug.apk`.
3. Open YaBoard, tap "Enable keyboard", then "Grant microphone".
4. Switch to YaBoard. The bottom-left pill cycles EN → 倉 (Cangjie 3) → 速 (Quick).

## Cantonese typing (Cangjie 3 / Quick)

Keys show Cangjie radicals with their letters. Space picks the first candidate;
tapping a candidate commits it and boosts its future ranking (stored locally).
Mode choice persists across restarts.

## Dictionary

`scripts/gen-cjk-en.ps1` rebuilds the dictionaries: Cangjie 3 from the ibus
table, Quick derived as first+last code letter with common chars hand-weighted,
English from google-10000. The engine memory-maps each file as raw bytes with
an offset index, so RAM stays at roughly the file sizes.

## Voice

The mic button opens a dictation panel backed by the system recognizer
(Cantonese quality depends on the device). `VoicePanel` is the seam for a
sherpa-onnx streaming model later: swap the recognizer, keep the panel.
