# CHANGES

This file documents SLY modifications from upstream `termux/termux-app`.

## 0.1.0-beta (2026)
- Rebranded app as **SLY — Terminal AI** (`com.sneezerray.sly`) for side-by-side installation with Termux.
- Added SLY greenish-teal ChatGPT-style mobile UI (chat, history drawer, model picker, setup, settings).
- Added OpenCode auto-config/installer/startup flow (`opencode serve` on `127.0.0.1:4096`) with local server password generation.
- Added API Keys & Providers settings screen with encrypted on-device storage (Android Keystore / EncryptedSharedPreferences).
- Added Terms of Service / Privacy / Support screens with contact `sneezerray@gmail.com`.
- Added OpenCode update check/install actions and restart behavior.
- Set `minSdkVersion 24` (Android 7.0+) and universal ABI support.
- Added adaptive launcher icon generated from SLY logo (`>_` + sparkle mark, teal theme).
- Added GitHub Actions workflow to build and publish beta APK releases.
- Preserved GPLv3 license and upstream Termux notices.
