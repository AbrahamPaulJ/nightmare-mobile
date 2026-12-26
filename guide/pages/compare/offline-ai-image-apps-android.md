---
title: "The best apps for offline AI image generation on Android"
description: "Nine Android apps that make AI images on the phone itself, compared by chip, models, licence and ease of use. Written by the maker of one of them."
---

# The best apps for offline AI image generation on Android

**I make one of these apps, Nightmare Mobile, so read this with that in mind.** I say where each other app is the better choice, and
every fact about them comes from their maker's own page, linked at the end. All of it was checked on 26 December 2026.

**Short answer:** it depends on your phone and on what you want.

| you want | look at |
|---|---|
| The easiest start, with chat and pictures in one app | Off Grid AI Mobile |
| Stable Diffusion 1.5 on almost any recent phone, in a simple app | Local Dream |
| Many model families, video, music, and flows of nodes on a Snapdragon phone | Nightmare Mobile (mine) |
| Ordinary checkpoint files with no conversion, under an open source licence | Local Diffusion |
| One app for your own PC server, online services and some models on the phone | SDAI |
| Anime pictures on a Snapdragon 8 Gen 1 or 8+ Gen 1 | HexAnima |
| Video on a MediaTek Dimensity or Google Tensor phone | LLM Hub |
| Strong privacy settings, also on a phone without Google services | Box |

"Offline" means the same for all of them: you download a model once, then the picture is made on the phone without a connection.
SDAI can also use servers, so there it depends on the source you choose.

## Side by side

<div class="fit" markdown>

| app | runs on | picture models | code licence |
|---|---|---|---|
| **Nightmare Mobile** (mine) | Android 12+, Snapdragon 888 or newer | SD 1.5, SDXL, Anima, FLUX.2 Klein, Z-Image, Qwen Image 2.1, Krea 2, MOSS-Image and more | CC BY-NC 4.0, non-commercial |
| **Local Dream** | Snapdragon NPU, or processor and graphics chip on most recent Android phones | SD 1.5, SDXL. More in the 3.0 test versions | CC BY-NC 4.0, non-commercial |
| **Off Grid AI Mobile** | Android and iPhone | SD 1.5 models, three SDXL models, FLUX.2 Klein 4B | MIT, open source |
| **Local Diffusion** | Android | SD 1.x, 2.x, SDXL, SD 3 and 3.5, FLUX.1 | Apache 2.0, open source |
| **SDAI** | Android and iPhone | On the phone: SD 1.5, SDXL, Bonsai Image 4B. Many more through servers | AGPL 3.0, open source |
| **HexAnima** | Snapdragon 8 Gen 1 and 8+ Gen 1 only | Anima, MOSS-Image, Qwen Image 2.1 Turbo, FLUX.3 Klein and others | MIT, open source |
| **LLM Hub** | Android, iPhone, computers | Stable Diffusion | PolyForm Noncommercial 1.0.0 |
| **Box** | Android 13+ | Bonsai Image 4B, FLUX.2 Klein, Z-Image Turbo, Iris 3B Turbo | Apache 2.0, open source |
| **Mine Stable<wbr>Diffusion** | Android 11+ with Vulkan 1.2, iPhone (beta), computers | SD 1.x, 2.x, SDXL, Z-Image, SD 3.5, FLUX | GPL 3.0, open source |

</div>

The licence is a real difference. Mine is free and its source code is public, but only for non-commercial use, so it is not open
source in the strict sense. The licence of a *model* is a separate thing: some models allow only non-commercial use in any app.

## Nightmare Mobile (mine)

You put a flow together from boxes and wires, like in ComfyUI, or open a ready one and press Run. It makes pictures, short videos and
songs.

- **Measured on one Galaxy S25 Ultra:** SD 1.5 in 3 to 7 seconds, SDXL in 6 to 47 seconds, FLUX.2 Klein 4B at 1024x1024 in
  21 seconds, a 2 second Wan 2.2 clip in 1 minute.
- **Good for:** many model families in one app, editing, inpainting, ControlNet, video and music.
- **Not good for:** phones without a Snapdragon, where it offers no downloads. It also has more to learn than a simple app, and it is
  not for iPhone.
- **Get it:** the APK on [GitHub](https://github.com/AbrahamPaulJ/nightmare-mobile/releases/latest).

## Local Dream

A Stable Diffusion app that uses the Snapdragon NPU, with the processor and graphics chip as the other way. Nightmare Mobile is
built on its work, and I am grateful for it.

- **Better than mine at:** phones without a Snapdragon, because SD 1.5 runs there on the processor or graphics chip. It reads SD 1.5
  `.safetensors` files directly in the app. One device can also use the models of another one on your network.
- **Know before:** SDXL on the NPU needs a Snapdragon 8 Gen 3 or newer. The newer families (Z-Image, FLUX.2 Klein, Qwen Image 2.1, Krea 2) are in
  the 3.0 alpha versions, not in a finished release yet. New alphas keep coming, many of them with the work of contributors; the maker
  writes that they have little time for it themselves.
- **The maker's own speed:** about 6 to 7 seconds for SDXL with a DMD2 model, on a device with 16 GB of RAM or more.
- **Choose it if** you want Stable Diffusion in a simple app, or your phone has no Snapdragon.

## Off Grid AI Mobile

A private assistant: chat, voice, documents and pictures in one app.

- **Better than mine at:** getting started. You ask for a picture in a chat, and the app chooses the fastest way for your phone. It
  also runs on iPhone and on phones without a Snapdragon, and its code has an open source licence.
- **Know before:** its makers say that FLUX.2 Klein needs 12 GB of RAM and runs on the processor of Snapdragon phones, which is slow. On
  phones such as those with MediaTek Dimensity it runs on the graphics chip. Video belongs to its paid Pro version. Chat and pictures are free.
- **The makers' own speed:** about 5 to 15 seconds for a 512x512 picture on a Snapdragon 8 Gen 1 or newer.
- **Choose it if** you want one app for private chat and pictures, or a free app that also runs on an iPhone.

## Local Diffusion

A straightforward app on top of stable-diffusion.cpp.

- **Better than mine at:** files. It opens ordinary `.safetensors` and `.ckpt` checkpoints, with no conversion for an NPU. It has SD 3 and 3.5
  and PhotoMaker, which mine does not, and an open source licence.
- **Know before:** it works mainly on the processor. Its maker writes that Vulkan is about twice as slow as that, and that OpenCL works only on
  Adreno 7xx graphics chips. The latest release is 0.3, from April 2025. The maker gives no picture times.
- **Choose it if** you have your own checkpoint files and want to use them as they are.

## SDAI

First of all a client for picture generators that run elsewhere, and it can make pictures on the phone too.

- **Better than mine at:** using a computer. It connects to AUTOMATIC1111, SwarmUI and Easy Diffusion servers and to online services such as
  AI Horde and Stability AI. It is on F-Droid and on iPhone, and has an open source licence.
- **Know before:** on Android, making pictures on the phone is text to image only. The maker marks the MNN version of SD 1.5 as alpha and Bonsai as
  experimental.
- **Choose it if** a PC or an online service does the work and you want one app for all of them.

## HexAnima

Anime pictures on the NPU of one generation of chips. It also edits photos and runs MOSS-Image and FLUX.3 Klein.

- **Better than mine at:** the Snapdragon 8 Gen 1 and 8+ Gen 1. It is made for exactly those. My own app uses HexAnima's work for some
  models on those two chips.
- **Know before:** other chips are not supported, the 8 Gen 2, 8 Gen 3 and 8 Elite included. The Anima models are for non-commercial use.
- **The maker's own speed:** about 7 seconds for a 512x768 picture with Anima 2B on a Xiaomi 12T Pro.
- **Choose it if** you have one of those two chips.

## LLM Hub

A large toolbox: chat, agents, speech, pictures, video and music.

- **Better than mine at:** video on phones without a Snapdragon. It uses the NPU of some MediaTek Dimensity and Google Tensor chips.
- **The maker's own speed:** about 46 seconds for a clip of 25 frames on a Dimensity 9500.
- **Choose it if** you want video on such a phone, or many AI tools in one place. Its licence is for non-commercial use, like mine.

## Box

A version of Google's AI Edge Gallery with extra security.

- **Better than mine at:** privacy settings: it has a switch that keeps the app off the network, and a version for phones without Google
  services. It has an open source licence.
- **Know before:** its recommended picture model, Bonsai Image 4B, makes 512x512 pictures on the processor. The maker says to allow a couple of
  minutes for each and about 8 GB of RAM.
- **Choose it if** security matters most and pictures are only one of the things you need.

## Mine StableDiffusion

An app for phones and computers on top of stable-diffusion.cpp, with SD 1.x to FLUX, LoRAs and several pictures in one go. The maker suggests
starting with SD-Turbo or SD 1.5 to see what your device can do, and gives no picture times. **Choose it if** you want the
same app on Android and on your computer.

## Why there is no speed ranking

I have measured only my own app, on one phone. The other times are what each maker says, with other phones, models, sizes and step
counts. They cannot be put side by side, and I have not tested the other apps against mine. If speed decides it for you, install two of them
and try the same model on your own phone.

## How to choose in one minute

1. **Look up your chip.** No Snapdragon: Local Dream, Off Grid or Local Diffusion. Snapdragon 8 Gen 1 or 8+ Gen 1: HexAnima too.
2. **Look at your RAM.** With 8 GB, start with a Stable Diffusion 1.5 model.
3. **Think of the job.** One quick picture: Off Grid or Local Dream. Editing, video, music or your own flows: Nightmare Mobile.
4. **Keep space free.** Models are 1 GB for a small one and more than 10 GB for the largest.

Something wrong or out of date here? [Tell me](https://github.com/AbrahamPaulJ/nightmare-mobile/issues) and I will correct it. The makers
of the other apps are welcome too.

## Sources

All read on 26 December 2026.

- **Nightmare Mobile:** [repository](https://github.com/AbrahamPaulJ/nightmare-mobile), [what your phone needs](../features.md#what-your-phone-needs),
  [demo video with the times](../demo.md)
- **Local Dream:** [repository](https://github.com/xororz/local-dream), [releases](https://github.com/xororz/local-dream/releases),
  [features](https://ld-guide.chino.icu/features), [compatibility](https://ld-guide.chino.icu/compatibility)
- **Off Grid AI Mobile:** [repository](https://github.com/off-grid-ai/OGAM),
  [guide to pictures](https://getoffgridai.co/articles/how-to-generate-ai-images-locally-on-your-android-phone-in-2026-no-cloud-no-subscription/),
  [guide to FLUX.2](https://getoffgridai.co/articles/how-to-run-flux-2-klein-on-your-android-phone-in-2026-offline-ai-images-no-cloud/),
  [guide to video](https://getoffgridai.co/articles/how-to-make-ai-videos-on-your-android-phone-in-2026-wan-2-2-no-credits/)
- **Local Diffusion:** [repository](https://github.com/rmatif/Local-Diffusion), [releases](https://github.com/rmatif/Local-Diffusion/releases)
- **SDAI:** [repository](https://github.com/ShiftHackZ/SDAI-KMP)
- **HexAnima:** [repository](https://github.com/ayanoby/hexanima)
- **LLM Hub:** [repository](https://github.com/timmyy123/LLM-Hub), [licence](https://github.com/timmyy123/LLM-Hub/blob/main/LICENSE)
- **Box:** [repository](https://github.com/jegly/Box)
- **Mine StableDiffusion:** [repository](https://github.com/Onion99/KMP-MineStableDiffusion)
