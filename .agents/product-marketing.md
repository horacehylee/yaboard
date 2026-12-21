# Product Marketing Context

**Document version:** v1
**Last updated:** 2026-12-21

## Product Overview
**One-liner:** YaBoard is an Android keyboard that learns your words as you type and dictates offline.
**What it does:** It is a full input method: English QWERTY with autocomplete, Cangjie 3 and Quick for Traditional Chinese, streaming voice dictation that runs on device, a clipboard history page, and an emoji sheet with keyword search. Everything learns and runs locally; nothing is typed to a cloud.
**Product category:** Android keyboard (input method app).
**Product type:** Free, open, personal project. No accounts, no ads, no analytics.
**Business model:** None. Distribution is source builds today, a store listing next.

## Target Audience
**Target companies:** Not a B2B product. Audience is individual Android users.
**Decision-makers:** The phone owner.
**Primary use case:** Bilingual English/Cantonese typing that stays private and works with no signal.
**Jobs to be done:**
- Type faster with fewer correction taps because the keyboard learns my words.
- Dictate messages hands-free on the MTR or a plane, with no internet.
- Switch between English and Traditional Chinese (Cangjie 3 / Quick) in one tap.
**Use cases:**
- Commuter dictation: record a message with no connectivity.
- Sensitive typing: passwords via inline autofill chips, clipboard with retention limits.
- Emoji-heavy chat with recent emoji and keyword search.

## Personas
Not applicable (B2C).

## Problems & Pain Points
**Core problem:** Popular keyboards learn from users by sending data to the cloud, and their best features (voice, prediction) die offline.
**Why alternatives fall short:**
- Gboard: strong UX but cloud-dependent for voice and personalization; no Cantonese dictation offline.
- SwiftKey: cloud-synced learning history.
- Open-source keyboards: rarely have working offline voice or decent Cangjie/Quick.
**What it costs them:** Lost dictation when offline, typing re-corrections, and the feeling of being logged.
**Emotional tension:** "My keyboard knows too much and still fails me in a tunnel."

## Competitive Landscape
**Direct:** Gboard — falls short because learning and voice live in Google's cloud.
**Secondary:** SwiftKey/Microsoft SwiftKey — falls short because personalization syncs through a Microsoft account.
**Indirect:** Plain AOSP keyboard with no learning — falls short because nothing adapts and voice input is absent.

## Differentiation
**Key differentiators:**
- Learning is local and visible: typed and dictated words get boosted, and the Learned words screen shows exactly what was picked up.
- Voice is streaming and on device (sherpa-onnx): English zipformer, Cantonese-first Wenet, Mandarin also recognized. Five seconds of silence stops dictation automatically.
- Traditional Chinese output stays Traditional through a compact OpenCC pass.
- Password autofill renders manager-provided chips; YaBoard never sees the credentials.
- Clipboard history with pinning and 1/5/30-day retention the user chooses.
**How we do it differently:** Dictionaries memory-map as raw bytes with an offset index, so RAM stays near file size. Models download once into app-private storage.
**Why that's better:** The keyboard works in a tunnel, on a plane, and for anyone who does not want their words on someone else's server.
**Why customers choose us:** Local learning plus offline voice in one keyboard is a combination the big keyboards do not ship.

## Objections
| Objection | Response |
|-----------|----------|
| "Voice models must be huge." | Models download once into app-private storage, only when you ask. Dictation then works offline forever. |
| "If it learns, it's spying on me." | Learning is a local word list you can open and read (Learned words screen). No network calls carry your typing. |
| "Chinese coverage will be thin." | Cangjie 3 comes from the ibus table; Quick is derived with common characters hand-weighted. Candidates boost from your own usage. |

**Anti-persona:** Users who want cloud sync, GIF search, stickers, or stickers-adjacent social features. YaBoard deliberately ships none.

## Switching Dynamics
**Push:** Cloud keyboards lose voice and personalization offline and log typing.
**Pull:** Local learning, offline streaming dictation, bilingual EN/Chinese in one keyboard.
**Habit:** Years of Gboard muscle memory; people reach for what shipped with the phone.
**Anxiety:** Prediction quality and typing speed may dip during the first days while the local word list builds.

## Customer Language
No interviews yet; the phrases below are hypotheses to validate, not quotes.
**How they describe the problem:**
- "Voice typing never works on the MTR."
- "I don't want my keyboard sending everything upstream."
**How they describe us (expected):**
- "It learned my words in a week."
- "Dictates with no signal."
**Words to use:** learns, offline, on device, streaming, clipboard history, Cangjie, Quick, Traditional, autofill chips.
**Words to avoid:** AI-powered, seamless, smart, revolutionize.
**Glossary:**
| Term | Meaning |
|------|---------|
| Cangjie 3 | Radical-based Chinese input method; YaBoard reads keys as letters plus radicals. |
| Quick | Simplified Cangjie (first and last code letters) for faster Cantonese typing. |
| Learned words | Local list of words and phrases the keyboard boosted from your typing and dictation. |

## Brand Voice
**Tone:** Direct, calm, technical without jargon.
**Style:** Plain sentences. Name the mechanism, not the feeling.
**Personality:** Quiet, precise, local-first.

## Proof Points
**Metrics:**
- RAM for dictionaries stays at roughly file size (memory-mapped bytes with an offset index).
- Dictation stops itself after five seconds of silence.
- Models download once; dictation then needs no network.
**Customers:** None yet.
**Testimonials:** None yet; do not invent any.
**Value themes:**
| Theme | Proof |
|-------|-------|
| Learns locally | Boosted candidates plus the Learned words screen you can open and clear. |
| Works offline | On-device streaming voice; dictionaries memory-mapped in RAM. |
| Respects secrets | Autofill chips rendered by the password manager; sensitive clips skipped from clipboard history. |

## Goals
**Business goal:** Get the keyboard onto phones and kept as the default IME.
**Conversion action:** Install, enable in system settings, grant microphone.
**Current metrics:** None tracked.

## Changelog
*Newest first. One line per revision: what changed and why.*
- v1 (2026-12-21) — Initial context, auto-drafted from the codebase and README.
