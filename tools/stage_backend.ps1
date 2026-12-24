# Stage the built backend (and the DiT skels) into the app. The QNN runtime is NOT staged any more.
#
# Both destinations are GITIGNORED and must stay that way: the executable is
# build output of backend/ (its source is committed) and the QNN libs come from the
# QAIRT SDK (its own redistribution restrictions). This script is how they get
# into a build; nothing else should copy them.
#
#   pwsh tools/stage_backend.ps1                 # the local build (backend\build\android), for testing
#   pwsh tools/stage_backend.ps1 -FromCI         # FOR A RELEASE: the backend.yml artifact built from
#                                                # this checkout's backend/ tree (GitHub #166)
#   pwsh tools/stage_backend.ps1 -FromCI -RunId 123456789
#
# Run it after every backend rebuild. The app silently keeps running an OLD
# backend otherwise, and an old backend that answers /health looks exactly like
# a working one.
#
# A release ships the CI build, so the SHA-256 in the backend.yml run's summary is the one in the APK and
# anyone can check it (docs/BUILDING.md, "Which build is in the APK"). -FromCI picks the newest green
# run whose commit has the SAME backend/ tree as HEAD and refuses if there is none (push first).
param(
    [switch]$FromCI,
    [string]$RunId = ''
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
# The published source is backend/ (built by backend/build.sh, which also stages the executable);
# a local backend-src/ build is used only when backend/ has not been built.
$built = Join-Path $root "backend\build\android"
if (-not (Test-Path (Join-Path $built "bin\arm64-v8a\libstable_diffusion_core.so"))) {
    $built = Join-Path $root "backend-src\build\android"
}
$jni = Join-Path $root "app\src\main\jniLibs\arm64-v8a"
$assets = Join-Path $root "app\src\main\assets\qnnlibs"

# ⭐⭐ The QNN runtime is DOWNLOADED by the app for the phone's own NPU (QnnPack.kt, the user 2026-11-01):
# QAIRT 2.51's libQnnHtp.so + libQnnSystem.so and one arch trio, ~28 MB once, from HF
# AbrahamPJ/nightmare-qnn-251 (unchanged copies of ../LocalDream/qairt-runtime/2.51.0.260929). Until 1.6.272 this
# script copied all six 2.50 trios into assets/qnnlibs: 52 MB of an 85 MB APK, one trio used per phone.
# ⚠ A leftover assets/qnnlibs would ship again, unused: it is deleted here.
if (Test-Path $assets) { Remove-Item -Recurse -Force $assets; Write-Output "removed $assets (the runtime is downloaded)" }

New-Item -ItemType Directory -Force -Path $jni | Out-Null

$exe = Join-Path $built "bin\arm64-v8a\libstable_diffusion_core.so"
$origin = "LOCAL build $built (not for a release: use -FromCI)"
if ($FromCI) {
    $tree = (git -C $root rev-parse HEAD:backend).Trim()
    if (-not $RunId) {
        $runs = gh run list --workflow backend.yml --status success -L 40 --json databaseId,headSha | ConvertFrom-Json
        # A run's commit may not be fetched here: git then fails, which must not stop the search
        # (PowerShell 5.1 turns a redirected native stderr into a terminating error under "Stop").
        $ErrorActionPreference = "Continue"
        foreach ($r in $runs) {
            $t = (git -C $root rev-parse "$($r.headSha):backend" 2>$null)
            if ($LASTEXITCODE -eq 0 -and $t -and $t.Trim() -eq $tree) { $RunId = "$($r.databaseId)"; break }
        }
        $ErrorActionPreference = "Stop"
        if (-not $RunId) { throw "no green backend.yml run built backend/ tree $tree (HEAD): push it and let CI finish" }
    } else {
        $sha = (gh run view $RunId --json headSha -q .headSha).Trim()
        $t = (git -C $root rev-parse "${sha}:backend").Trim()
        if ($t -ne $tree) { throw "run $RunId built backend/ tree $t, HEAD has $tree" }
    }
    $dl = Join-Path ([System.IO.Path]::GetTempPath()) "nm-backend-ci-$RunId"
    if (Test-Path $dl) { Remove-Item -Recurse -Force $dl }
    gh run download $RunId -n libstable_diffusion_core -D $dl
    if ($LASTEXITCODE -ne 0) { throw "gh run download $RunId failed" }
    $exe = Join-Path $dl "libstable_diffusion_core.so"
    $origin = "CI run $RunId (backend/ tree $tree)"
}
if (-not (Test-Path $exe)) { throw "backend not built: $exe" }
Copy-Item $exe (Join-Path $jni "libstable_diffusion_core.so") -Force
Write-Output ("exe    {0,10:N0} bytes  sha256 {1}" -f (Get-Item $exe).Length, (Get-FileHash $exe -Algorithm SHA256).Hash.ToLower())
Write-Output "       from $origin"
if ($FromCI) {
    # The pin the build checks (app/build.gradle.kts, checkStagedLibs). LF, no BOM.
    $pin = Join-Path $root "app\backend-core.txt"
    $head = "# The C++ backend the APK carries: git tree of backend/, sha256 of libstable_diffusion_core.so. Written by tools/stage_backend.ps1 -FromCI."
    [IO.File]::WriteAllText($pin, "$head`n$tree $((Get-FileHash $exe -Algorithm SHA256).Hash.ToLower())`n")
    Write-Output "       pinned in app/backend-core.txt: commit it"
}

# ⭐⭐ The DiT engine (FLUX.2 Klein / Z-Image). Taken from local-dream
# v3.0.0-alpha.2's APK, where upstream builds it from stable-diffusion.cpp with
# the Hexagon SDK (not installed here).
#
# ⚠⚠ alpha.2 is an ABI BUMP: DIT_ENGINE_ABI_VERSION went 1 -> 3, and the
# Hexagon skels changed with it (upstream a7dd738, "correct Hexagon ops that
# broke DiT edits and non-256 sizes"). The core refuses a mismatched engine by
# version, so the engine, the skels and backend-src/src/DitEngine.h move
# TOGETHER or DiT stops working entirely.
#
# ⚠⚠ Since 1.5.502 libdit_engine.so does NOT go into the APK. It is 55.7 MB on
# disk, 21.9 MB deflated, and dead weight on every phone that never renders a
# DiT model - so it is packed into a release asset here and DOWNLOADED by
# DitEngine.kt into the runtime dir at first use. notes/HANDOFF.md §7.
# ⚠ Its Hexagon skels (assets/ditlibs, 1.8 MB) DO stay in the APK: FastRPC
# hands them to the DSP by bare name and they are too small to pay for a
# second moving part.
#
# ⚠⚠⚠ Publishing the zip is a MANUAL step, and the app cannot install the
# engine until it is done: upload build/release-assets/ to the tag named in
# DitEngine.URL. If the engine itself ever changes, change that URL (a new
# filename at a new tag) and BYTES, FILE_BYTES and SHA256 with it. Re-uploading
# the SAME engine under a new tag makes every user re-download 22 MB for
# nothing.
#
# Set $env:NM_DIT_ENGINE to a dir holding lib/arm64-v8a/libdit_engine.so and
# assets/ditlibs/*.so.
#
# ⚠⚠⚠ The DEFAULT is the engine DitEngine.URL names, and must move with it.
# It was left pointing at alpha.2 after the ABI 105 engine shipped (1.6.046),
# and a plain run on 2026-09-28 put alpha.2 skels beside the ABI 105 engine:
# FLUX.2 Klein 9B's first DiT graph died `dsp-rsp INVAL-PARAMS` + SIGABRT.
# ../LocalDream/dit-engine-g3-185 (1.6.431): skels v69-v81 from CI 50591494278 (to dit/185: only v73 and v75 moved), the NPU engine fuse183 in lib/arm64-v8a, v85 as before.
# Before it: ../LocalDream/dit-engine-fuse183 (1.6.430): skels v69-v81 from CI 50534251855 (to dit/184), the NPU engine in lib/arm64-v8a (CI 50518250063, the same file); v85 from CI 50534262283 (SDK 6.7).
# Before it: ../LocalDream/dit-engine-fuse173 (1.6.423): skels v69-v81 from CI 50440142241 (to dit/173), the NPU engine in lib/arm64-v8a; v85 from CI 50440145289 (SDK 6.7).
# Before it: ../LocalDream/dit-engine-fuse159 (1.6.420): skels v69-v81 from CI 50417612041 (dit/136 to dit/157), the NPU engine in lib/arm64-v8a; v85 from CI 50419183376 (SDK 6.7).
# Before it: ../LocalDream/dit-engine-fuse135 (1.6.417): skels v69-v81 from CI 50314761689 (dit/117 to dit/135: new ops, so an older skel
# refuses them and the engine runs the slow path), the NPU engine in lib/arm64-v8a; v85 the shipped one.
# Before it: ../LocalDream/dit-engine-i8hmx115 (1.6.394): skels v69-v81 from CI 49223728850 (anima113 list + dit/114 + dit/115, INT8 HMX)
# with the NPU engine in lib/arm64-v8a (this script stages skels only when it is there); v85 the shipped one (skel105's).
# Before it: ../LocalDream/dit-engine-skel105 (dit/105, CI 46192423995; v85 from skel098).
# ../LocalDream/dit-engine-skel098: skel091 with v69 from dit/098 (256 KB DSP stacks, GitHub #104; every other skel byte-identical).
# ../LocalDream/dit-engine-skel091: every skel with dit/088 + dit/091 (the rope q/k reorder, -25 % on Anima, byte-identical; ENGINE-PERF 2h). Wrapper: abi111, downloaded.
# Before it: ../LocalDream/dit-engine-abi110-h3enc (CI 40950650774: abi110 + dit/079, H3's one-frame encode, ABI 110, wrapper only; skels are abi110's) is the CI build's layout: the
# engine, its release zip and the v73-v81 skels built with it. ⚠ Until 1.6.202 this was dit-engine-abi105-a4, whose
# skels were patched by hand as engines moved; dit/031 changes the skel side, so the folder moves with each engine now.
$dit = if ($env:NM_DIT_ENGINE) { $env:NM_DIT_ENGINE } else {
    Join-Path (Split-Path -Parent $root) "LocalDream\dit-engine-g3-185"
}
$ditAssets = Join-Path $root "app\src\main\assets\ditlibs"
$ditSo = Join-Path $dit "lib\arm64-v8a\libdit_engine.so"
# ⚠⚠ A copy left by a pre-1.5.502 staging run would be packaged silently and
# quietly undo the whole change, so it is REMOVED rather than merely not
# written.
$staleEngine = Join-Path $jni "libdit_engine.so"
if (Test-Path $staleEngine) {
    Remove-Item $staleEngine -Force
    Write-Output "removed stale libdit_engine.so from jniLibs (it is a download now)"
}
# The skels must be the ones DitEngine.SKELS pins, whatever folder $dit names: another engine's abort every DiT model.
# Checked BEFORE the copy, so a wrong folder never replaces the right files.
$pins = @{}
Select-String -Path (Join-Path $root "app\src\main\java\com\abrah\nightmare\DitEngine.kt") -Pattern '^\s*"(libggml-htp-v\d+\.so)" to "([0-9a-f]{64})"' |
    ForEach-Object { $pins[$_.Matches[0].Groups[1].Value] = $_.Matches[0].Groups[2].Value }
if ($pins.Count -eq 0) { throw "no skel checksums read from DitEngine.SKELS" }
function Test-Skels([string]$dir) {
    foreach ($n in $pins.Keys) {
        $f = Join-Path $dir $n
        if (-not (Test-Path $f) -or (Get-FileHash $f -Algorithm SHA256).Hash.ToLower() -ne $pins[$n]) { return $false }
    }
    return $true
}
if (-not (Test-Skels (Join-Path $dit "assets\ditlibs"))) {
    if (Test-Skels $ditAssets) {
        Write-Output "dit skels: the staged ones are the pinned ones and stay ($dit holds another engine's)"
        $ditSo = ""
    } elseif ((Test-Path $ditSo) -or (Test-Path $ditAssets)) {
        throw "$dit does not hold the skels DitEngine.SKELS pins. Set NM_DIT_ENGINE to the folder that does, or run: bash tools/fetch_prebuilt_assets.sh"
    }
}
if ($ditSo -and (Test-Path $ditSo)) {
    New-Item -ItemType Directory -Force $ditAssets | Out-Null
    Copy-Item (Join-Path $dit "assets\ditlibs\*.so") $ditAssets -Force
    # ⚠⚠⚠ STAMP THEM, or Gradle ships the PREVIOUS skels. They come out of
    # an APK with a 1981 timestamp, and a rebuilt skel keeps its page-aligned
    # SIZE -- so after Copy-Item the new file has the same size AND the same
    # mtime as the old one, and the asset-merge task treats it as unchanged
    # and reuses its cache. Measured 2026-09-20: the alpha.2 engine shipped
    # against alpha.1 skels and every FLUX.2 edit rendered as pure noise,
    # which is upstream's own bug (their a7dd738 hit it with a size check)
    # one layer up in the build.
    Get-ChildItem $ditAssets -Filter *.so | ForEach-Object { $_.LastWriteTime = Get-Date }
    $relDir = Join-Path $root "build\release-assets"
    New-Item -ItemType Directory -Force $relDir | Out-Null
    $zip = Join-Path $relDir "dit-engine-ld3.0.0a2.zip"
    if (Test-Path $zip) { Remove-Item $zip -Force }
    Compress-Archive -Path $ditSo -DestinationPath $zip -CompressionLevel Optimal
    $h = (Get-FileHash $zip -Algorithm SHA256).Hash.ToLower()
    Write-Output "dit skels staged from $dit"
    Write-Output ("dit engine -> {0}" -f $zip)
    Write-Output ("  FILE_BYTES {0,12:N0}" -f (Get-Item $ditSo).Length)
    Write-Output ("  BYTES      {0,12:N0}" -f (Get-Item $zip).Length)
    Write-Output ("  SHA256     {0}" -f $h)
    Write-Output "  ^ these three must match the constants in DitEngine.kt"
} elseif ($ditSo) {
    Write-Output "dit engine NOT staged (none at $dit) - DiT models cannot be installed"
}

# ⚠ A stale copy is the failure this guards against, so print what landed.
Write-Output "--- staged ---"
Get-ChildItem $jni, $assets, $ditAssets -ErrorAction SilentlyContinue | ForEach-Object { "  {0,-28} {1,10:N0}" -f $_.Name, $_.Length }
