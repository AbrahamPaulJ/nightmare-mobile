# Nightmare Mobile: local AI image generation on Android

**A free Android app for on-device AI image generation, video and music, fully offline.** Run Stable Diffusion 1.5, SDXL,
Anima, MOSS-Image, FLUX.2, Z-Image, Qwen Image, Ideogram 4.6, Wan 2.2 video and MiniMax H3 video with sound on the Snapdragon NPU:
over 110 ready models, plus your own from CivitAI, with ComfyUI-style nodes made for touch. Download a model once: after that,
no server, no account, no cloud.

No Snapdragon? Stable Diffusion 1.5 also runs on the CPU or GPU of Dimensity, Exynos and Tensor phones. More GPU and NPU support
for these phones is planned.

**[Download the APK](https://github.com/AbrahamPaulJ/nightmare-mobile/releases/latest)** ·
**[Demo video](https://abrahampaulj.github.io/nightmare-mobile/demo/)** ·
**[Telegram group](https://t.me/nightmare_mobile)** ·
**[All releases](https://github.com/AbrahamPaulJ/nightmare-mobile/releases?q=prerelease%3Afalse)** ·
**[User guide](https://abrahampaulj.github.io/nightmare-mobile/)** ·
**[Report a problem](https://github.com/AbrahamPaulJ/nightmare-mobile/issues)**

**Works on** Android 12 or newer with a Snapdragon 888, any Snapdragon 8 Gen, 8s Gen or 8 Elite, a 7+ Gen 2 or 7+ Gen 3, a 7s Gen 3
or a 7 Gen 4. [What runs on your chip](#what-your-phone-needs).

**No Snapdragon?** On a MediaTek Dimensity, Samsung Exynos or Google Tensor phone, Stable Diffusion 1.5 runs on the **CPU or GPU**: five
models to download, or your own (experimental). The other models need a Snapdragon. [More](#without-a-snapdragon).

<p align="center">
  <a href="https://abrahampaulj.github.io/nightmare-mobile/demo/"><img src="docs/media/demo-race.jpg" alt="15 text to image models racing on one Galaxy S25 Ultra, from Anything V5 in 3 seconds to Krea 2 Turbo in 1 minute 54; links to the 65 second demo video"></a>
</p>

## Why it is worth a look

- **The most models, and the widest choice**: more ready to download than any other app in our
  [comparison of ten](https://abrahampaulj.github.io/nightmare-mobile/compare/offline-ai-image-apps-android/) (December 2026).
  - **Over 110 in the app**, from more than 15 families: 110 for pictures, 6 for video and 4 for music.
  - **Over 60 more from [Mr.J](https://huggingface.co/Mr-J-369)** (the author of Fancy AI), in their own tab.
  - **Your own, from CivitAI**: over 1,000 checkpoints there are FLUX.2 Klein, Z-Image, Krea 2, Anima or MOSS-Image, the
    families you can import with no conversion. Thousands of SD 1.5 and SDXL ones can be converted on a PC with
    [npuforge](https://github.com/AbrahamPaulJ/npuforge).
- **Fast, with real times** (a Galaxy S25 Ultra, above): SD 1.5 in 3 to 7 s, SDXL at 1024x1024 in
  6 to 47 s, FLUX.2 Klein 4B and NitroFusion 2 in under 25 s, MOSS-Image in 29 s (4 steps) or 46 s (8 steps),
  Z-Image Turbo and Qwen Image 2.1 Turbo in about a minute, Krea 2 Turbo in under 2.
- **Video too**: Wan 2.2 makes a 5 s clip at 832x480 in under 3 minutes, MiniMax H3 makes clips with speech,
  sound and music, and Motion transfer moves your picture the way a video you pick moves.
- **Music**: a sung song from a description and your lyrics with ACE-Step 1.5 (or its XL, YuE2, or ACE-Music V1 Flash,
  made with [ACE Music](https://acemusic.ai)), up to 3 minutes,
  on the NPU: about a minute for 30 s on an 8 Elite. Listen while it is still being made, add LoRAs, import your
  own ACE-Step or YuE2 GGUF, or have YuE2 sing your words to the melody of a song you pick (a cover) or to a score you edit.
- **A real node graph, made for fingers**: ComfyUI's nodes and wires, with a one-step Default view when you just
  want a picture. Every result reopens as the flow that made it.
- **Your own models**: a CivitAI FLUX.2, Z-Image, Qwen Image, Krea 2, Anima or MOSS-Image fine-tune
  (`.safetensors` or GGUF) runs as it is, with no conversion. Search and download checkpoints from CivitAI, and LoRAs
  from CivitAI and Hugging Face, inside the app.
- **The desktop toolbox**: inpaint and outpaint, tap to select (Segment Anything), ControlNet, IP-Adapter,
  LoRAs, hires fix, Fix faces and hands (ADetailer), editing by instruction (FLUX.2 Klein, Qwen Image,
  Fibo 2.0, Ideogram 4.6, MiniMax H3 Image), background removal (BiRefNet on any phone, RMBG 3.0), one or two characters from a picture each (SnapRef on Anima, one character on MOSS-Image, no LoRA), upscalers (Kandinsky ImageSR 2.0 Flash redraws fine detail, Winky and others take seconds), seed, setting and prompt batches as grids, and A1111 `parameters` in every saved PNG.
  A picture described as a prompt, and a short idea written up as a full one, by Qwen3-VL 4B on the phone.
- **Your look**: dark, black or light with an accent colour, or the Material 3 style with your wallpaper's colours and your phone's font.
- **Offline and private**: nothing is uploaded, and an optional content filter (Settings, Results) holds back
  nudity on the phone. A local API (off by default) also speaks AUTOMATIC1111's
  `/sdapi/v1/txt2img`, so other apps can use your phone as their image generator.

<p align="center">
  <img src="docs/media/app-inpaint.png" width="48%" alt="Nightmare Mobile's Default view on a phone: the prompt and the photo on the left, the settings of Anima Inpaint on the right, Run at the bottom">
  <img src="docs/media/app-swap.gif" width="48%" alt="A finished character swap made on the phone with Anima Inpaint: the slider goes from the photo to the result, one character is replaced in both panels and the rest stays">
</p>
<p align="center"><em>Left: the Default view with Anima Inpaint. Right: a character swap made on the phone, before and after.</em></p>

<p align="center">
  <img src="docs/media/app-text-to-image.png" width="32%" alt="Text to image in Nightmare Mobile's Default view: the prompt and settings of Anima Turbo with the finished anime picture, a woman in a green coat on a snowy train platform">
  <img src="docs/media/app-image-to-image.png" width="32%" alt="Image to image in Nightmare Mobile: a photo of a farm and the anime painting Anima Turbo made from it">
  <img src="docs/media/app-video.gif" width="32%" alt="Image to video in Nightmare Mobile: a photo of a kingfisher and the moving clip Wan 2.2 made from it">
</p>
<p align="center"><em>Text to image and image to image with Anima Turbo, image to video with Wan 2.2. The pictures and the clip were made on a phone.</em></p>

**[Everything it does](https://abrahampaulj.github.io/nightmare-mobile/features/)**, with measurements, and the **[user guide](https://abrahampaulj.github.io/nightmare-mobile/)**, which explains each part.

## What we built

The app started from Local Dream's NPU server (SD 1.5 and SDXL) and its early DiT engine (FLUX.2 Klein and
Z-Image). The rest is Nightmare's own work: the server's source is in [`backend/`](backend/), and every engine change
is public in [`backend-patches/`](backend-patches/):

- **Most of the models, brought to the phone here**: Qwen Image 2.1, Krea 2, Anima, MOSS-Image, Ideogram 4 and 4.6,
  FLUX.3 Klein, Fibo 2.0 Edit and Dev, FLUX.1 dev, Krea dev and Fill, and MiniMax H3 Image, and all of the video: Wan 2.2 5B and 14B, motion transfer (Wan 2.2
  Fun Control) and MiniMax H3 with sound. Where the engine lacked a model or ran it wrong on the NPU, we ported or
  fixed it: more than 180 patches to stable-diffusion.cpp and ggml's Hexagon backend.
- **A 14B video model on a 12 GB phone**: Wan 2.2 14B's two experts stream from storage instead of sitting in RAM.
- **Faster NPU kernels, measured**: tensor concat about 23 times faster, a cheaper softmax and earlier prefetch
  in flash attention (a 5 s Wan clip renders 8.6 % faster from that alone), threaded copies.
- **DiT models below the flagships**: the engine runs on the 8 Gen 2 and the 8s chips, and every Snapdragon gets
  FLUX.2 Klein and NitroFusion 2 on the Adreno GPU, in pieces small enough that the screen keeps responding. On
  the 8s Gen 3 and 8s Gen 4 the NPU's matrix unit turned out to return wrong results on every model in 16-bit, so
  those chips use its 8-bit mode instead; it is checked at every start, and if that is wrong too they run with it off.
- **A faster 8-bit mode**: FLUX.2 Klein, Z-Image, MOSS-Image, Krea 2 and Anima run their big matrix products
  in INT8 on the 8 Gen 3, 8 Elite and 8 Elite Gen 5 (MOSS-Image at 8 steps, 1024x1024, Galaxy S25: 62 to 46 seconds; FLUX.2 Klein 9B, Z-Image and Krea 2 too).
  FLUX.3 Klein and Fibo 2.0 Edit Turbo do so on the 8 Elite, almost twice as fast (the steps of FLUX.3 Klein at 1024x1024: 117 to 152 seconds before, 67 to 77 now), and MiniMax H3 Image too
  (6 steps on a Galaxy S25 Ultra: 1024x1024 in 54 to 61 seconds, before 75 to 77; 2048x3072 in 3:18, before 6:47).
  It is the default there; pick NPU in **Run on** for 16-bit. Qwen Image 2.1 Turbo has it as the default on the 8 Elite
  and, experimental, on the 8 Gen 2, 7+ Gen 3 and 8 Gen 3 (tested on another chip set to their limits); on the 8 Elite Gen 5 pick NPU INT8 for it.
  On the 8s Gen 3, 8s Gen 4 and 7 Gen 4 it is experimental too, for text to image: a small decoder finishes the picture on the NPU.
  Wan 2.2 Turbo has it as the default on the 8 Elite (25 frames at 1280x704: 89 to 70 seconds).
- **Drop-in fine-tunes**: a CivitAI DiT checkpoint imports as it is; int8, int8 ConvRot, fp8 and mxfp8 files, and 16-bit
  MOSS-Image and Anima ones, become Q8_0 on the phone, INT4 ConvRot files become Q4_0, and a self-made GGUF the engine cannot read is repaired on import.
- **LoRA, ControlNet and IP-Adapter chosen per render** on SD 1.5 and SDXL, on an NPU whose models are compiled
  ahead of time (the Swap models, converted with our [npuforge](https://github.com/AbrahamPaulJ/npuforge)).
- **Diagnose a wrong picture**: it renders again with each part of the NPU moved to the CPU in turn, and the
  one that comes out right names the faulty part on your chip.
- **A node graph for fingers**: a touch canvas, and a scheduler that orders
  a graph with several checkpoints so each one loads once.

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

| Snapdragon | Music | Wan 2.2 | MiniMax H3 \* | Krea 2 \* | Fibo 2 \* | Ideo&shy;gram 4.6 \* | Neo&shy;dragon |
|---|:-:|:-:|:-:|:-:|:-:|:-:|:-:|
| 888, 888+ |   |   |   |   |   |   |   |
| 7+&nbsp;Gen&nbsp;2 | ✅ |   |   |   |   |   |   |
| 8&nbsp;Gen&nbsp;1, 8+&nbsp;Gen&nbsp;1 | ✅ | ✅ |   |   |   |   |   |
| 7+&nbsp;Gen&nbsp;3, 7s&nbsp;Gen&nbsp;3 | ✅ | ✅ |   |   |   |   |   |
| 7&nbsp;Gen&nbsp;4 | ✅ | ✅ |   |   |   |   |   |
| 8s&nbsp;Gen&nbsp;3, 8s&nbsp;Gen&nbsp;4 | ✅ | ✅ |   |   |   | ✅ |   |
| 8&nbsp;Gen&nbsp;2 | ✅ | ✅ |   | ✅ | ✅ | ✅ |   |
| 8&nbsp;Gen&nbsp;3 | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |   |
| 8&nbsp;Elite, 8&nbsp;Gen&nbsp;5, 8&nbsp;Elite&nbsp;Gen&nbsp;5, 8&nbsp;Elite&nbsp;Gen&nbsp;6 | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |

\* needs a phone with 12 GB of RAM.

- **888, 7+ Gen 2, 8 Gen 1 and 8+ Gen 1**: FLUX.2 Klein 4B runs on the GPU, and NitroFusion 2 runs there too. The NPU
  runs Anima, MOSS-Image and Wan 2.2 Turbo on the 8 Gen 1 and 8+ Gen 1 through HexAnima's kernels; on the 888 and 7+ Gen 2 Anima runs on the CPU,
  15 to 20 minutes for a 512x512 picture.
- **8 Gen 2, 7 Gen 4 and the 8s chips**: SDXL is Illustrious XL and Juggernaut XL Ragnarok, plain or with LoRA (SDXL Swap), in files made
  for these chips that have only been run on a Galaxy S25 Ultra so far, and Mr.J's SDXL builds, in his tab. On any chip, an SDXL model in MNN format that you import runs on the GPU instead, slower. Below the 8 Gen 3, Qwen Image 2.1 is
  the Turbo model, and on the 7 Gen 4 and the 8s chips it makes pictures from text only.
- **8 Gen 3 and 8 Gen 2**: ACE-Music V1 Flash (Music) is experimental there: not tried on a real one yet, only on another phone set to their limits.
- **8 Gen 2**: Krea 2 and Fibo 2 (Fibo 2.0 Edit Turbo, edits up to 1024x1024) are experimental there: tested on another phone set to this chip's limits,
  not on a real one yet.
- **Ideogram 4.6** is experimental: it opens on the 8 Gen 2, 8s Gen 3, 8s Gen 4, 8 Gen 3 and newer, with 12 GB of RAM, and has only been run on a Galaxy S25 Ultra. The 8 Gen 2, 8 Gen 3 and the 8s chips
  were tested on that phone set up to run like them, not on real ones yet.

### Without a Snapdragon

On a MediaTek Dimensity, Samsung Exynos or Google Tensor phone, **Stable Diffusion 1.5 runs on the CPU or GPU**, for Text to image,
Image to image and Inpaint, up to 512x512 (experimental):

- **Five models to download**, about 1.2 GB each: AbsoluteReality, Anything V5, ChilloutMix, CuteYukiMix and QteaMix.
- **Your own**: an SD 1.5 or SDXL model in MNN format imports with the **+** in Models.
- SD 1.5 uses the CPU there, and you can choose the GPU in the model's menu. Both are slower than a Snapdragon's NPU. An imported SDXL
  model uses the GPU where it can.
  On a Galaxy S25 Ultra, a 512x512 picture in 20 steps took about 1 min 20 s on the GPU and 2 min 10 s on the CPU; 384x384 on the CPU took 1 min 15 s. Other phones will differ.
- Nobody has confirmed it on a phone with one of these chips yet. If you try it, [please tell us](https://github.com/AbrahamPaulJ/nightmare-mobile/issues) how it goes.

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
