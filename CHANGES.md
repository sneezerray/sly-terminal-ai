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

## v0.1.0 — SLY Terminal AI (upgrade)

- Replaced plain setup screen with four-stage animated onboarding, tech-fact rotation, teal glow/scanner progress and a welcome transition with haptic checkmark burst.
- Reworked OpenCode installation into checked steps with Termux-repo, npm and official-script fallbacks; verify `opencode --version` before serving; 30-second health check with 1-second retries; human-readable errors and one-tap Retry.
- Added notification channels for live install/update progress, completion alerts and APK build results; runtime `POST_NOTIFICATIONS` request on Android 13+.
- Redesigned chat UI: floating prompt, starter chips, model pill, typing indicator, streaming word reveal, copy toasts and haptics; removed the placeholder vector icon in favour of the official logo asset generated into all mipmap densities by CI.
- Provider keys moved into expandable accordion rows with green/gray connection dots; keys remain encrypted with Android Keystore / EncryptedSharedPreferences.
- Terminal is now hidden by default and revealed only via Settings → Developer Options → Show Terminal; removed the Terminal button from setup.
- Raised `targetSdkVersion` to 36 with cleartext localhost traffic and a declared `specialUse` foreground-service type so installs on modern Android no longer show the legacy-version warning; `minSdkVersion` stays 24 with all four ABIs.
- Added production `release` and side-by-side `beta` build types plus `.github/workflows/release.yml` publishing both `v0.1.0` and `v0.1.0-beta` with secret-backed signing and a CI-generated keystore fallback.
## v0.1.0 — self-update & first-launch hardening (same version tag)

- Added `AppUpdateChecker`: launch-time and manual GitHub Releases checks comparing remote `tag_name` and asset `updated_at` with local `versionName` and the new embedded `SLY_BUILD_TIMESTAMP`, so a rebuilt `v0.1.0` APK is still detected.
- Added a teal update banner/dialog with **Download & Install**, OkHttp streaming progress, `REQUEST_INSTALL_PACKAGES` handling and `FileProvider`-backed package installation.
- Fixed `usr/bin/bash: No such file or directory` by extracting the bundled Termux bootstrap via `TermuxInstaller.setupBootstrapIfNeeded()` before any shell call, with `bash` executability guards in all shell/server paths.
- Fixed the All Files Access retry loop by prompting only once and only when `Environment.isExternalStorageManager()` is false.
- Configured release workflows with `overwrite_files: true` so `v0.1.0` and `v0.1.0-beta` assets are replaced in place without new tags or version bumps.
## v0.1.0 — exec permission fix (same version tag)

- Lowered `targetSdkVersion` to 28 (upstream Termux GitHub/F-Droid target) while leaving `minSdkVersion 24` and `compileSdkVersion 36` unchanged, so Android 10+ no longer blocks `execve()` on `files/usr/bin/bash` with `error=13, Permission denied`.
- After bootstrap extraction, recursively chmod `usr/bin/*`, `usr/libexec/*` and `usr/lib/*.so*` to 0700 before any binary is launched, with success/failure counts logged.
- Before every shell/server launch, `usr/bin/bash.canExecute()` is rechecked; if false, `usr/bin/*` is chmodded again and the result is written to `~/.sly/setup.log`.
- Rebuilt and overwritten both `v0.1.0` and `v0.1.0-beta` release assets in place with `overwrite_files: true`; no new tag or version bump.
## v0.1.0 — linker environment fix (same version tag)

- Set `PREFIX`, `HOME`, `PATH`, `LD_LIBRARY_PATH`, `TMPDIR` and `LANG` explicitly on every Java-launched Termux process, including login shells, so Android's linker can resolve `libandroid-support.so` under `$PREFIX/lib`.
- Kept `LD_LIBRARY_PATH` and the full `PATH` (bin, applets, `/system/bin`) in the shared Termux shell environment for all upstream shell runners too.
- Verified every `SYMLINKS.txt` entry with `Os.lstat()` after creation and checked `usr/lib/libandroid-support.so` after the prefix rename.
- Applied `chmod 0755` (with `0700` fallback) to `usr/lib/*.so*` and confirmed they are readable and executable before `bash` runs.
- Rewrote `README.md` for search discovery and added repository topics for Termux, Android, AI, OpenCode and GPLv3.
## v0.1.0 — shebang path fix (same version tag)

- Rewrote `/data/data/com.termux` to `/data/data/com.sneezerray.sly` in extracted text scripts under `usr/bin`, `usr/etc`, `usr/libexec` and `usr/share` before any symlink or script runs, skipping ELF and other binary files.
- Added post-extract verification for `usr/bin/pkg`, `usr/bin/apt`, `usr/bin/termux-*` and `usr/etc/apt/sources.list` to fail fast if an upstream path remains.
- `pkg` and piped OpenCode installer scripts are now executed explicitly with SLY's `usr/bin/bash`, so a stale `#!` cannot trigger "bad interpreter: Permission denied".
- Rebuilt and overwritten `v0.1.0` and `v0.1.0-beta` in place; no new tag or version bump.
## v0.1.0 — apt/dpkg path override fix (same version tag)

- Generated `usr/etc/apt/sly-apt.conf` with `Dir::State`, `Dir::Cache`, `Dir::Etc`, source lists, `Dir::Bin::dpkg` and `DPkg::Options` all pointing at `/data/data/com.sneezerray.sly/files/usr`, both during bootstrap extraction and on every SLY setup.
- Exported `APT_CONFIG`, `DPKG_ADMINDIR=/data/data/com.sneezerray.sly/files/usr/var/lib/dpkg` and `DPKG_ROOT=/` alongside `PREFIX`, `HOME`, `PATH`, `LD_LIBRARY_PATH`, `TMPDIR` and `LANG` for all Java-launched processes.
- Package-manager retries call `apt-get -c "$APT_CONFIG"` explicitly; `pkg` failures are now logged as warnings and never block Stage 2 OpenCode installation.
- Checked `usr/bin/curl` directly with `LD_LIBRARY_PATH` and used it for the standalone OpenCode installers when apt/pkg hits an upstream binary path mismatch.
- Rebuilt and overwritten `v0.1.0` and `v0.1.0-beta` in place; no new tag or version bump.

## v0.1.0 — bash/dpkg bootstrap and OpenCode API fix (same version tag)

- Started interactive shells with `bash --noprofile --rcfile $PREFIX/etc/bash.bashrc` and exported `LANG`, `DPKG_ROOT`, `DPKG_ADMINDIR`, `APT_CONFIG` and the full SLY environment in every `ProcessBuilder`, terminal session and bootstrap runner.
- Rewrote hardcoded `/data/data/com.termux` paths in text scripts under `usr/bin`, `usr/etc`, `usr/libexec`, `usr/share` and `usr/var/lib/dpkg/info/*.postinst`, skipping `ELF` and other binaries; remaining postinst warnings are written to `~/.sly/setup.log` without failing bootstrap.
- Sent `Accept: application/json` and Basic auth (`OPENCODE_SERVER_PASSWORD` / `OPENCODE_PASSWORD`) on every `127.0.0.1:4096` request, guarded `JSONObject`/`JSONArray` parsing against HTML `<!doctype` responses, and tried V2 then V1 endpoints in order.
- Auto-started `opencode serve` on `+`/send/history/model requests with 500 ms polling up to 15 s, persisted every `sessionId`, fetched server sessions, and resumed chats from the sidebar.
- Fixed the dynamic model catalog so server models are actually listed, pinned **Big Pickle** and **DeepSeek** under **Free & Built-in**, and added model/provider search.
- Rebuilt and overwritten `v0.1.0` and `v0.1.0-beta` in place with `overwrite_files: true`; no new tag or version bump.
