---
title: "How do I run FLUX.2 Klein on an Android phone?"
description: "Run FLUX.2 Klein 4B on a Snapdragon phone with the free app Nightmare Mobile. Steps, download size, measured time on a Galaxy S25 Ultra, and the limits."
---

# How do I run FLUX.2 Klein on an Android phone?

**Install the free app Nightmare Mobile on a phone with a Snapdragon chip, download FLUX.2 Klein 4B once (5.1 to 6.9 GB,
depending on the chip), and press Run.** After the download the pictures are made on the phone, with no connection and no account.
On a Galaxy S25 Ultra a 1024x1024 picture takes 21 seconds.

Checked against app version 1.6.486, December 2026.

## What you need

| | FLUX.2 Klein 4B | FLUX.2 Klein 9B |
|---|---|---|
| Chip | Any supported Snapdragon. The 8 Gen 2 and newer use the NPU (the phone's AI chip), older ones the graphics chip | Snapdragon 8 Gen 2 or newer |
| Download | 6.7 GB on an 8 Elite, 6.9 GB on an 8 Gen 3, 5.1 GB on an 8 Gen 2 and the 8s chips | 10.7 GB |
| Licence of the model | Apache 2.0 | FLUX Non-Commercial |
| Good for | The first try, quick pictures, editing photos | More detail, slower |

You also need Android 12 or newer. For models of this size we count on 12 GB of RAM. With 8 GB, start with
[Stable Diffusion 1.5](sdxl-offline-android.md), which is made for it.

## Steps

1. [Install the app](../start/install.md) from its GitHub releases page.
2. Tap the model's name at the top of the screen to open **Models**.
3. Open the **Family** menu and choose **FLUX.2**. Tap **Download** on **FLUX.2 Klein 4B**. Use Wi-Fi.
4. When it is done, tap **Use** and choose **Text to image**.
5. Tap the **prompt** node and write one or two plain sentences: `An old sailor smiling at the camera, late afternoon
   light behind him.`
6. Tap **Run**. The picture appears on the output node and is kept in **Results**.

Do this first Run while you are still online. The app gets the engine and the runtime for your chip together with the first
model, and the first Run shows you that everything is there. From then on you can switch to airplane mode.

## How long it takes

Measured on one Galaxy S25 Ultra (Snapdragon 8 Elite), 1024x1024, 4 steps:

| model | time |
|---|---|
| FLUX.2 Klein 4B | 21 s |
| FLUX.2 Klein 9B | 41 s |
| FLUX.2 Klein 4B on the graphics chip instead of the NPU | about 4 minutes |

The first Run after you choose a model also loads it, which takes longer. A hot phone is slower than a cool one. These are
times from one phone, so expect other chips to differ.

## Prompts that work

- Write sentences, not a list of tags.
- Klein runs at CFG 1, and there the **Negative** box is not read. Say what you want to see instead.
- Any size from 512 to 2048 works, in steps of 64 pixels, with no reload.

## Change a photo with it

Klein can also edit a photo from an instruction. This needs a Snapdragon 8 Gen 3 or newer.

1. **Flows → Image edit.**
2. Tap the **image** node and choose the photo.
3. Write the change in the prompt: `make it a snowy winter evening`.
4. **Run.**

You can add up to three more pictures as references and name them in the prompt ("the jacket from image 2"). Keep the size at
512x512 when you use a reference: on a 12 GB phone, 1024x1024 with a reference runs out of memory. A 512x512 edit takes about a
minute on an 8 Elite. More in [Image edit](../flows/image-edit.md).

## Honest limits

- This page is for phones with a Snapdragon. With MediaTek Dimensity, Exynos or Google Tensor, use [Stable Diffusion 1.5, NitroFusion 2 or, experimental, Anima](which-phones.md#my-phone-has-no-snapdragon).
- On chips older than the 8 Gen 2, Klein 4B runs on the graphics chip. On a Galaxy S21 FE with a Snapdragon 888
  a 512x512 picture takes about 7 and a half minutes. On the S25 Ultra's
  graphics chip it is about ten times slower than on its NPU.
- Klein 9B starts at 768x768, because at 1024x1024 Android may close it on a 12 GB phone when other apps hold memory.
- A LoRA made for Klein 9B does not work on Klein 4B, and the other way round.

## See also

[Text to image](../flows/text-to-image.md) · [Which phones can do it?](which-phones.md) ·
[Bring your own model](../models/bring-your-own.md) · [Download the app](https://github.com/AbrahamPaulJ/nightmare-mobile/releases/latest)
