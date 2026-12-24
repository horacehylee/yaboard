# Play Store listing copy

## App title (30 char max)

YaBoard Keyboard

## Short description (80 char max)

A keyboard that learns your words, dictates offline, and keeps history.

## Full description

YaBoard is a keyboard that learns on your phone, not on a server.

Type or dictate a word once and it climbs the suggestion bar. Open the Learned words screen anytime to see the exact list the keyboard picked up, and delete anything you don't want there. No account, no analytics, nothing uploaded.

Voice typing runs entirely on device. YaBoard streams recognition through sherpa-onnx: English on a small zipformer model, Cantonese on an offline Wenet model that also understands Mandarin. Dictation works in a tunnel, on a plane, or with data off. It stops itself after five seconds of silence.

Built for English and Traditional Chinese in one keyboard:

- Keys show Cangjie radicals next to their letters.
- Quick mode (first and last code letters) is one setting away for faster Cantonese typing.
- Dictated Chinese stays Traditional through a compact OpenCC pass.
- The pill in the bottom-left switches between English and your Chinese mode.

The details that make a keyboard feel good:

- Clipboard history: copy anything and find it later. Pin what matters, tap to paste, and choose how long unpinned items stay (1, 5, or 30 days).
- Emoji sheet with recents, category chips, and keyword search. Type "confetti" to find the party popper without scrolling.
- Password autofill chips rendered by your password manager. YaBoard displays them and never reads the credentials.
- Low memory: dictionaries are memory-mapped, so the keyboard holds roughly the dictionary file sizes.

Getting started takes one minute: install, tap Enable keyboard, grant microphone, switch. Voice models download once on first use into app-private storage.

## Graphics notes

- App icon: `icon-play-512.png` (512x512, full-bleed square; the store applies its own mask).
- Feature graphic: 1024x500 recommended. Darken `#0B1220` to `#16234A` gradient, center the keycap art, headline "Learns your words. Dictates offline."
- Screenshots: keyboard with suggestion chips (learning), mic dictating with waveform (offline voice), clipboard history page, emoji sheet, autofill chips.

## Launch blurbs

**X/Mastodon:** YaBoard: an Android keyboard that learns your words on the phone and dictates offline. Cantonese Cangjie/Quick included. No cloud, no analytics. github.com/horacehylee/yaboard

**Reddit (r/androidapps, r/Cantonese):** I built a keyboard that learns locally and does voice typing with no internet. English autocomplete that boosts the words you actually use, plus Cangjie 3 and Quick for Traditional Chinese, streaming on-device dictation, clipboard history with retention limits, and autofill chips that never expose your passwords. It's free, no ads, no analytics. APK in the repo.
