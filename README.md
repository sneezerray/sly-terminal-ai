# SLY — Terminal AI

**SLY** is a legally compliant GPLv3 fork of [`termux/termux-app`](https://github.com/termux/termux-app) that wraps [OpenCode](https://github.com/anomalyco/opencode) in a clean, ChatGPT-style mobile interface using SLY's greenish-teal theme.

[![Build & Release SLY Beta](https://github.com/sneezerray/sly-terminal-ai/actions/workflows/release-beta.yml/badge.svg)](https://github.com/sneezerray/sly-terminal-ai/actions/workflows/release-beta.yml)

## Features

- **ChatGPT-style chat UI** — conversation stream, model picker, history drawer, floating prompt input, copyable Markdown/code blocks.
- **OpenCode backend** — automatically installs/configures OpenCode and starts `opencode serve` locally on `127.0.0.1:4096` with a generated `OPENCODE_SERVER_PASSWORD`.
- **Onboarding** — first-launch setup verifies/installs bootstrap packages, `curl`, `git`, `ripgrep`, and OpenCode; requests storage access; writes `~/.config/opencode/cli.json` with `agent.cycle` remapped to `TAB` for soft keyboards; requires Terms of Service & Privacy acceptance.
- **API Keys & Providers** — OpenAI, Anthropic, Google Gemini, OpenRouter, DeepSeek, Groq, xAI, Mistral, plus custom OpenAI-compatible Base URL / Model ID / API Key; keys are stored encrypted on-device with Android Keystore / EncryptedSharedPreferences.
- **Terminal & APK Builder** — full Termux terminal view with extra keys bar, and a quick **Build APK** action when a Gradle/Android project is detected.
- **Updates** — background/manual OpenCode update checks and graceful `opencode serve` restart.
- **Universal APKs** — Android 7.0+ (`minSdkVersion 24`) with `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86` support.

## Legal & Source

- App name: **SLY**
- Application ID: `com.sneezerray.sly` (installs side-by-side with regular Termux)
- Maintainer: **Sneezer Ray** (`sneezerray@gmail.com`)
- License: **GPLv3** — see [`LICENSE.md`](LICENSE.md)
- Upstream Termux notices: preserved; see [`NOTICE.md`](NOTICE.md)
- Changes from upstream: see [`CHANGES.md`](CHANGES.md)
- Terms & Privacy: see [`TERMS_OF_SERVICE.md`](TERMS_OF_SERVICE.md)
- OpenCode: [`anomalyco/opencode`](https://github.com/anomalyco/opencode) (MIT License)

Source code is always available at: https://github.com/sneezerray/sly-terminal-ai

## Beta Releases

GitHub Actions builds and publishes universal beta APKs:

- Workflow: [`release-beta.yml`](.github/workflows/release-beta.yml)
- Release tag: [`v0.1.0-beta`](https://github.com/sneezerray/sly-terminal-ai/releases/tag/v0.1.0-beta)

Builds run entirely in GitHub Actions — no local Android SDK or build artifacts are required on your device.

## Support

For support, suggestions, or complaints: **sneezerray@gmail.com**

> SLY is beta software. Review AI-generated commands, code, and APKs before running or distributing them.
