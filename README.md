<p align="center">
  <img src="marketing/icon-512.png" width="96" alt="YaBoard icon: a blue keycap with a white Y and voice waves">
</p>

# YaBoard

YaBoard means "yet another keyboard". It is an Android keyboard that learns your words on the phone, dictates offline, and covers English and Traditional Chinese in one layout. No account, no ads, no analytics.

## Why another keyboard

The keyboard that ships with your phone learns by sending your typing to a server, and its best tricks stop working when the signal does. Voice typing dies in a tunnel or on a plane. Suggestions stop improving the moment the connection drops. Open-source keyboards keep everything local, but most ship no working voice input and thin Cangjie or Quick support.

YaBoard takes the middle path. Everything runs on the phone:

- **It learns your words, locally.** Words and phrases you type or dictate get boosted in the suggestion bar. Long-press any suggestion to suggest it less, ban it outright, or forget its learned code combo; the Hidden suggestions screen lists everything you suppressed so you can restore or adjust it.
- **Voice dictation works offline.** Recognition streams through sherpa-onnx on the device. Five seconds of silence stops dictation automatically, so there is no stop button to hunt for.
- **English and Traditional Chinese in one keyboard.** Keys show Cangjie radicals, Quick mode is one setting away, and output passes through a compact OpenCC dictionary to stay Traditional. Cangjie 3 keeps composing across characters, so 日十日一一女 offers 早晨, and the phrases you commit most get learned and top their codes next time. Chain typing (連打) composes several characters from one code run; turn it off in settings for one character per commit, with next-character suggestions after each. The globe key at the bottom left toggles between English and Chinese; the pill on the space bar shows the active mode.
- **A clipboard with a memory.** Copying while the keyboard is up lands in a Gboard-style history page. Pin what matters, tap to paste, and unpinned items roll off after 1, 5 (default), or 30 days.
- **An emoji sheet that learns your favorites.** The sheet takes the keyboard's place, recents rank by how often you use them so your favorites keep their spot, and category chips jump between groups.
- **Passwords it never sees.** YaBoard renders inline-autofill chips from your password manager (Bitwarden and friends). The manager draws the suggestion, so the keyboard never touches the credentials.

Dictionaries are memory-mapped, so RAM stays close to the dictionary file sizes.

## Screenshots

| | |
|---|---|
| ![Suggestions from a local dictionary while typing](marketing/screenshots/typing.png)<br>*Suggestions come from a local dictionary and your own usage.* | ![Cangjie keys with candidates](marketing/screenshots/cangjie.png)<br>*Cangjie 3 keys. Typing 人弓火 offers 你.* |
| ![Offline dictation bar](marketing/screenshots/voice.png)<br>*Streaming dictation runs on the device, no network needed.* | ![Clipboard history page](marketing/screenshots/clipboard.png)<br>*Clipboard history with pinning, search, and expiry.* |
| ![Emoji sheet with categories](marketing/screenshots/emoji.png)<br>*Emoji sheet with recents, category chips, and keyword search.* | ![Learned words screen](marketing/screenshots/learned.png)<br>*Every word the keyboard picked up, ready to inspect or delete.* |
| ![Theme picker](marketing/screenshots/themes.png)<br>*Presets, a color grid, and custom accent themes.* | |

## Build and install

1. Build: `.\gradlew.bat :app:assembleDebug` (needs JDK 17, `local.properties` or `ANDROID_HOME` must point at the SDK).
2. Install the per-ABI APK for your device: `app/build/outputs/apk/debug/yaboard-0.1.0-arm64-v8a-debug.apk` on a phone (`x86_64` for an emulator, `universal` for one APK that runs anywhere).
3. Open YaBoard, tap "Enable keyboard", then "Grant microphone".
4. Switch to YaBoard. Pick Quick instead of Cangjie 3 in YaBoard settings if you prefer it.

Voice models download on first use into app-private storage. YaBoard settings can start those downloads explicitly.

## How it works

### Dictionary

`scripts/gen-cjk-en.ps1` rebuilds the dictionaries: Cangjie 3 from the ibus table, Quick derived as first and last code letters with common characters hand-weighted, English from google-10000, Cangjie 3 phrases from the rime-essay word frequencies, and a separate Cantonese phrase file from the rime-cantonese word frequencies, both keyed by concatenated per-character codes. The composer segments a code buffer into per-character codes, scores char chains against phrase keys, tolerates one wrong radical per segment, and the commits you repeat boost their own code-to-phrase pairs. The engine memory-maps each file as raw bytes with an offset index, so RAM stays at roughly the file sizes.

Suppressed suggestions live in a small overlay list next to the learned files. "Suggest less" demotes a word to the tail of every candidate list; "Never suggest" hides it from suggestions and autocorrect. The bundle dictionaries stay untouched, so restoring an entry is one tap.

### Credits

- Cangjie 3 table: [ibus-table-chinese](https://github.com/definite/ibus-table-chinese).
- Phrase frequencies: [rime-essay](https://github.com/rime/rime-essay) (LGPL-3.0).
- Cantonese word frequencies: [rime-cantonese](https://github.com/rime/rime-cantonese) by CanCLID (CC BY 4.0).
- Simplified-to-Traditional tables: [OpenCC](https://github.com/BYVoid/OpenCC).

### Voice

The mic button runs sherpa-onnx locally. English uses a small streaming zipformer. Cangjie and Quick mode uses the Cantonese-first offline Wenet model, which also recognizes Mandarin. Output passes through a compact OpenCC phrase and character dictionary to stay Traditional. English words come out sentence-cased in both modes. "Voice replacements" in settings swaps words the model gets wrong for your own spelling (two rules ship by default); add a rule for any recurring mishearing.

### Password autofill

YaBoard is an inline-autofill IME (Android 11+). Set Bitwarden (or another password manager) as the system autofill service and enable its inline option. Username and password suggestions then appear as chips in the strip above the keyboard. The password manager renders them, and YaBoard never sees or handles the credentials.

### Clipboard

The toolbar clipboard icon opens the history page: pinned items on top, recent below. Copying while the keyboard is visible captures text (the IME holds the Android 10+ clipboard exemption; password-manager-flagged sensitive clips are skipped). Tap a row to paste, pin to keep it past retention, delete with the cross. Unpinned history rolls off after 1, 5 (default), or 30 days.

### Emoji

The toolbar smiley opens an emoji sheet that takes the keyboard's place; the toolbar band stays exactly where it was, with a pill on the smiley while the sheet is open. Recent emoji rank by use count, so frequently used ones keep the position you learned; the strip re-sorts only when the sheet opens, never while you are tapping. Category chips jump between groups, and tapping an emoji inserts it and counts toward Recent.

### Startup behavior

Every keyboard launch must honor the startup setting: the keyboard opens on the language it resolves to (EN, Cangjie, Quick, or last used), the symbols page is never restored, and the emoji and clipboard sheets are always closed. This applies to a fresh field and to a relaunch after the keyboard was hidden. Sheets borrow the keyboard's slot, so a relaunch always resets the strip back to the typing surface. Any change to input startup must keep this invariant; it is enforced in `ImeService` (`onStartInputView` and `onWindowShown`).

### Icon

`scripts/gen-icon.mjs` regenerates the launcher icon renders. The adaptive icon layers are hand-written vectors under `app/src/main/res`; see [marketing/README.md](marketing/README.md) for the full asset inventory.
