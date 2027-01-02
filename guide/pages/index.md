---
title: "Local AI image generation on Android, offline and free"
description: "On-device AI image generation on Android: Stable Diffusion, SDXL, Anima, MOSS-Image, FLUX.2, Z-Image and more, video with Wan 2.2 and MiniMax H3, and music. Free, no account, offline after the model download. For Snapdragon phones; on others Stable Diffusion 1.5, NitroFusion 2 and, experimental, Anima."
---

# Nightmare Mobile: local AI image generation on Android

**Nightmare Mobile is a free Android app for on-device AI image generation, short videos and songs.** You download a
model once. After that it works offline, with no account and no upload. It runs on the NPU (the AI chip) of Snapdragon
phones: you describe what you want, press **Run**, and the picture appears a few seconds to a few minutes later, depending
on the model.

It works a little differently from most apps: every job is a small **flow** of boxes
(**nodes**) joined by lines (**wires**): a prompt box, a generator, an output. You never have
to build one from scratch: the app ships ready-made flows for every job, and you can just open
one and press Run. When you want more control, the same boxes let you see and change every
step.

**[Download the APK](https://github.com/AbrahamPaulJ/nightmare-mobile/releases/latest)** · **[Demo video](demo.md)** ·
**[Telegram group](https://t.me/nightmare_mobile)** · **[All releases](https://github.com/AbrahamPaulJ/nightmare-mobile/releases)** ·
**[Everything it does](features.md)** · **[Report a problem](https://github.com/AbrahamPaulJ/nightmare-mobile/issues)**

<figure markdown>
  ![The canvas as it first opens: a prompt node, a Text to image node and an output node](img/screen-first-run.png){ .screen }
  <figcaption>The first screen: a Text to image flow, ready to run. The app draws the screens in this guide itself, so pictures in them are plain blocks of colour.</figcaption>
</figure>

## Where to start

<div class="grid cards" markdown>

- **New here?** Start with [Install and check your phone](start/install.md), then
  [Your first picture](start/first-picture.md). Ten minutes, most of it the download.
- **Want a specific job?** [Flows](flows/index.md) has a page for each: edit a photo, redo
  one area, enlarge, make a video or a song.
- **Looking up a setting?** The [Reference](reference/index.md) explains every node, knob and
  Settings switch.
- **Something went wrong?** [Troubleshooting](troubleshooting.md) covers the common failures.

</div>

## What it can do

| job | flow | page |
|---|---|---|
| A picture from a description | Text to image | [Text to image](flows/text-to-image.md) |
| Re-imagine a photo | Image to image | [Image to image](flows/image-to-image.md) |
| Redo one area of a photo, or extend it | Inpaint | [Inpaint](flows/inpaint.md) |
| Paste an object from another photo, blended in | Inpaint + Add Objects | [Add Objects](flows/add-objects.md) |
| Make a photo bigger and sharper | Upscale a photo | [Upscale](flows/upscale.md) |
| Change a photo by instruction ("make it winter") | Image edit | [Image edit](flows/image-edit.md) |
| A clip of up to 5 seconds from text or a photo | Text / Image to video | [Video](flows/video.md) |
| Your picture moving like a video you choose | Motion transfer | [Video](flows/video.md#motion-transfer) |
| A song from a description and your lyrics | Music | [Music](flows/music.md) |
| A 3D object from one picture | Image to 3D | [Image to 3D](flows/image-to-3d.md) |
| Try many seeds or settings at once | any flow + Batch | [Batching](flows/batch.md) |

## What your phone needs

- **Android 12 or newer**, and for most models a **Snapdragon** processor. On other chips (MediaTek Dimensity, Exynos,
  Google Tensor) Anima Turbo can be tried on the GPU, Stable Diffusion 1.5 runs on the CPU or GPU, and NitroFusion 2 on the CPU (all experimental): see [My phone has no Snapdragon](howto/which-phones.md#my-phone-has-no-snapdragon).
- Which models you can use depends on the chip:

| chip | can run |
|---|---|
| Snapdragon 888 and newer | SD 1.5 models, upscaling; FLUX.2 Klein 4B and NitroFusion 2 on the graphics chip (GPU), slower than on a newer NPU: Klein 4B takes about 7 and a half minutes at 512 on a Galaxy S21 FE with an 888. On the 888 also Anima Turbo 1.1 and 1.2b: on the GPU from a prompt alone (experimental, about 2 min 25 s (3 minutes for the first picture) at 512 on a Galaxy S21 FE), otherwise on the CPU, about 15 to 20 minutes |
| Snapdragon 8 Gen 1, 8+ Gen 1 | + Anima DiT (Turbo 1.1, Turbo 1.2b and 2.9B) and MOSS-Image SFT on the NPU through HexAnima's own kernels (with the switch off, Anima runs on the CPU, about 15 to 20 minutes at 512), and short Wan 2.2 Turbo clips |
| Snapdragon 8 Gen 2, 8s Gen 3 and newer | + Z-Image, NitroFusion 2, FLUX.2 Klein 4B and 9B, Anima DiT with Character from one picture (experimental below the 8 Elite), SD 1.5 Swap (not on the 8s Gen 3, 7 Gen 4 or 7+ Gen 3). The NPU of the 8s Gen 4, 8s Gen 3 and 7 Gen 4 runs these in its 8-bit mode, checked at every start; if the check fails, the pictures are still right, but slower. Also MOSS-Image and Wan 2.2 video; also Qwen Image 2.1 Turbo (on the 8s Gen 4, 8s Gen 3 and 7 Gen 4 for text to image only); on the 8 Gen 2 with 12 GB, Krea 2, its two edits and Fibo 2.0 Edit (experimental); SDXL on the 8 Gen 2, 8s Gen 3, 8s Gen 4 and 7 Gen 4: Illustrious XL and Juggernaut XL Ragnarok, also with LoRAs (SDXL Swap). With 12 GB also Ideogram 4.6, text to image and edit (not on the 7+ Gen 3 or 7 Gen 4) |
| Snapdragon 8 Gen 3 and newer | + the other SDXL models, Anima (12 GB), Qwen Image, MOSS-Image, FLUX.3 Klein, Image edit, Wan 2.2 video and Motion transfer; with 12 GB also Krea 2, Fibo 2.0, MiniMax H3 (video with sound), MiniMax H3 Image and Wan 2.2 14B |
| Snapdragon 8 Elite and newer | + Neodragon video, Illustrious XL Swap with ControlNet and IP-Adapter; with 12 GB also Ideogram 4 and FLUX.1 dev, Krea dev and Fill |
| Snapdragon 8 Elite Gen 6 | the NPU and DiT models above |

- **Storage**: models are downloaded separately, from about 1 GB (an SD 1.5 model) to
  about 19.4 GB (Wan 2.2 14B). SDXL and Anima models are about 3 to 5 GB, and most of the newer ones (FLUX.2, Z-Image, Krea 2, MOSS-Image) 5 to 11 GB. The app tells you each size before you download.
- **Memory**: 8 GB of RAM runs the SD 1.5 models; 12 GB runs everything, some of it slowly
  (FLUX.2 Klein 9B starts at 768 to stay inside it; Krea 2 renders in parts).

The app checks your chip itself and says plainly when a model or flow cannot run on it.

## Privacy

Pictures, video and music are made on the phone. There is no account, no analytics and no upload, and a
picture only leaves when you share it yourself. The app goes online only for things you ask for: to
download a model or LoRA, to search CivitAI or Hugging Face for one (your search words go to that
site), and for [Chat](reference/agent.md), if you use it with your own key (your messages go to the provider you
chose). More in the [Privacy policy](privacy.md).
