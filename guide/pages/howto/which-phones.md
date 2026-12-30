---
title: "Which Android phones can make AI images offline?"
description: "Which Snapdragon chips and how much RAM and storage you need to make AI pictures, video and music on the phone itself with the free app Nightmare Mobile."
---

# Which Android phones can make AI images offline?

**For Nightmare Mobile: a phone with a Snapdragon 888 or newer and Android 12 or newer makes Stable Diffusion 1.5 pictures. For SDXL
you need a Snapdragon 8 Gen 2, 8s Gen 3 or newer, and for the largest models also 12 GB of RAM.** Phones with MediaTek Dimensity, Exynos or
Google Tensor can use only a small part of the app. You need a connection to download a model, and none after that.

Checked against app version 1.6.492, December 2026.

## By chip

Each row can do what the rows above it can, unless it says otherwise.

<div class="fit" markdown>

| Snapdragon | pictures | video | music (ACE-Step 1.5) |
|---|---|---|---|
| 888 and newer | SD 1.5. FLUX.2 Klein 4B and NitroFusion 2 on the graphics chip | no | processor, slow, not timed yet; not on the 888 and 888+ |
| 8 Gen 1, 8+ Gen 1 | also Anima and MOSS-Image on the NPU (being tested) | Wan 2.2 Turbo, up to 2 seconds (experimental) | processor, slow, not timed yet |
| 8 Gen 2 | also SDXL (Illustrious XL and Juggernaut XL Ragnarok, not tried on a real one yet), Z-Image Turbo, FLUX.2 Klein 9B, Qwen Image 2.1 Turbo (experimental). With 12 GB: Krea 2 and Fibo 2.0 Edit (experimental, not tried on a real one yet) | Wan 2.2 Turbo (experimental) | NPU |
| 8s Gen 3, 8s Gen 4 | SDXL (Illustrious XL and Juggernaut XL Ragnarok, not tried on a real one yet), Z-Image Turbo, FLUX.2 Klein 4B and 9B, Anima, MOSS-Image (experimental), Qwen Image 2.1 Turbo from a prompt (experimental) | Wan 2.2 Turbo (experimental) | ACE-Step 1.5 (not tried on a real one yet) |
| 8 Gen 3 | also every SDXL model, Qwen Image 2.1, FLUX.3 Klein, editing a photo by instruction. With 12 GB: Krea 2, Fibo 2.0, MiniMax H3 Image | Wan 2.2 Turbo (alpha). With 12 GB: Wan 2.2 14B, MiniMax H3 with sound | NPU |
| 8 Elite, 8 Elite Gen 5 | also, with 12 GB: Ideogram 4 and FLUX.1 dev | also Neodragon | NPU |

</div>

The Galaxy S25 Ultra, the phone we measure on, has a Snapdragon 8 Elite. Support for the 8 Elite Gen 6 is built in, but nobody has confirmed it
on a real phone yet. The [full table](../features.md#what-your-phone-needs) has every model and every exception.

## How do I find out what my phone has?

1. [Install the app](../start/install.md). It is about 32 MB, without any model.
2. Tap ☰, then **Device**. It shows your chip.
3. Open **Models**. What your phone cannot run is folded away under **Not for this phone**, and every other card shows its size.

You do not have to know your chip's name before you install.

## Memory

- **8 GB of RAM:** the Stable Diffusion 1.5 models.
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

The app opens, but it has no picture or video models to download. Text to image and Image to image work with an SDXL model in MNN format that you import
yourself. That is slow and not a good first step. Other apps are made for more kinds of phones: see our
[comparison](../compare/offline-ai-image-apps-android.md), which says where each of them is the better choice.

## See also

[Install and check your phone](../start/install.md) · [Models](../models/index.md) · [Memory and speed](../reference/memory.md) ·
[Download the app](https://github.com/AbrahamPaulJ/nightmare-mobile/releases/latest)
