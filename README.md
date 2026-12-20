# YaBoard

Personal Android keyboard. English QWERTY with autocomplete, Cangjie 3 and
Quick for Traditional Chinese, Gboard-style dark UI, offline voice dictation.

## Install

1. Build: `.\gradlew.bat :app:assembleDebug` (needs JDK 17 and an Android SDK;
   `local.properties` or `ANDROID_HOME` must point at the SDK).
2. Install `app/build/outputs/apk/debug/app-debug.apk`.
3. Open YaBoard, tap "Enable keyboard", then "Grant microphone".
4. Switch to YaBoard. The bottom-left pill cycles EN, Cangjie 3, then Quick.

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

The mic button runs sherpa-onnx locally. English uses the small streaming
zipformer. Cangjie/Quick uses the Cantonese-first offline Wenet model, which also
recognizes Mandarin. Output passes through a compact OpenCC phrase and character
dictionary to stay Traditional. Models download on first use into app-private
storage; YaBoard settings can start those downloads explicitly. Five seconds of
silence stops dictation automatically.
