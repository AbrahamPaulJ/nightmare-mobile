---
title: "The best apps for offline AI image generation on Android"
description: "Ten Android apps that make AI images on the phone itself, with a table of features, chips, models and licences. Written by the maker of one of them."
---

# The best apps for offline AI image generation on Android

**This page is written by the maker of Nightmare Mobile, one of these apps, so read it with that in mind.** It says where each other app is the better choice, and
every fact about them comes from their maker's own page, linked at the end. All of it was checked on 26 December 2026.

**Short answer:** it depends on your phone and on what you want.

| you want | look at |
|---|---|
| The easiest start, with chat and pictures in one app | Off Grid AI Mobile |
| Stable Diffusion 1.5 on almost any recent phone, in a simple app | Local Dream |
| Many model families, video, music, and flows of nodes on a Snapdragon phone | Nightmare Mobile |
| Ordinary checkpoint files with no conversion, under an open source licence | Local Diffusion |
| One app for your own PC server, online services and some models on the phone | SDAI |
| Speed with newer models such as FLUX.2 Klein and Krea 2, on a recent Snapdragon phone | Metheus |
| Anime pictures on a Snapdragon 8 Gen 1 or 8+ Gen 1 | HexAnima |
| Video on a MediaTek Dimensity or Google Tensor phone | LLM Hub |
| Strong privacy settings, also on a phone without Google services | Box |

"Offline" means the same for all of them: you download a model once, then the picture is made on the phone without a connection.
SDAI can also use servers, so there it depends on the source you choose.

## Side by side

<div class="fit" markdown>

| app | runs on | picture models | code licence |
|---|---|---|---|
| **Nightmare Mobile** | Android 12+, Snapdragon 888 or newer; on other chips SD 1.5 on the processor or graphics chip, NitroFusion 2 on the processor, and Anima on the graphics chip (experimental) | SD 1.5, SDXL, Anima, FLUX.2 Klein, Z-Image, Qwen Image 2.1, Krea 2, MOSS-Image and more | CC BY-NC 4.0, non-commercial |
| **Local Dream** | Snapdragon NPU, or processor and graphics chip on most recent Android phones | SD 1.5, SDXL. More in the 3.0 test versions | CC BY-NC 4.0, non-commercial |
| **Off Grid AI Mobile** | Android and iPhone | SD 1.5 models, three SDXL models, FLUX.2 Klein 4B | MIT, open source |
| **Local Diffusion** | Android | SD 1.x, 2.x, SDXL, SD 3 and 3.5, FLUX.1 | Apache 2.0, open source |
| **SDAI** | Android and iPhone | On the phone: SD 1.5, SDXL, Bonsai Image 4B. Many more through servers | AGPL 3.0, open source |
| **Metheus** | Android 12+, Snapdragon 8 Gen 2 or newer. Separate editions for some MediaTek and Galaxy devices | Krea 2, Anima, SDXL, FLUX.2 Klein, MOSS-Image, Z-Image | GPL 3.0, open source |
| **HexAnima** | Snapdragon 8 Gen 1 and 8+ Gen 1 only | Anima, MOSS-Image, Qwen Image 2.1 Turbo, FLUX.3 Klein and others | MIT, open source |
| **LLM Hub** | Android, iPhone, computers | Stable Diffusion 1.5, on Android with a few Tensor and Dimensity chips | PolyForm Noncommercial 1.0.0 |
| **Box** | Android 13+ | Bonsai Image 4B, FLUX.2 Klein, Z-Image Turbo, Iris 3B Turbo | Apache 2.0, open source |
| **Mine Stable<wbr>Diffusion** | Android 11+ with Vulkan 1.2, iPhone (beta), computers | SD 1.x, 2.x, SDXL, Z-Image, SD 3.5, FLUX | GPL 3.0, open source |

</div>

The licence is a real difference. Nightmare Mobile is free and its source code is public, but only for non-commercial use, so it is not open
source in the strict sense. The licence of a *model* is a separate thing: some models allow only non-commercial use in any app.

## Which app can do what

All ten make pictures from text. These four small tables show the rest. They were checked on 26 December 2026.

- **yes**: the maker's own pages or public code show it. A short word in its place means only partly, and is explained below the table.
- **no**: the maker says so, or the app's public code or its list of supported phones leaves no doubt. **not yet**: the maker says that it
  is still missing.
- **–**: the maker's pages do not mention it. That is not a no: the app may still do it.

### Making and changing pictures

<div class="fit feat" markdown>

| app | Image to image | Inpaint | Outpaint | Edit by words | Upscale |
|---|---|---|---|---|---|
| Nightmare Mobile | **yes** | **yes** | **yes** | **yes** | **yes** |
| Local Dream | **yes** | **yes** | – | test version | **yes** |
| Off Grid AI Mobile | – | – | – | not yet | – |
| Local Diffusion | **yes** | **yes** | **yes** | – | **yes** |
| SDAI | server | server | – | – | **yes** |
| Metheus | **yes** | **yes** | **yes** | **yes** | **yes** |
| HexAnima | – | – | – | **yes** | **yes** |
| LLM Hub | no | eraser | – | – | **yes** |
| Box | – | eraser | – | – | **yes** |
| Mine Stable<wbr>Diffusion | – | – | – | – | – |

</div>

*Edit by words* means that you give a photo and write what to change. *Test version*: it is in the 3.0 alphas of Local Dream. *Server*: SDAI does it through a PC server or an online service, not
on the phone. *Eraser*: it removes things from a photo, but does not paint new ones from a prompt.

### Steering the picture

<div class="fit feat" markdown>

| app | LoRA | Control<wbr>Net | Refer&shy;ence picture | Node graph | Your own files |
|---|---|---|---|---|---|
| Nightmare Mobile | **yes** | some models | **yes** | **yes** | newer models |
| Local Dream | at import | – | test version | – | SD 1.5 |
| Off Grid AI Mobile | – | – | – | – | converted |
| Local Diffusion | **yes** | **yes** | **yes** | – | **yes** |
| SDAI | server | – | – | – | some builds |
| Metheus | **yes** | – | **yes** | **yes** | **yes** |
| HexAnima | **yes** | – | **yes** | – | Anima |
| LLM Hub | no | – | – | – | no |
| Box | – | – | – | – | GGUF |
| Mine Stable<wbr>Diffusion | **yes** | – | – | – | **yes** |

</div>

*Reference picture* means a character, face or thing taken from a picture you give, for example with IP-Adapter, PhotoMaker or SnapRef.
*Your own files* means ordinary `.safetensors` checkpoints that you do not have to convert first. Nightmare Mobile opens them for the newer families
such as FLUX.2 Klein and Z-Image, but Stable Diffusion 1.5 and SDXL files have to be converted. Local Dream opens SD 1.5 files and can
mix LoRAs in at that moment. Off Grid takes a zip that is already converted. SDAI allows own files only in some of its builds. HexAnima
takes Anima files, and Box takes Stable Diffusion models in GGUF format. *Some models*: ControlNet in Nightmare Mobile works with its SD 1.5 Swap,
SDXL Swap and Anima DiT models.

### More than pictures

<div class="fit feat" markdown>

| app | Video | Music | Chat with an AI | API for other apps |
|---|---|---|---|---|
| Nightmare Mobile | **yes** | **yes** | helper only | **yes** |
| Local Dream | – | – | – | **yes** |
| Off Grid AI Mobile | paid | – | **yes** | chat only |
| Local Diffusion | – | – | – | – |
| SDAI | – | – | – | – |
| Metheus | – | **yes** | – | **yes** |
| HexAnima | **yes** | – | – | – |
| LLM Hub | **yes** | **yes** | **yes** | – |
| Box | – | **yes** | **yes** | – |
| Mine Stable<wbr>Diffusion | – | – | – | – |

</div>

*Paid*: video is in the Pro version of Off Grid. *Helper only*: the chat in Nightmare Mobile builds picture flows for you and is not for general conversation. It uses an AI service or server that you
connect, or, as an experiment, a small model on the phone (8 Gen 3 and newer with 12 GB of memory). *Chat only*: Off Grid shares its chat model with your other devices, not its pictures.

### Phones and licence

<div class="fit feat" markdown>

| app | NPU for pictures | Without Snap&shy;dragon | iPhone | On F&#8209;Droid | Open source licence |
|---|---|---|---|---|---|
| Nightmare Mobile | **yes** | SD 1.5, Nitro&shy;Fusion 2 | no | no | no |
| Local Dream | **yes** | **yes** | no | no | no |
| Off Grid AI Mobile | **yes** | **yes** | **yes** | no | **yes** |
| Local Diffusion | no | **yes** | not yet | no | **yes** |
| SDAI | – | **yes** | **yes** | **yes** | **yes** |
| Metheus | **yes** | other editions | no | no | **yes** |
| HexAnima | **yes** | no | no | no | **yes** |
| LLM Hub | **yes** | some chips | **yes** | no | no |
| Box | – | **yes** | no | no | **yes** |
| Mine Stable<wbr>Diffusion | – | **yes** | test version | no | **yes** |

</div>

This table is about pictures. *SD 1.5, NitroFusion 2*: without a Snapdragon, Nightmare Mobile has five SD 1.5 models to download, Anima Turbo, which can be tried on the graphics chip with 8 GB of RAM or more (experimental: so far it has made pictures on the graphics chip of a Snapdragon 888, none on such a phone), and NitroFusion 2, which runs on the processor at 512x512 with 8 GB of RAM or more and takes minutes for a picture. It also takes SD 1.5 and SDXL models in MNN format that you import. This is new and experimental. *Some chips*: by its
public code, LLM Hub on Android makes pictures on the Google Tensor G5 and G6 and the MediaTek Dimensity 9400 and 9500. *Other editions*:
Metheus has two separate test apps, for some MediaTek Dimensity devices and some Galaxy phones. A *no* under licence means that the
source code is public, but only for non-commercial use. *Test version*: the iPhone app of Mine StableDiffusion is a beta.

Is your app described wrongly, or is something missing? [Open an issue](https://github.com/AbrahamPaulJ/nightmare-mobile/issues) and the
table will be corrected.

## Nightmare Mobile

You put a flow together from boxes and wires, like in ComfyUI, or open a ready one and press Run. It makes pictures, short videos and
songs.

- **Measured on one Galaxy S25 Ultra:** SD 1.5 in 3 to 7 seconds, SDXL in 6 to 47 seconds, FLUX.2 Klein 4B at 1024x1024 in
  21 seconds, a 2 second Wan 2.2 clip in 1 minute.
- **Good for:** choice. Over 110 picture, video and music models are ready to download, the longest list of the ten apps (counted in
  December 2026, models that run on the phone), and it imports checkpoints from CivitAI. Also editing, inpainting and ControlNet.
- **Not good for:** phones without a Snapdragon, where only a few models run, they are slow, and there is no video. It also has more to learn than a simple app, and it is
  not for iPhone.
- **Get it:** the APK on [GitHub](https://github.com/AbrahamPaulJ/nightmare-mobile/releases/latest).

## Local Dream

A Stable Diffusion app that uses the Snapdragon NPU, with the processor and graphics chip as the other way. Nightmare Mobile is
built on its work, with thanks.

- **Better than Nightmare Mobile at:** phones without a Snapdragon, where it has offered SD 1.5 on the processor or graphics chip for longer. It reads SD 1.5
  `.safetensors` files directly in the app. One device can also use the models of another one on your network.
- **Know before:** SDXL on the NPU needs a Snapdragon 8 Gen 2, 8s Gen 3 or newer, and most SDXL models the 8 Gen 3. The newer families (Z-Image, FLUX.2 Klein, Qwen Image 2.1, Krea 2) are in
  the 3.0 alpha versions, not in a finished release yet. New alphas keep coming, many of them with the work of contributors; the maker
  writes that they have little time for it themselves.
- **The maker's own speed:** about 6 to 7 seconds for SDXL with a DMD2 model, on a device with 16 GB of RAM or more.
- **Choose it if** you want Stable Diffusion in a simple app, or your phone has no Snapdragon.

## Off Grid AI Mobile

A private assistant: chat, voice, documents and pictures in one app.

- **Better than Nightmare Mobile at:** getting started. You ask for a picture in a chat, and the app chooses the fastest way for your phone. It
  also runs on iPhone and on phones without a Snapdragon, and its code has an open source licence.
- **Know before:** its makers say that FLUX.2 Klein needs 12 GB of RAM and runs on the processor of Snapdragon phones, which is slow. On
  phones such as those with MediaTek Dimensity it runs on the graphics chip. Video belongs to its paid Pro version. Chat and pictures are free.
- **The makers' own speed:** about 5 to 15 seconds for a 512x512 picture on a Snapdragon 8 Gen 1 or newer.
- **Choose it if** you want one app for private chat and pictures, or a free app that also runs on an iPhone.

## Local Diffusion

A straightforward app on top of stable-diffusion.cpp.

- **Better than Nightmare Mobile at:** files. It opens ordinary `.safetensors` and `.ckpt` checkpoints, with no conversion for an NPU. It has SD 3 and 3.5
  and PhotoMaker, which Nightmare Mobile does not, and an open source licence.
- **Know before:** it works mainly on the processor. Its maker writes that Vulkan is about twice as slow as that, and that OpenCL works only on
  Adreno 7xx graphics chips. The latest release is 0.3, from April 2025. The maker gives no picture times.
- **Choose it if** you have your own checkpoint files and want to use them as they are.

## SDAI

First of all a client for picture generators that run elsewhere, and it can make pictures on the phone too.

- **Better than Nightmare Mobile at:** using a computer. It connects to AUTOMATIC1111, SwarmUI and Easy Diffusion servers and to online services such as
  AI Horde and Stability AI. It is on F-Droid and on iPhone, and has an open source licence.
- **Know before:** on Android, making pictures on the phone is text to image only. The maker marks the MNN version of SD 1.5 as alpha and Bonsai as
  experimental.
- **Choose it if** a PC or an online service does the work and you want one app for all of them.

## Metheus

A fast picture app with an NPU engine of its own. It was called Kroma until December 2026.

- **Better than Nightmare Mobile at:** speed with the newer picture models, by the times that its maker publishes and
  [compares with Nightmare Mobile](https://github.com/Pixfanthav/Metheus/blob/main/docs/RELATED-WORK.md). It also has an open source licence.
- **Like Nightmare Mobile,** it has a node graph, edits pictures by words, keeps a character from a picture and makes songs.
- **Know before:** it is a beta that its maker has checked on only a few phones. A phone with 12 GB of RAM is recommended, and 8 GB is not
  tested. It needs a Snapdragon 8 Gen 2 or newer; some other chips have trial support. The versions for MediaTek and Galaxy
  devices are called technical demonstrations and have two models. SD 1.5 is not in its list of models.
- **The maker's own speed:** at 1024x1024 on a Snapdragon 8 Elite, about 16 seconds for FLUX.2 Klein 4B and 24 seconds for Anima Turbo,
  both in INT8.
- **Choose it if** you have a recent Snapdragon phone with 12 GB of RAM and want the newer picture models quickly.

Another developer keeps a [version with a chat added](https://github.com/438417623wq/Metheus-kxxy). The table is about the original.

## HexAnima

Anime pictures on the NPU of one generation of chips. It also edits photos, runs MOSS-Image and FLUX.3 Klein,
and makes short videos.

- **Better than Nightmare Mobile at:** the Snapdragon 8 Gen 1 and 8+ Gen 1. It is made for exactly those. Nightmare Mobile uses HexAnima's work for some
  models on those two chips.
- **Know before:** other chips are not supported, the 8 Gen 2, 8 Gen 3 and 8 Elite included. The Anima models are for non-commercial use.
- **The maker's own speed:** about 7 seconds for a 512x768 picture with Anima 2B on a Xiaomi 12T Pro.
- **Choose it if** you have one of those two chips.

## LLM Hub

A large toolbox: chat, agents, speech, pictures, video and music.

- **Better than Nightmare Mobile at:** video on phones without a Snapdragon. It uses the NPU of some MediaTek Dimensity and Google Tensor chips.
- **Know before:** pictures are a small part of it. On Android its public code offers Stable Diffusion 1.5 only on the Google Tensor G5 and
  G6 and the MediaTek Dimensity 9400 and 9500.
- **The maker's own speed:** about 46 seconds for a clip of 25 frames on a Dimensity 9500.
- **Choose it if** you want video on such a phone, or many AI tools in one place. Its licence is for non-commercial use, like Nightmare Mobile's.

## Box

A version of Google's AI Edge Gallery with extra security.

- **Better than Nightmare Mobile at:** privacy settings: it has a switch that keeps the app off the network, and a version for phones without Google
  services. It has an open source licence.
- **Know before:** its recommended picture model, Bonsai Image 4B, makes 512x512 pictures on the processor. The maker says to allow a couple of
  minutes for each and about 8 GB of RAM.
- **Choose it if** security matters most and pictures are only one of the things you need.

## Mine StableDiffusion

An app for phones and computers on top of stable-diffusion.cpp, with SD 1.x to FLUX, LoRAs and several pictures in one go. The maker suggests
starting with SD-Turbo or SD 1.5 to see what your device can do, and gives no picture times. **Choose it if** you want the
same app on Android and on your computer.

## Why there is no speed ranking

Only Nightmare Mobile was measured for this page, on one phone. The other times are what each maker says, with other phones, models, sizes and step
counts. They cannot be put side by side, and the other apps were not tested against Nightmare Mobile. If speed decides it for you, install two of them and try the same model on your own phone.

## How to choose in one minute

1. **Look up your chip.** No Snapdragon: Local Dream, Off Grid or Local Diffusion. Nightmare Mobile runs SD 1.5 and NitroFusion 2 there too, and lets you try Anima, all experimental. Snapdragon 8 Gen 1 or 8+ Gen 1: HexAnima too.
   Snapdragon 8 Gen 2 or newer: Metheus too.
2. **Look at your RAM.** With 8 GB, start with a Stable Diffusion 1.5 model.
3. **Think of the job.** One quick picture: Off Grid or Local Dream. Editing, video, music or your own flows: Nightmare Mobile.
4. **Keep space free.** Models are 1 GB for a small one and more than 10 GB for the largest.

Something wrong or out of date here, in the text or in the tables? [Open an issue](https://github.com/AbrahamPaulJ/nightmare-mobile/issues) and it will be corrected. The makers
of the other apps are welcome too.

## Sources

All read on 26 December 2026.

- **Nightmare Mobile:** [repository](https://github.com/AbrahamPaulJ/nightmare-mobile), [what your phone needs](../features.md#what-your-phone-needs),
  [demo video with the times](../demo.md)
- **Local Dream:** [repository](https://github.com/xororz/local-dream), [releases](https://github.com/xororz/local-dream/releases),
  [features](https://ld-guide.chino.icu/features), [compatibility](https://ld-guide.chino.icu/compatibility),
  [its API](https://ld-guide.chino.icu/features/http-api)
- **Off Grid AI Mobile:** [repository](https://github.com/off-grid-ai/OGAM),
  [guide to pictures](https://getoffgridai.co/articles/how-to-generate-ai-images-locally-on-your-android-phone-in-2026-no-cloud-no-subscription/),
  [guide to FLUX.2](https://getoffgridai.co/articles/how-to-run-flux-2-klein-on-your-android-phone-in-2026-offline-ai-images-no-cloud/),
  [guide to video](https://getoffgridai.co/articles/how-to-make-ai-videos-on-your-android-phone-in-2026-wan-2-2-no-credits/)
- **Local Diffusion:** [repository](https://github.com/rmatif/Local-Diffusion), [releases](https://github.com/rmatif/Local-Diffusion/releases)
- **SDAI:** [repository](https://github.com/ShiftHackZ/SDAI-KMP)
- **Metheus:** [repository](https://github.com/Pixfanthav/Metheus), [releases](https://github.com/Pixfanthav/Metheus/releases),
  [how it works](https://github.com/Pixfanthav/Metheus/blob/main/docs/HOW_IT_WORKS.md),
  [its speed comparison](https://github.com/Pixfanthav/Metheus/blob/main/docs/RELATED-WORK.md)
- **HexAnima:** [repository](https://github.com/ayanoby/hexanima), [releases](https://github.com/ayanoby/hexanima/releases)
- **LLM Hub:** [repository](https://github.com/timmyy123/LLM-Hub), [licence](https://github.com/timmyy123/LLM-Hub/blob/main/LICENSE)
- **Box:** [repository](https://github.com/jegly/Box)
- **Mine StableDiffusion:** [repository](https://github.com/Onion99/KMP-MineStableDiffusion)
- **The F-Droid column:** the list of apps on [f-droid.org](https://f-droid.org/packages/)
