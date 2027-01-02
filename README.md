# Nightmare Mobile: local AI image generation on Android

**A free Android app for on-device AI image generation, video and music, fully offline.** Run Stable Diffusion 1.5, SDXL,
Anima, MOSS-Image, FLUX.2, Z-Image, Qwen Image, Ideogram 4.6, Wan 2.2 video and MiniMax H3 video with sound on the Snapdragon NPU:
over 110 ready models, plus your own from CivitAI, with ComfyUI-style nodes made for touch. Download a model once: after that,
no server, no account, no cloud.

No Snapdragon? Anima on the GPU of Dimensity, Exynos and Tensor phones is new and experimental. Stable Diffusion 1.5 runs there on the CPU or GPU, and NitroFusion 2
on the CPU. More models for these phones are planned.

**New: [Nightmare Mobile is on Google Play](https://play.google.com/store/apps/details?id=com.abrah.nightmare.play).** Easy install, automatic updates, free to start with an optional Pro.
The GitHub version stays free, with the most models and new features first.

**[Download the APK](https://github.com/AbrahamPaulJ/nightmare-mobile/releases/latest)** ·
**[Google Play](https://play.google.com/store/apps/details?id=com.abrah.nightmare.play)** ·
**[Demo video](https://abrahampaulj.github.io/nightmare-mobile/demo/)** ·
**[Telegram group](https://t.me/nightmare_mobile)** ·
**[All releases](https://github.com/AbrahamPaulJ/nightmare-mobile/releases?q=prerelease%3Afalse)** ·
**[User guide](https://abrahampaulj.github.io/nightmare-mobile/)** ·
**[Report a problem](https://github.com/AbrahamPaulJ/nightmare-mobile/issues)**

**Works on** Android 12 or newer with a Snapdragon 888, any Snapdragon 8 Gen, 8s Gen or 8 Elite, a 7+ Gen 2 or 7+ Gen 3, a 7s Gen 3
or a 7 Gen 4. [What runs on your chip](#what-your-phone-needs).

**No Snapdragon?** On a MediaTek Dimensity, Samsung Exynos or Google Tensor phone with 8 GB of RAM or more, **Anima Turbo** can be tried on the **GPU** (experimental).
Stable Diffusion 1.5 runs on the **CPU or GPU**: five models to download, or your own (experimental). NitroFusion 2 runs on the **CPU** there too, at 512x512, with 8 GB of RAM or more (experimental):
a picture takes minutes, not seconds. The other models need a Snapdragon. [More](#without-a-snapdragon).

<p align="center">
  <a href="https://abrahampaulj.github.io/nightmare-mobile/demo/"><img src="docs/media/demo-race.jpg" alt="15 text to image models racing on one Galaxy S25 Ultra, from Anything V5 in 3 seconds to Krea 2 Turbo in 1 minute 54; links to the 65 second demo video"></a>
</p>

## Why it is worth a look

| What you get | In short |
|---|---|
| **Over 110 models, ready to download** | 15+ families: Stable Diffusion 1.5, SDXL, Anima, MOSS-Image, FLUX.2 and FLUX.3 Klein, Z-Image, Qwen Image, Krea 2, Ideogram 4.6, Fibo 2.0, Wan 2.2, MiniMax H3 and more. That is more than any other app in our [comparison of ten](https://abrahampaulj.github.io/nightmare-mobile/compare/offline-ai-image-apps-android/) (December 2026). Over 60 more from [Mr.J](https://huggingface.co/Mr-J-369) in their own tab. |
| **Your own models** | FLUX.2, Z-Image, Qwen Image, Krea 2, Anima and MOSS-Image files from CivitAI (`.safetensors` or GGUF) run with no conversion. SD 1.5 and SDXL convert on a PC with [npuforge](https://github.com/AbrahamPaulJ/npuforge). Search CivitAI and Hugging Face inside the app. |
| **Pictures** | Text to image, image to image, inpaint and outpaint, and editing by instruction. LoRA, ControlNet, IP-Adapter, hires fix, face and hand fix, upscalers. |
| **Characters** | One or two characters from a picture each (SnapRef on Anima), one on MOSS-Image, with no LoRA. |
| **Video** | Wan 2.2 clips, MiniMax H3 clips with speech, sound and music, and Motion transfer, which moves your picture like a video you pick. |
| **3D** | One picture of a figure, a character or a thing becomes a 3D model you turn with a finger and save as a `.glb` file (TRELLIS.2, 12 GB of RAM, experimental on chips other than the 8 Elite). |
| **Music** | Sung songs up to 3 minutes from your lyrics, with ACE-Step 1.5, ACE-Step 1.5 XL, YuE2 or ACE-Music V1 Flash (made with [ACE Music](https://acemusic.ai)). Covers, LoRAs and your own GGUFs too. |
| **Simple or nodes** | One page with a prompt and Run, or a ComfyUI-style node graph made for fingers. Every result reopens as the flow that made it. |
| **Help with prompts** | Describe a picture as a prompt, or turn a short idea into a full one, with Qwen3-VL 4B on the phone. |
| **Offline and private** | Nothing is uploaded, and there is no account. An optional content filter and an optional local API (AUTOMATIC1111's `/sdapi/v1/txt2img`) are in Settings. |

<p align="center">
  <img src="docs/media/app-text-to-image.png" width="32%" alt="Text to image in Nightmare Mobile's Default view: the prompt and settings of Anima Turbo with the finished anime picture, a woman in a green coat on a snowy train platform">
  <img src="docs/media/app-image-to-image.png" width="32%" alt="Image to image in Nightmare Mobile: a photo of a farm and the anime painting Anima Turbo made from it">
  <img src="docs/media/app-video.gif" width="32%" alt="Image to video in Nightmare Mobile: a photo of a kingfisher and the moving clip Wan 2.2 made from it">
</p>
<p align="center"><em>Text to image and image to image with Anima Turbo, image to video with Wan 2.2. The pictures and the clip were made on a phone.</em></p>

<p align="center">
  <img src="docs/media/app-3d.png" width="48%" alt="Image to 3D in Nightmare Mobile: a photo of an anime figurine with silver twintails on the left, and below it the 3D model TRELLIS.2 made from it">
  <img src="docs/media/app-3d.webp" width="48%" alt="The finished 3D model in full screen, turned once all the way round with a finger: front, side, back and front again">
</p>
<p align="center"><em>Image to 3D with TRELLIS.2: one photo becomes a 3D model you can turn and save. Made on a Galaxy S25 Ultra in about 6 minutes.</em></p>

<p align="center">
  <img src="docs/media/app-krea-edit.png" width="74%" alt="Nightmare Mobile's Advanced view sideways: a prompt and a photo of a woman in a café wired into an Image edit node, and the result in the output node">
  <img src="docs/media/app-krea-result.webp" width="23.4%" alt="The result: the same woman on a snowy mountain trail at sunrise in a red rain jacket with a backpack, still holding her coffee">
</p>
<p align="center"><em>The Advanced view with Krea 2 Identity Edit, and its result: the same person in a new scene, in about 3 minutes on a Galaxy S25 Ultra. The photo was made by AI, it shows no real person.</em></p>

<p align="center">
  <img src="docs/media/app-inpaint.png" width="48%" alt="Nightmare Mobile's Default view on a phone: the prompt and the photo on the left, the settings of Anima Inpaint on the right, Run at the bottom">
  <img src="docs/media/app-swap.gif" width="48%" alt="A finished character swap made on the phone with Anima Inpaint: the slider goes from the photo to the result, one character is replaced in both panels and the rest stays">
</p>
<p align="center"><em>Left: the Default view with Anima Inpaint. Right: a character swap made on the phone, before and after.</em></p>

### How fast it is

Galaxy S25 Ultra (Snapdragon 8 Elite, 12 GB). Pictures are 1024x1024 unless the row says otherwise. A warm phone is slower.

**Pictures**

| Model | Steps | Time | Measured |
|---|:-:|--:|---|
| SD 1.5 (Anything V5, 512x512) ¹ | 20 | 3.3 s | Oct 2026 |
| SDXL (Rin Flanime DMD2) ¹ | 8 | 5.8 s | Oct 2026 |
| SDXL (Juggernaut XL) ¹ | 20 | 25 s | Oct 2026 |
| FLUX.2 Klein 4B ² | 4 | 21 s | Jan 2027 |
| NitroFusion 2 | 1 | 23 to 30 s | Nov 2026 |
| Ideogram 4.6 | 3 | 28 s | Dec 2026 |
| MOSS-Image, 4 steps | 4 | 29 s | Dec 2026 |
| Anima Turbo ² | 10 | 29 s | Jan 2027 |
| FLUX.2 Klein 9B ³ | 4 | 41 s | Dec 2026 |
| MOSS-Image, 8 steps ² | 8 | 42 s | Jan 2027 |
| Fibo 2.0 Edit Turbo, from text ³ | 4 | 40 to 48 s | Dec 2026 |
| Z-Image Turbo ² | 8 | 53 s | Jan 2027 |
| MiniMax H3 Image | 6 | 54 to 61 s | Dec 2026 |
| Qwen Image 2.1 Turbo ³ | 8 | 60 s | Dec 2026 |
| FLUX.3 Klein ³ | 16 | 72 to 83 s | Dec 2026 |
| Krea 2 Turbo ² | 8 | 89 s | Jan 2027 |
| Krea 2 Identity Edit (640x896) ⁴ | 8 | 2 min 49 s | Jan 2027 |
| Krea 2 Edit (768x768) ⁴ | 8 | 2 min 59 s | Jan 2027 |

**3D, video, music and upscaling**

| Model | What | Time | Measured |
|---|---|--:|---|
| TRELLIS.2 ⁴ | 3D model with colours from one picture | 5 min 55 s | Jan 2027 |
| Wan 2.2 Turbo | 2 s clip, 832x480 | 1 min | Dec 2026 |
| Wan 2.2 Turbo | 5 s clip, 832x480 | 2 min 43 s | Oct 2026 |
| Wan 2.2 Turbo | 1 s clip, 1280x704 | 1 min 10 s | Dec 2026 |
| Wan 2.2 14B ³ | 2 s clip, 480x832 | 9 min | Oct 2026 |
| Motion transfer (Wan 2.2) | 10 s clip, 480x832 | 10 min | Oct 2026 |
| MiniMax H3, with sound ³ | 3 s clip, 384x384 | 5 min 36 s | Oct 2026 |
| ACE-Step 1.5 | 30 s song | 50 s | Dec 2026 |
| ACE-Step 1.5 | 3 min song | 4 min | Dec 2026 |
| ACE-Music V1 Flash | 30 s song | 1 min 53 s | Dec 2026 |
| YuE2 ³ | 30 s song | 2 min 20 s | Dec 2026 |
| Kandinsky 4x | 704x704 to 2816x2816 | about 2 min | Dec 2026 |
| RealESRGAN anime | 1024x1024 to 4096x4096 | 22 s | Nov 2026 |

¹ Model already loaded.  
² Since version 1.6.501: whole picture right after opening the app, loading included, on a cooled phone.  
³ The engine timed on its own, outside the app.  
⁴ One run in version 1.6.501, loading included.

**[Everything it does](https://abrahampaulj.github.io/nightmare-mobile/features/)**, with measurements, and the **[user guide](https://abrahampaulj.github.io/nightmare-mobile/)**, which explains each part.

## What we built

The app started from Local Dream's NPU server (SD 1.5 and SDXL) and its early engine for FLUX.2 Klein and Z-Image. The rest is
Nightmare's own work, and it is public: the server in [`backend/`](backend/), every engine change in [`backend-patches/`](backend-patches/).

**Models brought to the phone**
- **Pictures**: Anima, MOSS-Image, Qwen Image 2.1, Krea 2, Ideogram 4 and 4.6, FLUX.3 Klein, FLUX.1 dev, Krea dev and Fill, Fibo 2.0 and MiniMax H3 Image.
- **Video**: Wan 2.2 5B and 14B, Motion transfer, and MiniMax H3 with sound.
- **How**: more than 180 patches to stable-diffusion.cpp and ggml's Hexagon backend.

**Speed**
- **8-bit mode (INT8)**: the big matrix products run in INT8 on the NPU. MOSS-Image at 8 steps takes 42 s instead of 61 s, Krea 2 Turbo 89 s instead of 125 s. It is the default on most models and chips that support it, and **Run on** switches back to 16-bit.
- **Faster NPU kernels**: joining tensors about 23 times faster, a cheaper softmax and earlier prefetch in flash attention.

**More phones**
- **Big models in little memory**: Wan 2.2 14B streams from storage and runs on a 12 GB phone.
- **Below the flagships**: most of these models also run on the 8 Gen 2 and the 8s chips. The NPU of the 8s Gen 3 and 8s Gen 4 returns wrong results in 16-bit, so they use 8-bit, checked at every start.
- **On the GPU**: FLUX.2 Klein and NitroFusion 2 run on the Adreno GPU, in pieces small enough that the screen keeps responding.

**Your files and your control**
- **Imports**: 16-bit, int8, fp8, mxfp8 and INT4 ConvRot files are converted on the phone, and a GGUF the engine cannot read is repaired.
- **LoRA, ControlNet and IP-Adapter per picture** on SD 1.5 and SDXL, although NPU models are compiled ahead of time (the Swap models, made with [npuforge](https://github.com/AbrahamPaulJ/npuforge)).
- **Diagnose a wrong picture**: it renders again with one part of the NPU moved to the CPU at a time, and names the faulty part.
- **Several models in one flow**: the node graph orders the steps to avoid loading a model twice.

## What your phone needs

Android 12 or newer and, for most models, a Snapdragon with a Hexagon NPU ([without one](#without-a-snapdragon)). Models are not in the APK: each one downloads when you
pick it, and the app shows which ones your phone can run.

| Snapdragon | SD 1.5 | SDXL | Anima | MOSS | Z-Image | Qwen Image 2.1 | FLUX.2 Klein&nbsp;4B | FLUX.2 Klein&nbsp;9B | FLUX.3 Klein |
|---|:-:|:-:|:-:|:-:|:-:|:-:|:-:|:-:|:-:|
| 888, 888+, 7+&nbsp;Gen&nbsp;2 | ✅ |   | ✅ |   |   |   | ✅ |   |   |
| 8&nbsp;Gen&nbsp;1, 8+&nbsp;Gen&nbsp;1 | ✅ |   | ✅ | ✅ |   |   | ✅ |   |   |
| 7+&nbsp;Gen&nbsp;3, 7s&nbsp;Gen&nbsp;3 | ✅ |   | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |   |
| 7&nbsp;Gen&nbsp;4, 8s&nbsp;Gen&nbsp;3, 8s&nbsp;Gen&nbsp;4 | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |   |
| 8&nbsp;Gen&nbsp;2 | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |   |
| 8&nbsp;Gen&nbsp;3 | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| 8&nbsp;Elite, 8&nbsp;Gen&nbsp;5, 8&nbsp;Elite&nbsp;Gen&nbsp;5, 8&nbsp;Elite&nbsp;Gen&nbsp;6 | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |

| Snapdragon | Music | Wan 2.2 | MiniMax H3 \* | Krea 2 \* | Fibo 2 \* | Ideo&shy;gram 4.6 \* |
|---|:-:|:-:|:-:|:-:|:-:|:-:|
| 888, 888+ |   |   |   |   |   |   |
| 7+&nbsp;Gen&nbsp;2 | ✅ |   |   |   |   |   |
| 8&nbsp;Gen&nbsp;1, 8+&nbsp;Gen&nbsp;1 | ✅ | ✅ |   |   |   |   |
| 7+&nbsp;Gen&nbsp;3, 7s&nbsp;Gen&nbsp;3 | ✅ | ✅ |   |   |   |   |
| 7&nbsp;Gen&nbsp;4 | ✅ | ✅ |   |   |   |   |
| 8s&nbsp;Gen&nbsp;3, 8s&nbsp;Gen&nbsp;4 | ✅ | ✅ |   |   |   | ✅ |
| 8&nbsp;Gen&nbsp;2 | ✅ | ✅ |   | ✅ | ✅ | ✅ |
| 8&nbsp;Gen&nbsp;3 | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| 8&nbsp;Elite, 8&nbsp;Gen&nbsp;5, 8&nbsp;Elite&nbsp;Gen&nbsp;5, 8&nbsp;Elite&nbsp;Gen&nbsp;6 | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |

\* needs a phone with 12 GB of RAM.

- **Music on the 888 and 888+**: the app offers ACE-Step 1.5 there, on the CPU (experimental).
- **3D** needs 12 GB of RAM and an 8 Gen 2, 8s Gen 3, 8s Gen 4, 8 Gen 3, 8 Elite or newer; experimental on every chip but the 8 Elite.
- **888, 7+ Gen 2, 8 Gen 1 and 8+ Gen 1**: FLUX.2 Klein 4B runs on the GPU, and NitroFusion 2 runs there too. The NPU
  runs Anima, MOSS-Image and Wan 2.2 Turbo on the 8 Gen 1 and 8+ Gen 1 through HexAnima's kernels; on the 888 and 7+ Gen 2 Anima runs on the CPU,
  15 to 20 minutes for a 512x512 picture. On the 888, Anima Turbo 1.1 and 1.2b can also make pictures from a prompt alone on the GPU
  (experimental), about 2 min 25 s (3 minutes for the first picture) in 10 steps on a Galaxy S21 FE; with a LoRA or a picture going in, the CPU makes them.
- **8 Gen 2, 7 Gen 4 and the 8s chips**: SDXL is Illustrious XL and Juggernaut XL Ragnarok, plain or with LoRA (SDXL Swap), in files made
  for these chips, and Mr.J's SDXL builds, in his tab. On any chip, an SDXL model in MNN format that you import runs on the GPU instead, slower. Below the 8 Gen 3, Qwen Image 2.1 is
  the Turbo model, and on the 7 Gen 4 and the 8s chips it makes pictures from text only.
- **8 Gen 2**: Krea 2 (its edits up to 640x640) and Fibo 2 (Fibo 2.0 Edit Turbo, edits up to 1024x1024) are experimental there.
- **Ideogram 4.6** opens on the 8 Gen 2, 8s Gen 3, 8s Gen 4, 8 Gen 3 and newer, with 12 GB of RAM.

### Without a Snapdragon

On a MediaTek Dimensity, Samsung Exynos or Google Tensor phone, **Anima Turbo 1.1 and 1.2b can be tried on the GPU**, for Text to image (experimental):

- It needs 8 GB of RAM or more and a download of about 5 GB, with about 7.3 GB free while it is made ready. About 5 GB stay on the phone. The app tests the phone's GPU before the download and the model after it, and says so if it cannot run there.
- New pictures start at 512x512. So far it has made pictures on the GPU of a Galaxy S21 FE with a Snapdragon 888, where one took about 2 min 25 s (3 minutes for the first picture) in 10 steps. On a Google Tensor G3 the app's test calculation came out right.
- No LoRAs, no start picture and no mask there yet.

**Stable Diffusion 1.5 runs on the CPU or GPU**, for Text to image,
Image to image and Inpaint, up to 512x512 (experimental):

- **Five models to download**, about 1.2 GB each: AbsoluteReality, Anything V5, ChilloutMix, CuteYukiMix and QteaMix.
- **Your own**: an SD 1.5 or SDXL model in MNN format imports with the **+** in Models.
- SD 1.5 uses the CPU there, and you can choose the GPU in the model's menu. Both are slower than a Snapdragon's NPU. An imported SDXL
  model uses the GPU where it can.
  On a Galaxy S25 Ultra, a 512x512 picture in 20 steps took about 1 min 20 s on the GPU and 2 min 10 s on the CPU; 384x384 on the CPU took 1 min 15 s. Other phones will differ.
- If you try it, [please tell us](https://github.com/AbrahamPaulJ/nightmare-mobile/issues) how it goes.

**NitroFusion 2** runs there too, on the CPU, for Text to image at 512x512 (experimental). It needs 8 GB of RAM or more and a download of about 6.1 GB,
and a picture takes minutes, not seconds.

Remove background and some upscalers run there too. The other picture models, video and Edit a face need a Snapdragon.

The [full table](https://abrahampaulj.github.io/nightmare-mobile/features/#what-your-phone-needs)
has every model and caveat.

## Credits

**Built on Local Dream.** The C++ inference server started as a fork of
[xororz/local-dream](https://github.com/xororz/local-dream): its QNN pipelines, model conversions,
per-chip build tiers and device gating, and the SD 1.5, SDXL and upscaler archives the app
downloads. Anyone interested in how Stable Diffusion runs on a Hexagon NPU should start
there. The DiT and video models run on [stable-diffusion.cpp](https://github.com/leejet/stable-diffusion.cpp) (leejet)
with [happyyzy's Hexagon work](https://github.com/happyyzy/stable-diffusion.cpp), on ggml; Music on
[acestep.cpp](https://github.com/ServeurpersoCom/acestep.cpp), [yue2.cpp](https://github.com/ServeurpersoCom/yue2.cpp) and [audio.cpp](https://github.com/0xShug0/audio.cpp). The Mr.J tab offers
phone builds by [Mr.J](https://huggingface.co/Mr-J-369), the author of Fancy AI, whose GPU and upscaler patches
the DiT engine carries too. On a Snapdragon 8 Gen 1 / 8+ Gen 1, Anima, MOSS-Image and Wan 2.2 Turbo run on the NPU through
[HexAnima](https://github.com/ayanoby/hexanima) ([ayanoby](https://github.com/ayanoby), MIT)'s own Hexagon kernels, built from source and downloaded
by those phones only. The engine's INT8 and fused-operation speed work learned from [Pixfanthav](https://github.com/Pixfanthav)'s
[Metheus](https://github.com/Pixfanthav/Kroma) and its engine [Kengine](https://github.com/Pixfanthav/Kengine): we studied its design and wrote our own code. Every engine, model
and helper, with its authors and licence: **[credits](https://abrahampaulj.github.io/nightmare-mobile/credits/)** and [NOTICE](NOTICE).

## Building it

Everything needed for an APK that renders is here or fetched at a pinned version: the C++ inference server is in
[`backend/`](backend/) and `bash backend/build.sh` builds it (Android NDK 27.2, Rust, CMake; it fetches its vendor
sources and about 3 MB of Qualcomm's QAIRT 2.49 headers). The QNN runtime, the DiT engine and the music
engines are not in the APK: the app downloads them at first use. Step by step for Linux, WSL and Windows:
**[docs/BUILDING.md](docs/BUILDING.md)**.

## Licence

**CC BY-NC 4.0**, inherited from [xororz/local-dream](https://github.com/xororz/local-dream) rather
than chosen; no further restrictions are added. Share it, fork it, build on it. Don't sell it or
ship it inside something you sell. Full text in [LICENSE](LICENSE); third-party components in
[NOTICE](NOTICE). The Qualcomm AI Runtime is under Qualcomm's own terms and is not in this repository.

## Something failed?

Tap the **share** icon on the red error message: it shows a full report with the error, the backend's
log, your phone and model files, but never your prompt. Copy or share it as a `.txt`, then attach it to an
[issue](https://github.com/AbrahamPaulJ/nightmare-mobile/issues), or ask in the [Telegram group](https://t.me/nightmare_mobile). More in the
[troubleshooting guide](https://abrahampaulj.github.io/nightmare-mobile/troubleshooting/).

## Support

Tips are welcome and change nothing: the app stays free, offline and CC BY-NC, and nothing is gated
behind them.

- **[Buy Me a Coffee](https://buymeacoffee.com/abrahampaulj)**
- **[Afdian (爱发电)](https://afdian.com/a/abrahampj)**, for supporters in China and anyone else who prefers it.
  中国用户可以通过爱发电支持。
