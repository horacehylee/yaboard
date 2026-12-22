<p align="center">
  <img src="marketing/icon-512.png" width="96" alt="YaBoard icon: a blue keycap with a white Y and voice waves">
</p>

# YaBoard

The Android keyboard that learns your words as you use it, dictates offline, and keeps your clipboard and passwords to itself.

Every keyboard claims to learn you. Most do it by sending your typing to a server. YaBoard learns on the phone: the words and phrases you type or dictate get boosted in the suggestion bar, and you can open the Learned words screen and read exactly what it picked up. Delete anything you don't like.

Voice typing streams on device through sherpa-onnx, so it works in a tunnel, on a plane, or anywhere with no signal. English uses a small streaming zipformer; Cangjie/Quick dictation uses a Cantonese-first offline model that also understands Mandarin. Models download once, then never need the network again.

## Why install it

- **It learns your words, locally.** Typing or dictating a word boosts its ranking for next time. The Learned words screen shows the list; nothing leaves the phone.
- **Voice dictation that works offline.** Streaming recognition runs on device. Five seconds of silence stops it automatically, so you never hunt for the stop button.
- **English and Traditional Chinese in one keyboard.** Keys show Cangjie radicals, Quick mode is one setting away, and output stays Traditional through a compact OpenCC pass. The bottom-left pill switches modes.
- **A clipboard with a memory.** Copy anything while the keyboard is up and it lands in a Gboard-style history page: pin what matters, tap to paste, and unpinned items roll off after 1, 5, or 30 days, your choice.
- **Emoji that keep up.** A floating emoji sheet with recents on top, category chips, and keyword filtering: type "laugh" or "confetti" to find the right one without scrolling.
- **Passwords it never sees.** As an inline-autofill IME, YaBoard renders chips from your password manager (Bitwarden and friends). The manager draws the suggestion; YaBoard never touches the credentials.

There is no account, no ad, and no analytics. RAM stays low because dictionaries are memory-mapped: the keyboard holds roughly the dictionary file sizes, nothing more.

## Install

1. Build: `.\gradlew.bat :app:assembleDebug` (needs JDK 17, `local.properties` or `ANDROID_HOME` must point at the SDK).
2. Install `app/build/outputs/apk/debug/app-debug.apk`.
3. Open YaBoard, tap "Enable keyboard", then "Grant microphone".
4. Switch to YaBoard. The bottom-left pill toggles EN and your chosen Chinese mode (Cangjie 3 by default; pick Quick in YaBoard settings).

Voice models download on first use into app-private storage; YaBoard settings can start those downloads explicitly.

## How it works

### Cantonese typing (Cangjie 3 / Quick)

Keys show Cangjie radicals with their letters. Space picks the first candidate; tapping a candidate commits it and boosts its future ranking (stored locally). Mode choice persists across restarts.

### Dictionary

`scripts/gen-cjk-en.ps1` rebuilds the dictionaries: Cangjie 3 from the ibus table, Quick derived as first+last code letter with common chars hand-weighted, English from google-10000. The engine memory-maps each file as raw bytes with an offset index, so RAM stays at roughly the file sizes.

### Voice

The mic button runs sherpa-onnx locally. English uses the small streaming zipformer. Cangjie/Quick uses the Cantonese-first offline Wenet model, which also recognizes Mandarin. Output passes through a compact OpenCC phrase and character dictionary to stay Traditional. Five seconds of silence stops dictation automatically.

English words come out sentence-cased in both modes. "Voice replacements" in settings swaps words the model gets wrong for your own spelling (喺→係 and 啲→d ship by default); add a rule for any recurring mishearing.

### Password autofill

YaBoard is an inline-autofill IME (Android 11+). Set Bitwarden (or another password manager) as the system autofill service and enable its inline option; username and password suggestions then appear as chips in the strip above the keyboard. Suggestions are rendered by the password manager itself; YaBoard never sees or handles the credentials.

### Clipboard

The toolbar clipboard icon opens a Gboard-style page: pinned items on top, recent below. Copying while the keyboard is visible captures text (the IME is the Android 10+ clipboard exemption; password-manager-flagged sensitive clips are skipped). Tap a row to paste, pin to keep it past retention, delete with the cross. Unpinned history rolls off after 1, 5 (default), or 30 days, choosable in YaBoard settings.

### Emoji

The toolbar smiley opens a floating emoji sheet above the keyboard (Gboard-style): Recent on top, category quick-jump chips, then a scrollable grid. Type with the keys to filter by keyword (laugh, confetti, cry); the cross clears the search, and tapping an emoji inserts it and records it under Recent. The smiley button toggles the sheet and shows an accent pill while it is open.

### Icon

`scripts/gen-icon.mjs` regenerates the launcher icon renders. The adaptive icon layers are hand-written vectors under `app/src/main/res`; see [marketing/README.md](marketing/README.md) for the full asset inventory.
