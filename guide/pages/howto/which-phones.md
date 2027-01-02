---
title: "Which Android phones can make AI images offline?"
description: "Which chips (Snapdragon, and Dimensity, Exynos or Tensor for Anima, SD 1.5 and NitroFusion 2) and how much RAM and storage you need to make AI pictures, video and music on the phone itself with the free app Nightmare Mobile."
---

# Which Android phones can make AI images offline?

**For Nightmare Mobile: a phone with a Snapdragon 888 or newer and Android 12 or newer makes Stable Diffusion 1.5 pictures. For SDXL
you need a Snapdragon 8 Gen 2, 8s Gen 3 or newer, and for the largest models also 12 GB of RAM.** Phones with MediaTek Dimensity, Exynos or
Google Tensor make Stable Diffusion 1.5 pictures too, more slowly, on the processor (CPU) or graphics chip (GPU), and NitroFusion 2 pictures on the processor. Anima on their graphics chip is new and experimental. You need a connection to download a model, and none after that.

Checked against app version 1.6.502, January 2027.

## By chip

Each row can do what the rows above it can, unless it says otherwise.

<div class="fit" markdown>

| Snapdragon | pictures | video | music (ACE-Step 1.5) |
|---|---|---|---|
| 888 and newer | SD 1.5. FLUX.2 Klein 4B and NitroFusion 2 on the graphics chip | no | processor, slow, not timed yet; on the 888 and 888+ experimental |
| 8 Gen 1, 8+ Gen 1 | also Anima and MOSS-Image on the NPU | Wan 2.2 Turbo, up to 2 seconds | processor, slow, not timed yet |
| 8 Gen 2 | also SDXL (Illustrious XL and Juggernaut XL Ragnarok), Z-Image Turbo, FLUX.2 Klein 9B, Qwen Image 2.1 Turbo. With 12 GB: Krea 2 with its two edits and Fibo 2.0 Edit (experimental), and Ideogram 4.6. These also edit a photo by instruction | Wan 2.2 Turbo | NPU |
| 8s Gen 3, 8s Gen 4 | SDXL (Illustrious XL and Juggernaut XL Ragnarok), Z-Image Turbo, FLUX.2 Klein 4B and 9B, Anima, MOSS-Image, Qwen Image 2.1 Turbo from a prompt. With 12 GB: Ideogram 4.6, which also edits a photo by instruction | Wan 2.2 Turbo | NPU, in its 8-bit mode |
| 8 Gen 3 | also every SDXL model, Qwen Image 2.1, FLUX.3 Klein, and editing a photo by instruction with 8 GB too. With 12 GB: Krea 2, Fibo 2.0, MiniMax H3 Image, Ideogram 4.6 | Wan 2.2 Turbo. With 12 GB: Wan 2.2 14B, MiniMax H3 with sound | NPU |
| 8 Elite, 8 Elite Gen 5 | also, with 12 GB: Ideogram 4 and FLUX.1 dev | also Neodragon | NPU |

</div>

**A 3D model from one picture** (TRELLIS.2) needs 12 GB of RAM and an 8 Gen 2, 8s Gen 3, 8s Gen 4, 8 Gen 3, 8 Elite or newer. It is experimental on every chip but the 8 Elite.

The Galaxy S25 Ultra, the phone we measure on, has a Snapdragon 8 Elite. Support for the 8 Elite Gen 6 is built in. The [full table](../features.md#what-your-phone-needs) has every model and every exception.

## How do I find out what my phone has?

1. [Install the app](../start/install.md). It is about 33 MB, without any model.
2. Tap ☰, then **Device**. It shows your chip by its name, and whether pictures, videos, music and the chat model run on it.
3. Open **Models**. What your phone cannot run is folded away under **Not for this phone**, and every other card shows its size.

You do not have to know your chip's name before you install.

## Memory

- **8 GB of RAM:** the Stable Diffusion 1.5 models, and everything the table names for your chip without "with 12 GB", such as SDXL, Anima and Wan 2.2 Turbo.
- **12 GB of RAM:** everything the chip supports, some of it slowly.
- **16 GB of RAM:** most large models stay loaded between two pictures, so the next one starts sooner.

If Android closes the app during a picture, close other apps or choose a smaller size.

## Storage

| what | size of the download |
|---|---|
| SD 1.5 model | about 1 GB |
| SDXL model | about 3.5 GB |
| ACE-Step 1.5 (music) | about 4.4 GB |
| Wan 2.2 Turbo (video) | 6.25 GB |
| FLUX.2 Klein 4B | 5.1 to 6.9 GB |
| Z-Image Turbo | 8.8 GB, or 6.3 GB on the 8 Gen 2 and 8 Gen 3 |
| Wan 2.2 14B (video) | about 19.4 GB |

## How fast is it?

Measured on one Galaxy S25 Ultra, October to December 2026:

| job | time |
|---|---|
| SD 1.5 picture, 512 to 768 pixels | 3 to 7 s |
| SDXL picture, 1024x1024 | 6 to 47 s |
| FLUX.2 Klein 4B picture, 1024x1024 | 21 s |
| Z-Image Turbo picture, 1024x1024 | 57 s |
| Krea 2 Turbo picture, 1024x1024 | 1 min 54 s |
| MiniMax H3 Image picture, 1024x1024, 6 steps | 54 to 61 s |
| 2 second clip at 832x480, Wan 2.2 Turbo | 1 min |
| 30 second song, ACE-Step 1.5 | 50 s |

Older chips are slower. The first Run after you choose a model also loads it.

## My phone has no Snapdragon

On MediaTek Dimensity, Samsung Exynos and Google Tensor, Anima Turbo can be tried on the graphics chip (GPU, experimental), Stable Diffusion 1.5 runs on the processor (CPU) or the graphics chip (GPU), and NitroFusion 2 on the processor. This is
experimental. Tell us how it goes on [GitHub](https://github.com/AbrahamPaulJ/nightmare-mobile/issues).

- **Anima Turbo 1.1 and 1.2b:** [Text to image](../flows/text-to-image.md) on the graphics chip. You need 8 GB of RAM or more and a download of about 5 GB, with about 7.3 GB free while it is made ready. About 5 GB stay on the phone. The app tests the
  graphics chip before the download and the model after it. If one of them does not pass, it says so. If the results are wrong, the model is removed and stays off. New pictures start at 512x512. So far it has made pictures on the graphics
  chip of a Galaxy S21 FE with a Snapdragon 888, where one at that size took about 2 min 25 s (3 minutes for the first picture) in 10 steps. On a Google Tensor G3 the app's test calculation came out right. LoRAs, a start picture and a mask do not work there yet. If the app says that too little memory is
  free, close other apps or restart the phone.
- **What works with Stable Diffusion 1.5:** [Text to image](../flows/text-to-image.md), [Image to image](../flows/image-to-image.md) and [Inpaint](../flows/inpaint.md), up to 512x512. On a phone with 6 GB of memory or less it starts at 384x384, and you can change the size.
  [Remove background](../flows/remove-background.md) and some [upscalers](../flows/upscale.md) run there too.
- **Models:** AbsoluteReality, Anything V5, ChilloutMix, CuteYukiMix and QteaMix, about 1.2 GB each. The app offers one at the first start. You can
  also [import](../models/bring-your-own.md) an SD 1.5 or SDXL model in MNN format.
- **NitroFusion 2:** [Text to image](../flows/text-to-image.md) at 512x512, in one step, on the processor only. It needs 8 GB of RAM or more and a download of about 6.1 GB,
  and a picture takes minutes, not seconds.
- **CPU or GPU:** SD 1.5 starts on the CPU, an imported SDXL model on the GPU where it can. In **Models**, **⋮ → Run on** switches a model to the GPU, which can be faster or draw
  broken pictures, depending on the phone. If the GPU crashes or gives an empty picture with an SD 1.5 model, the app draws it again on the CPU
  and stays there. If a picture looks broken, choose the CPU yourself.
- **How long, Stable Diffusion 1.5:** longer than on a Snapdragon's NPU. On a Galaxy S25 Ultra, a 512x512 picture in 20 steps took about 1 min 20 s on the GPU and 2 min 10 s on the CPU; 384x384 on the CPU took 1 min 15 s. Other phones will differ. On the CPU, a 512x512 picture used about 3 GB of memory; 384x384 used less than 2 GB.
- **What does not work:** the other picture models, LoRAs, ControlNet and IP-Adapter with the Stable Diffusion 1.5 models, video and Edit a face.

An older Snapdragon whose NPU the app cannot use gets the same five models, and draws with them on the GPU. For other apps that run on such phones, see our
[comparison](../compare/offline-ai-image-apps-android.md).

## See also

[Install and check your phone](../start/install.md) · [Models](../models/index.md) · [Memory and speed](../reference/memory.md) ·
[Download the app](https://github.com/AbrahamPaulJ/nightmare-mobile/releases/latest)
