# AGENTS.md

## Build and tests

- Run gradle through `scripts/build.ps1 [tasks]` (for example
  `scripts/build.ps1 :app:testDebugUnitTest :app:assembleDebug`). It captures
  the full log, prints the tail, and only reports success when BUILD
  SUCCESSFUL is in the log. Never pipe gradle through truncating filters:
  `Select-Object -First` kills the build mid-run and leaves a stale APK that
  still installs with "Success".
- Behavior coverage belongs in unit tests under `app/src/test`. Prefer a new
  unit test over an emulator check.

## Emulator smoke verification

The emulator is only a final smoke pass for a change, never the test bed.
`adb` comes from PATH or `sdk.dir` in `local.properties`.

- `scripts/ime-reset.ps1` — build, install (hash-verified against the device
  copy), select YaBoard as the IME, open the Contacts search field, wait for
  the keyboard. Run this first.
- `scripts/ime-state.ps1` — prints the live keyboard state (mode, buffer,
  candidates, field text around the cursor) and the visible key map as
  logcat text. This is the verification interface: assert on this output,
  not on screenshots.
- `scripts/ime-key.ps1 <key> [<key>...]` — tap keys by name from the key map
  (letters, digits, space, del, globe, symbols, page, enter). Re-run
  ime-state after page switches: the key map is per visible page.
- Screenshots only when a smoke step fails or when explicitly requested.
