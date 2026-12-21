# SLY — Terminal AI

**SLY** is a GPLv3 fork of [`termux/termux-app`](https://github.com/termux/termux-app) that wraps [OpenCode](https://github.com/anomalyco/opencode) in a clean, ChatGPT-style mobile interface with SLY's greenish-teal theme.

[![Build & Release SLY Beta](https://github.com/sneezerray/sly-terminal-ai/actions/workflows/release-beta.yml/badge.svg)](https://github.com/sneezerray/sly-terminal-ai/actions/workflows/release-beta.yml)
[![Build & Release SLY](https://github.com/sneezerray/sly-terminal-ai/actions/workflows/release.yml/badge.svg)](https://github.com/sneezerray/sly-terminal-ai/actions/workflows/release.yml)

## What's new

- **Animated four-stage first-launch setup** — Linux core, OpenCode engine, configuration and a celebratory welcome. Rotating cool tech facts, pulsing teal glow, shimmering progress and green checkmarks. No manual terminal commands.
- **Reliable OpenCode install** — Termux repo installer first, automatic npm / official-script fallbacks, `opencode --version` verification before `opencode serve --hostname 127.0.0.1 --port 4096`, and a **30-second** health check with one-second retries for slower phones such as the Galaxy A06.
- **Clear retry flow** — any failure shows a human-readable message and a one-tap **Retry Setup** button. Full step-by-step output is logged to `~/.sly/setup.log`.
- **ChatGPT-style chat** — minimal top bar with history drawer, pill-shaped model picker and New Chat; empty-state greeting with starter prompt chips; floating rounded prompt box with attach and animated send; bouncing typing indicator and word-by-word reply reveal; haptics and `Connected!` / `Copied!` toasts.
- **Provider accordions** — OpenAI, Anthropic, Gemini, OpenRouter, DeepSeek, Groq, xAI, Mistral and a custom OpenAI-compatible endpoint, each with a green/gray status dot. Keys stay encrypted on-device with Android Keystore / EncryptedSharedPreferences.
- **Terminal hidden by default** — enable it under **Settings → Developer Options → Show Terminal**.
- **Notifications** — live install/update progress, completion alerts and APK build success/failure notifications (Android 8+ channels, Android 13+ runtime prompt).
- **Official app icon** — `assets/sly_logo.jpg` is resized into all launcher densities and adaptive round icons by GitHub Actions on every build. The placeholder vector icon is gone.
- **Upstream-compatible execution** — targets Android 9 (API 28) like upstream Termux GitHub/F-Droid builds so `execve()` works from `files/usr/bin`; `minSdkVersion 24` and `compileSdkVersion 36` are unchanged. Bootstrap extraction explicitly chmods `usr/bin/*`, `usr/libexec/*` and `usr/lib/*.so*`, and SLY re-chmods `usr/bin/*` if `bash` ever loses its executable bit.
- **Dual releases** — production `com.sneezerray.sly` and beta `com.sneezerray.sly.beta` install side by side.

- **Direct GitHub self-update** — SLY checks `/releases/latest` (Production) or `/releases` (Beta) on launch and from **Settings → About & Legal → Check for App Updates**. A rebuilt APK with the same `v0.1.0` tag is detected via its `updated_at` timestamp and the embedded build timestamp. A teal banner/dialog offers **Download & Install**; the APK streams with live progress and opens through Android's installer via `FileProvider`.
- **Clean first launch** — the bundled Termux bootstrap is extracted automatically before `bash` or `pkg` is ever invoked, and All Files Access is requested only once so Retry never loops back to Settings.

## Downloads

- **Production:** https://github.com/sneezerray/sly-terminal-ai/releases/tag/v0.1.0
- **Beta:** https://github.com/sneezerray/sly-terminal-ai/releases/tag/v0.1.0-beta

Workflows: [`release.yml`](.github/workflows/release.yml) (`workflow_dispatch` with `both` / `beta` / `production`, plus `v*` tags) and [`release-beta.yml`](.github/workflows/release-beta.yml).

Everything is built in GitHub Actions — no Android SDK, Gradle caches or build artifacts are kept on your device.

## Legal & source

- Application ID: `com.sneezerray.sly` (beta: `com.sneezerray.sly.beta`)
- Maintainer: **Sneezer Ray** (`sneezerray@gmail.com`)
- License: **GPLv3** — [`LICENSE.md`](LICENSE.md), [`NOTICE.md`](NOTICE.md), [`CHANGES.md`](CHANGES.md), [`TERMS_OF_SERVICE.md`](TERMS_OF_SERVICE.md)
- Source: https://github.com/sneezerray/sly-terminal-ai
- OpenCode: [`anomalyco/opencode`](https://github.com/anomalyco/opencode) (MIT)

> SLY is beta software. Review AI-generated commands, code and APKs before running or distributing them.
