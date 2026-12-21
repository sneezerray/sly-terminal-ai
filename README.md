# SLY — Terminal AI: The AI-Assisted Termux GUI for Android

**SLY** is an **AI-assisted Termux** experience: an **Android Linux terminal GUI** that turns the full Linux terminal on Android into a friendly, **ChatGPT-style terminal app**. Built on **OpenCode Android**, it lets you **run shell commands with AI**, install packages, edit projects and build APKs directly from your phone.

[![License: GPLv3](https://img.shields.io/badge/license-GPLv3-blue.svg)](LICENSE.md)
[![Platform: Android 7.0+ / API 24](https://img.shields.io/badge/platform-Android%207.0%2B%20%2F%20API%2024-green.svg)](https://developer.android.com/about/versions/nougat)
[![Architectures: Universal](https://img.shields.io/badge/architectures-Universal-purple.svg)](https://github.com/sneezerray/sly-terminal-ai/releases/tag/v0.1.0)
[![Latest release: v0.1.0](https://img.shields.io/badge/release-v0.1.0-brightgreen.svg)](https://github.com/sneezerray/sly-terminal-ai/releases/tag/v0.1.0)
[![Build & Release SLY](https://github.com/sneezerray/sly-terminal-ai/actions/workflows/release.yml/badge.svg)](https://github.com/sneezerray/sly-terminal-ai/actions/workflows/release.yml)

## What is SLY?

SLY is a legally compliant **GPLv3 fork** of [`termux/termux-app`](https://github.com/termux/termux-app) powered by [OpenCode](https://github.com/anomalyco/opencode). It keeps the complete Termux Linux environment under the hood but replaces the blank prompt with a conversational, ChatGPT-style mobile interface—so you can ask for a result in plain English and let OpenCode do the shell work for you. The app ships with the official SLY logo, a greenish-teal theme, and a one-tap setup flow that extracts the bundled bootstrap and starts the local AI server automatically.

## What It Can Do for You

### Key Features

- **Execute commands automatically** — Describe what you want in plain English and SLY runs shell commands, installs packages, inspects files and fixes errors inside your Termux environment for you.
- **Build & code on mobile** — Create scripts, edit projects, manage Git/GitHub repositories and compile Android APKs right from your phone, with live progress feedback.
- **Beginner-friendly & power-user ready** — The terminal is tucked away cleanly by default so anyone can start immediately. Power users can reveal the full Termux terminal anytime in **Settings → Developer Options → Show Terminal**.
- **Bring your own AI model** — Connect OpenAI (ChatGPT), Anthropic (Claude), Google Gemini, OpenRouter, DeepSeek, Groq, xAI, Mistral or any custom OpenAI-compatible endpoint. Keys stay on-device.
- **Auto-configured & self-updating** — SLY sets up the Linux bootstrap and OpenCode on launch, checks for both OpenCode and SLY app updates, collects zero telemetry, and supports **Android 7.0+** (`minSdkVersion 24`).
- **Direct GitHub updates** — Production checks `/releases/latest` and Beta checks `/releases`; rebuilt APKs with the same `v0.1.0` tag are detected from their `updated_at` timestamp and installed through a teal **Download & Install** prompt.
- **Side-by-side releases** — Production (`com.sneezerray.sly`) and Beta (`com.sneezerray.sly.beta`) can be installed together.

## Why Choose SLY Over Standard Termux?

| Capability | SLY | Standard Termux |
| --- | --- | --- |
| Beginner-friendly Chat UI | ✅ ChatGPT-style chat with starter prompts and model picker | ❌ Terminal prompt only |
| AI executes commands for you | ✅ OpenCode runs shell commands, installs packages and debugs errors | ❌ You type every command |
| Auto-setup & auto-updates | ✅ Bootstrap + OpenCode install on first launch; app and engine update checks | ❌ Manual bootstrap/package setup |
| Full Termux power when needed | ✅ Enable the complete terminal in **Settings → Developer Options → Show Terminal** | ✅ Always available |

## Download & Install (Android 7.0+)

- [Download SLY v0.1.0 Production APK](https://github.com/sneezerray/sly-terminal-ai/releases/download/v0.1.0/sly-universal-production.apk) — stable universal build.
- [Download SLY v0.1.0-beta APK](https://github.com/sneezerray/sly-terminal-ai/releases/download/v0.1.0-beta/sly-universal-beta.apk) — beta universal build.
- [Browse all SLY releases](https://github.com/sneezerray/sly-terminal-ai/releases) for release notes and previous builds.

Everything is compiled in GitHub Actions—no Android SDK, Gradle cache or APK is stored on your device.

## FAQ

**Can SLY run alongside Termux?**  
Yes. SLY uses the application ID `com.sneezerray.sly` (Beta: `com.sneezerray.sly.beta`), so it installs side by side with the official Termux app.

**Is SLY free and open source?**  
Yes. SLY is released under the [GPLv3 License](LICENSE.md). See the [project notice](NOTICE.md) and [terms of service](TERMS_OF_SERVICE.md) for details.

**Which Android versions are supported?**  
SLY requires Android 7.0 (API 24) or newer and runs on universal ARM and x86 architectures.

## Legal & Source

- **Application ID:** `com.sneezerray.sly` (Beta: `com.sneezerray.sly.beta`)
- **Maintainer:** **Sneezer Ray** — [email Sneezer Ray](mailto:sneezerray@gmail.com)
- **License:** [GPLv3](LICENSE.md) · [NOTICE.md](NOTICE.md) · [CHANGES.md](CHANGES.md) · [TERMS_OF_SERVICE.md](TERMS_OF_SERVICE.md)
- **Source code:** [sneezerray/sly-terminal-ai](https://github.com/sneezerray/sly-terminal-ai)
- **OpenCode:** [anomalyco/opencode](https://github.com/anomalyco/opencode) (MIT)

> SLY is beta software. Review AI-generated commands, code and APKs before running or distributing them.
