---
title: "How do I run Stable Diffusion or SDXL offline on Android?"
description: "Run Stable Diffusion 1.5 and SDXL on the phone itself with the free app Nightmare Mobile. Which chip you need, steps, sizes, measured times and limits."
---

# How do I run Stable Diffusion or SDXL offline on Android?

**Install the free app Nightmare Mobile, download one model over Wi-Fi, and press Run.** Stable Diffusion 1.5 is about
1 GB and runs on a Snapdragon 888 or newer, and more slowly on other phones. SDXL is about 3.5 GB and needs a Snapdragon 8 Gen 2, 8s Gen 3 or newer. After the download,
both work without a connection. On a Galaxy S25 Ultra, SD 1.5 takes 3 to 7 seconds and SDXL 6 to 47 seconds a picture.

Checked against app version 1.6.492, December 2026.

## Which one should I take?

| | Stable Diffusion 1.5 | SDXL |
|---|---|---|
| Chip | Snapdragon 888 or newer; others on the CPU or GPU, slowly | Snapdragon 8 Gen 2, 8s Gen 3 or newer; most SDXL models need the 8 Gen 3 |
| Download, each model | about 1 GB | about 3.5 GB |
| Picture size | 512 up to 1024, depending on the model | 1024x1024, cropped to the shape you choose |
| Good for | Speed, phones with 8 GB of RAM | Sharper pictures, better composition |

You also need Android 12 or newer.

## Steps

1. [Install the app](../start/install.md) from its GitHub releases page.
2. Tap the model's name at the top of the screen to open **Models**.
3. For SD 1.5, find **AbsoluteReality** (realistic) or **Anything V5** (anime). For SDXL, open the **Family** menu and choose
   **SDXL**.
4. Tap **Download**, wait, then tap **Use** and choose **Text to image**.
5. Tap the **prompt** node. These models like short phrases with commas, the most important first:
   `portrait of an old sailor, weathered face, rim light, 35mm`. In **Negative**, write what to keep out:
   `blurry, low quality, watermark`.
6. Tap **Run**. The picture appears on the output node and is kept in **Results**.

A model your phone cannot run is listed under **Not for this phone**, so you do not download it for nothing.

## How long it takes

Measured on one Galaxy S25 Ultra (Snapdragon 8 Elite), October to December 2026. SD 1.5 at 512 to 768 pixels, SDXL at
1024x1024:

| model | family | time |
|---|---|---|
| Anything V5 | SD 1.5 | 3 s |
| AbsoluteReality | SD 1.5 | 7 s |
| CuteYukiMix | SD 1.5 | 7 s |
| Rin Flanime DMD2 | SDXL, made for few steps | 6 s |
| Juggernaut XL DMD2 | SDXL, made for few steps | 19 s |
| Juggernaut XL | SDXL | 25 s |
| Illustrious XL | SDXL | 47 s |

The first Run after you choose a model also loads it, which takes longer. "DMD2" in a name means a version made for few steps:
that is why it is so much quicker.

## LoRAs, ControlNet and your own checkpoints

- **LoRA, ControlNet and IP-Adapter** work on the **SD 1.5 Swap** and **SDXL Swap** models. You choose them for each
  picture. Fewer chips can run the Swap models, so look at the line under the model's name first. See [Advanced](../flows/advanced.md).
- **Your own checkpoint** has to be converted for the phone's NPU first. Our second free app,
  [npuforge](https://github.com/AbrahamPaulJ/npuforge), does that on the phone, with no PC. Converted zips made for Local Dream
  import as they are. See [Bring your own model](../models/bring-your-own.md).

## Phones without a Snapdragon

On MediaTek Dimensity, Exynos and Google Tensor, five Stable Diffusion 1.5 models run on the processor or the graphics chip (experimental):
see [My phone has no Snapdragon](which-phones.md#my-phone-has-no-snapdragon).

SDXL runs there only as a model in MNN format that you import yourself with the **+** beside **Models**, on the graphics chip or the
processor. It is much slower than on an NPU: about 17 seconds for each step at 1024x1024 on the graphics chip of an 8 Elite, and the processor
is about four times slower than that.

## Honest limits

- SD 1.5 and SDXL read English only. A prompt in Russian or Chinese can be translated on the phone first.
- A phone with less than 16 GB of RAM loads SDXL in parts, to leave memory for your other apps.
- The SDXL files for the 8 Gen 2, 8s Gen 3 and 8s Gen 4 have only been run on a Galaxy S25 Ultra so far.
- SDXL draws a 1024 square and crops it. If you want any width and height, use [FLUX.2 Klein](flux2-klein-android.md) or
  Z-Image.

## See also

[Your first picture](../start/first-picture.md) · [Inpaint](../flows/inpaint.md) · [Which phones can do it?](which-phones.md) ·
[Download the app](https://github.com/AbrahamPaulJ/nightmare-mobile/releases/latest)
