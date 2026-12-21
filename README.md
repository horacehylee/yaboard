# YaBoard

Personal Android keyboard. English QWERTY with autocomplete, Cangjie 3 and
Quick for Traditional Chinese, Gboard-style dark UI, offline voice dictation.

## Install

1. Build: `.\gradlew.bat :app:assembleDebug` (needs JDK 17 and an Android SDK;
   `local.properties` or `ANDROID_HOME` must point at the SDK).
2. Install `app/build/outputs/apk/debug/app-debug.apk`.
3. Open YaBoard, tap "Enable keyboard", then "Grant microphone".
4. Switch to YaBoard. The bottom-left pill toggles EN and your chosen Chinese
   mode (Cangjie 3 by default; pick Quick in YaBoard settings).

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

## Password autofill

YaBoard is an inline-autofill IME (Android 11+). Set Bitwarden (or another
password manager) as the system autofill service and enable its inline option;
username and password suggestions then appear as chips in the strip above the
keyboard. Suggestions are rendered by the password manager itself; YaBoard
never sees or handles the credentials.

## Clipboard

The toolbar clipboard icon opens a Gboard-style page: pinned items on top,
recent below. Copying while the keyboard is visible captures text (the IME is
the Android 10+ clipboard exemption; password-manager-flagged sensitive clips
are skipped). Tap a row to paste, pin to keep it past retention, delete with
the cross. Unpinned history rolls off after 1, 5 (default), or 30 days,
choosable in YaBoard settings.

## Emoji

The toolbar smiley opens a floating emoji sheet above the keyboard
(Gboard-style): Recent on top, category quick-jump chips, then a scrollable
grid. Type with the keys to filter by keyword (laugh, confetti, cry); the
cross clears the search, and tapping an emoji inserts it and records it under
Recent. The smiley button toggles the sheet and shows an accent pill while it
is open.
