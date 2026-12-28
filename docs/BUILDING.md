# Building Nightmare Mobile from source

This is how to get an APK that renders, starting from a clean clone. Everything the app needs is
either committed here, fetched at a pinned version by a script, or downloaded by the app itself at
first use. Nothing needs an account or a login.

## Contents

- 1. What goes into a working APK
- 2. Prerequisites
- 3. Linux or WSL, step by step
- 4. Windows, step by step
- 5. Build and install the APK
- 6. The engines built in CI (DiT, picture-to-prompt)
- 7. Licences
- 8. Traps
- 9. Which build is in the APK

## 1. What goes into a working APK

| piece | what it is | where it comes from | step |
|---|---|---|---|
| `libstable_diffusion_core.so` | the C++ backend: SD 1.5, SDXL, Anima pipelines on QNN and MNN, the HTTP op server, the bridge to the DiT engine | `backend/` (committed, a fork of local-dream's server) | `bash backend/build.sh` |
| backend vendor sources | MNN, tokenizers-cpp, cpp-httplib, nlohmann/json, stb, xtensor, xtl, xsimd, xtensor-blas, zstd | their own repositories at the commits in `backend/deps.lock` | `backend/fetch_deps.sh` (called by `build.sh`) |
| QAIRT 2.49 headers and SampleApp | Qualcomm's QNN API headers and SampleApp sources the backend compiles against | Qualcomm's public download server, about 3 MB of the 2.4 GB SDK zip, checked against `backend/qairt-2.49.0.260730.sha256` | `backend/fetch_qairt.py` (called by `build.sh`) |
| `libnmjs.so`, `libnmqnn.so` | the plugin runtime (QuickJS) and the in-process NPU runner | `app/src/main/cpp/` (committed), built by Gradle | needs QuickJS and the QNN headers below |
| QuickJS | JavaScript engine for plugin nodes | quickjs-ng v0.16.2, SHA-256 pinned | `bash tools/fetch_quickjs.sh` |
| QNN headers for the app | the same 2.49 headers, for `libnmqnn.so` | as above | `python3 backend/fetch_qairt.py --app-headers` |
| `foxlet-release.aar` | offline prompt translation | Foxlet v0.6.0, built from source | `bash tools/build_foxlet.sh` |
| `assets/ditlibs/*.so` | the DiT engine's Hexagon DSP skels (v69 to v85) | the archive `DitEngine.SKELS_ZIP` names, beside the engine on its GitHub release, SHA-256 pinned in `DitEngine.SKELS` | `bash tools/fetch_prebuilt_assets.sh` |
| `assets/npu/canary_*` | the 58 KB NPU canary that gates NPU video on v79 | the published release APK, SHA-256 pinned | `bash tools/fetch_prebuilt_assets.sh` |
| QNN runtime (`libQnnHtp.so`, stubs, skels) | Qualcomm's NPU runtime | **downloaded by the app** at first run, QAIRT 2.51, for the phone's own NPU | none |
| `libdit_engine.so` | the DiT engine (FLUX.2, Z-Image, Qwen, Wan, MiniMax H3 and the rest) | **downloaded by the app** the first time a DiT model is installed (a GitHub release built by `.github/workflows/dit-engine.yml`) | none, or section 6 |
| `libnmvlm.so` | picture-to-prompt engine | **downloaded by the app** (built by `.github/workflows/vlm-engine.yml`) | none, or section 6 |
| models | checkpoints, LoRAs, upscalers | **downloaded by the app** at the user's request | none |

The DiT skels and the canary are optional: without them the DiT models cannot use the NPU and the
NPU video route stays off. Everything else is required for the app to render.

`backend-patches/*.patch` is the history of the server fork from before `backend/` was published:
diffs against a local-dream tree that was never public, kept as a record of why each change was made.
`backend/` is the source now, and a change to the server is a commit to it. `backend-patches/dit/` is
different and live: the DiT engine's patches against public upstream sources, applied by CI.

## 2. Prerequisites

| tool | version | used for |
|---|---|---|
| JDK | 17 | Gradle |
| Android SDK | platform 37.1, build-tools 36 | the APK |
| Android NDK | **27.2.12479018** (r27c) | the backend (`backend/build.sh`) |
| Android NDK | 27.0.12077973 | the app's own native code (`ndkVersion` in `app/build.gradle.kts`) |
| Android NDK | 29.0.14206865 | Foxlet only |
| CMake | 3.22.1 (SDK package) for the app; 3.22 or newer on PATH for the backend; 4.1.2 for Foxlet | |
| Ninja | any recent | the backend |
| Rust | **1.91.0** with the `aarch64-linux-android` target (`build.sh` uses it when rustup has it; another version builds, with different bytes) | tokenizers-cpp, inside the backend |
| Python | 3.8 or newer | `fetch_qairt.py`, Foxlet's build |
| git, curl, unzip, patch, sha256sum | any recent | fetch scripts, the SampleApp patch |

Disk: about 1.7 GB for the backend (480 MB of vendor sources, 1.2 GB of build output including the
Rust target dir), plus the Android SDK and Gradle caches. Time: a clean `backend/build.sh` took
13 minutes on 8 cores under WSL (12 of them compiling) and 16 on Windows; a rebuild after editing
`backend/src/` recompiles one file.

## 3. Linux or WSL, step by step

Tested on Ubuntu 24.04 under WSL 2.

```sh
# Tools
sudo apt-get install -y git curl unzip patch python3 cmake ninja-build openjdk-17-jdk
curl https://sh.rustup.rs -sSf | sh -s -- -y
. "$HOME/.cargo/env"
rustup toolchain install 1.91.0 --profile minimal --target aarch64-linux-android

# Android SDK packages (sdkmanager from the command-line tools; ANDROID_HOME set)
sdkmanager "platforms;android-37.1" "build-tools;36.0.0" "cmake;3.22.1" "cmake;4.1.2" \
           "ndk;27.2.12479018" "ndk;27.0.12077973" "ndk;29.0.14206865"

git clone https://github.com/AbrahamPaulJ/nightmare-mobile.git
cd nightmare-mobile
echo "sdk.dir=$ANDROID_HOME" > local.properties

bash backend/build.sh                          # fetches, builds, stages the backend
python3 backend/fetch_qairt.py --app-headers   # QNN headers for libnmqnn.so
bash tools/fetch_quickjs.sh
bash tools/build_foxlet.sh                     # clones Foxlet beside this repo
bash tools/fetch_prebuilt_assets.sh            # DiT skels and the NPU canary
./gradlew assembleDebug
```

`backend/build.sh` finds the NDK under `$ANDROID_HOME/ndk/27.2.12479018`; set `ANDROID_NDK_ROOT` to
use another location (an unpacked `android-ndk-r27c` works).

## 4. Windows, step by step

Use **Git Bash** (from Git for Windows) for the scripts: it supplies `bash`, `patch`, `curl`, `unzip`
and `sha256sum`. CMake, Ninja, Python and Rust are the ordinary Windows builds.

1. Install Android Studio (or the command-line tools) and, in the SDK Manager, the packages listed in
   section 2. The default SDK location `%LOCALAPPDATA%\Android\Sdk` is found automatically.
2. Install CMake (3.22 or newer) and Ninja on PATH, for example `winget install Kitware.CMake
   Ninja-build.Ninja`; Python 3 from python.org; Rust from rustup.rs, then in a new terminal
   `rustup toolchain install 1.91.0 --profile minimal --target aarch64-linux-android`.
3. In Git Bash:

```sh
git clone https://github.com/AbrahamPaulJ/nightmare-mobile.git
cd nightmare-mobile
bash backend/build.sh
python backend/fetch_qairt.py --app-headers
bash tools/fetch_quickjs.sh          # or: pwsh tools/fetch_quickjs.ps1
bash tools/build_foxlet.sh
bash tools/fetch_prebuilt_assets.sh
./gradlew assembleDebug
```

`build.sh` puts `%USERPROFILE%\.cargo\bin` on PATH itself and converts paths for the native CMake.

## 5. Build and install the APK

`./gradlew assembleDebug` signs with the Android debug key and needs no keystore; the APK is in
`app/build/outputs/apk/debug/`. A debug build cannot be installed over a release build of the app
(different signature); uninstall the release first, which deletes its downloaded models.

After changing anything in `backend/`, run `bash backend/build.sh` again: it rebuilds incrementally and
copies the new executable into `app/src/main/jniLibs/arm64-v8a/`. The app keeps running an old
backend otherwise, and an old backend answers `/health` like a new one.

## 6. The engines built in CI (DiT, picture-to-prompt)

The app downloads these, so a contributor does not need to build them. They need the Hexagon SDK,
which comes inside the public `ghcr.io/snapdragon-toolchain/arm64-android` container image, so they
are built by GitHub Actions in a fork:

- **DiT engine** (`.github/workflows/dit-engine.yml`): xororz/local-dream v3.0.0-alpha.4's engine
  wrapper around stable-diffusion.cpp and ggml, with the patches in `backend-patches/dit/series`
  applied in order. The file has the exact `gh workflow run` line. The workflow prints the
  constants `DitEngine.kt` pins (size, SHA-256) and uploads the engine and the skels as an artifact.
  A new engine needs new skels in `app/src/main/assets/ditlibs/` and a new `DitEngine.URL`: the
  engine and the skels move together. Pin the skels' SHA-256 in `DitEngine.SKELS` and upload them beside
  the engine under the name in `DitEngine.SKELS_ZIP`: a new name each time, because every tag fetches its own. A dev or release
  build stops when the staged files are not the pinned
  ones (`buildSrc/`); without any skels it builds, and the DiT models cannot use the NPU.
- **Picture-to-prompt engine** (`.github/workflows/vlm-engine.yml`): llama.cpp at a pinned tag with
  `engines/vlm/`.
- **Backend** (`.github/workflows/backend.yml`): the same `backend/build.sh` on Ubuntu, run twice from
  two different folders and failed if the two files differ. Its artifact is what a release ships
  (section 9).

## 7. Licences

The project is CC BY-NC 4.0 (`LICENSE`), inherited from local-dream; `NOTICE` has the attribution for
every component. In short:

- `backend/` is an adapted fork of local-dream's C++ server, CC BY-NC 4.0, published with attribution.
- Vendor sources keep their own licences (MIT, BSD-3-Clause, Apache 2.0, BSL-1.0) and are fetched, not
  committed.
- Qualcomm's QAIRT files (QNN headers, SampleApp, the runtime) are under Qualcomm's licence. They are
  fetched from Qualcomm at build time or downloaded by the app, and never committed here.
  `backend/SampleApp.patch` is local-dream's change to the SampleApp, carried as a diff as upstream does.

## 8. Traps

- **`no such file or directory` while building `libtokenizers_c.a`** on Windows is `cmd.exe` failing
  to find `cargo`, not a missing source file. Install Rust, or put `%USERPROFILE%\.cargo\bin` on PATH.
- **`failed to find tool ".../prebuilt/linux-x86_64/bin/...clang"`** from `onig_sys` on Windows was
  `backend/CMakeLists.txt` choosing the NDK host by `WIN32`, which is false when the target is
  Android, and a cache entry that hid the NDK toolchain file's own `ANDROID_TOOLCHAIN_ROOT` on the
  first configure only. Both are fixed; the configure log prints `NDK toolchain:` with the path used.
- **`SampleApp.patch did NOT apply`**: `patch` is missing. On Windows run the build from Git Bash.
  The check is on the file's content, because the patch step used to fail silently three different
  ways.
- **A stale `ANDROID_NDK_ROOT`** stops the build with its path named. Unset it to search the SDK.
- **`QNN_SDK_ROOT` is ignored on purpose**: Qualcomm's envsetup points it at whatever SDK was set up
  last, and headers from another version compile and then disagree with the runtime about a
  versioned struct. To use a full SDK install, set `NM_QAIRT_SDK` to a QAIRT 2.49.0.260730 directory.
- **CMake 4** refuses some vendor `cmake_minimum_required` lines; the preset sets
  `CMAKE_POLICY_VERSION_MINIMUM=3.5`, so configure through `build.sh` or `cmake --preset`.
- **Line endings**: `backend/CMakeLists.txt` and many files in `backend/src/` are CRLF, as in
  local-dream. Keep each file's own endings when editing, or a diff shows every line changed.

## 9. Which build is in the APK

**Since 1.6.384, the APK's `libstable_diffusion_core.so` is the `backend.yml` artifact**,
staged with `pwsh tools/stage_backend.ps1 -FromCI` (it takes the newest green run whose commit has the
same `backend/` tree as the checkout, and refuses if there is none). It writes the tree and the file's SHA-256 to
`app/backend-core.txt`, and a signed build stops when either no longer matches (`-PlocalBackend` skips that for a test). The run's summary prints the file's
SHA-256, so anyone can check a release:

```sh
unzip -p nightmare-<version>.apk lib/arm64-v8a/libstable_diffusion_core.so | sha256sum
```

and compare it with the summary of the `backend.yml` run for that release's commit, or with their own
build: on Linux or WSL, with NDK 27.2.12479018 and rustc 1.91.0, `bash backend/build.sh --no-stage`
gives the same bytes from any folder. The build is made path-independent by
`-ffile-prefix-map` (in `backend/CMakeLists.txt`) and `--remap-path-prefix` for the cargo home and the
source folder (in `build.sh`): the only paths inside the file read `backend/...` and `/cargo/...`.
CI proves it on every backend change by building from two folders with two cargo homes.

A Windows build is NOT byte-identical to the Linux one: rustc on Windows writes crate paths with
backslashes, and the Windows NDK's clang is a different build of the same 18.0.3. Check on Linux or WSL.

**Releases 1.6.364, 1.6.369 and the 1.6.376 test shipped a local build** (made on the maintainer's PC, Windows, rustc 1.91.0,
NDK 27.2), SHA-256 `5f456a301b9002954b16de24fa8de82e66f6ae15448686bdc543f2b6bb4e7b2b`, 11,609,472 bytes.
It is reproducible from the public source: a clean checkout of `backend/` at `80d476f` (the tree is
unchanged since, up to 1.6.381) built with `backend/build.sh` from the same folder path on Windows gives the
same file, byte for byte (checked 2026-12-14). That path is inside the file, which is why it had to be
the same folder. 1.6.362 was built the same way from the tree before `80d476f` (not yet rebuilt to check). 1.6.343 and 1.6.358 were built from a private working copy before `backend/` was
published (2026-12-01), with rustc 1.97.1, and cannot be rebuilt from this repository.
