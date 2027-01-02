---
title: "AI image models that run on Android"
description: "Anima, MOSS-Image, FLUX.2 Klein, Z-Image, Qwen Image 2.1, Krea 2, SDXL, SD 1.5 and more: download size, picture sizes and the Snapdragon chip each needs."
---

# Models

A **model** (or **checkpoint**) is the trained network that actually draws. Nightmare ships
without any. You download the ones you want from **Models**, and each is downloaded once and
kept.

Models come in **families**. A family decides how prompts are written, what sizes it draws and
which phones can run it; inside a family, models differ in style.

## The families

| family | models | size each | draws | style | needs |
|---|---|---|---|---|---|
| **SD 1.5** | 21 | ~1 GB | 512–1024 | Fast; realistic, anime and general mixes | Snapdragon 888+; five of them (about 1.2 GB) also without a Snapdragon, on the CPU or GPU, up to 512 ([more](../howto/which-phones.md#my-phone-has-no-snapdragon)) |
| **SD 1.5 Swap** *(experimental)* | AbsoluteReality, CuteYukiMix, Anything V5, or your own npuforge conversion | ~1.3 GB | 512 | LoRAs, ControlNet (canny, depth, openpose) and an IP-Adapter reference picture chosen per render | defaults: 8 Gen 2, 8 Gen 3, 8s Gen 4 and newer (below the 8 Elite the builds are new and not yet confirmed on a phone), not the 8s Gen 3, 7 Gen 4 or 7+ Gen 3; your own conversion: the phone that made it |
| **SDXL** | 48, and 2 in **Community** (8 steps, DMD2 merged). The ones with DMD2 in their name need only 8 steps | 3.4 to 4 GB | 1024 | Sharper, better composition | 8 Gen 3+; Illustrious XL and Juggernaut XL Ragnarok also on the 8 Gen 2, 8s Gen 3, 8s Gen 4 and 7 Gen 4 |
| **SDXL Swap** | Illustrious XL, Juggernaut XL, 2 in **Community**, or your own npuforge conversion | ~3.9 GB | 1024 | LoRAs, ControlNet (canny, depth, openpose) and an IP-Adapter reference picture chosen per render | defaults: 8 Elite+, and with LoRAs only from the 8 Gen 2 (not the 7+ Gen 3); Community: 8 Gen 3+; your own conversion: the phone that made it |
| **Anima** | 9 | ~4.3 GB | 1024 | Anime; slow (about 80 s a picture) | 8 Gen 3+, 12 GB of RAM (on 8 GB phones use Anima DiT) |
| **FLUX.2** | Klein 4B, Klein 9B | 6.7 GB, 10.7 GB | 512–2048 | Understands sentences; edits photos. 9B: more detail, slower, starts at 768 | Klein 4B: every Snapdragon (8 Gen 3: Q8_0, 6.9 GB; 8 Gen 2 and the 8s chips: Q4_0, 5.1 GB; older ones on the GPU). Klein 9B: 8 Gen 2 and newer. Editing a photo with either needs an 8 Gen 3 or newer |
| **Z-Image** | Turbo | 8.8 GB | 512–2048 | Photorealistic, fast for its size | 8 Gen 2+ (on 8 Gen 2 and 8 Gen 3 it is a Q4_0 GGUF: 6.3 GB in all) |
| **NitroFusion 2** | 1 step (2 if you want) | about 9.8 GB (7.2 GB beside Z-Image Turbo: it shares its encoder and decoder) | 512–2048 | Built on Z-Image Turbo: a photorealistic picture in one step, about 20 s at 1024 on an 8 Elite. Tried with text to image so far | 8 Gen 2+ (below the 8 Elite, and on the GPU, it is a Q4_0 GGUF: 3.5 GB, 6.1 GB in all; on an S25 Ultra's GPU 2 to 2.5 minutes at 1024); experimental without a Snapdragon, on the CPU at 512 with 8 GB of RAM or more: minutes a picture ([more](../howto/which-phones.md#my-phone-has-no-snapdragon)) |
| **Qwen Image** | 2.1, 2.1 Turbo | 10.8 GB (16 GB phone: 13.8 GB FP8); Turbo 10.8 GB | 512–2048 | Follows long instructions, legible text; edits photos; slow. Turbo: 8 steps, about 2.5 times faster. Non-commercial use only | 8 Gen 3+ (8 Gen 3 always takes the 10.8 GB build); Turbo 8 Gen 2+, and text to image only on the 8s Gen 3, 8s Gen 4 and 7 Gen 4 |
| **Anima DiT** | Turbo 1.1, Turbo 1.2b | 3.2 GB (5.1 GB download, converted on the phone) | 512–2048 | Anime; about half a minute at 1024 on an 8 Elite | 8 Gen 1+ (on the 8 Gen 1 / 8+ Gen 1 it runs on the NPU through HexAnima's kernels: about a minute at 512x768, 8 steps, on a tester's 8 Gen 1); without a Snapdragon it can be tried on the GPU, for text to image: about 5 GB stay on the phone, and about 7.3 GB must be free during the download (experimental, [more](../howto/which-phones.md#my-phone-has-no-snapdragon)) |
| **Anima DiT** | 2.9B (preview) | 4.2 GB (6.9 GB download, converted on the phone) | 512–2048 | Anime, a larger model with a built-in turbo LoRA: 8 steps at CFG 1, about 95 s at 1024 on an 8 Elite | 8 Gen 1+ |
| **Krea 2** | Turbo | 9.5 GB | 512–2048 | Text to image, Image to image and Inpaint; for Image edit, see the next row. On a 12 GB phone it renders in parts. On an 8 Elite, 2048x2048 needs about 6.5 GB of free memory; with less, the app names 1792x1792. On a Galaxy S25 Ultra 2048x2048 took 8 min 43 s and 1792x1792 took 6 min 4 s | 12 GB RAM, and 8 Gen 3+; 8 Gen 2 (experimental) |
| **Krea 2 Edit**, **Krea 2 Identity Edit** | 8 steps | about 10.4 GB each (0.9 GB with Krea 2 installed: they share its files) | 512–2048, with a photo up to 1024x1024 on an 8 Elite or newer, 768x768 on the 8 Gen 3, 640x640 on the 8 Gen 2 | Image edit, one photo at a time. **Edit** changes a photo by instruction; **Identity Edit** puts the person in a photo into a new scene. Non-commercial use only | 12 GB RAM, and 8 Gen 3+; 8 Gen 2 (experimental) |
| **MOSS-Image** | SFT, 4 steps or 6 to 8 | about 10 GB (6 to 8 steps: 1.2 GB more) | 512–2048 | Text to image, Image to image and Inpaint; no Image edit. Careful and detailed. On an 8 Elite at 1024: about 30 s with 4 steps, 43 s with 6, 52 s with 8. Choose on the card right of the seed, under **Steps**; on an 8 Elite there is also **4-step model, Fast** there (3.2 GB more, about 10 percent quicker) | 8 Gen 2+ (slower below the 8 Gen 3); 8 Gen 1 and 8+ Gen 1: 6 to 8 steps only |
| **MOSS-Image** | Base, 8 steps | 4.4 GB beside SFT | 512–2048 | Text to image, Image to image and Inpaint; no Image edit. The same model before its SFT training | 8 Gen 2+ (slower below the 8 Gen 3) |
| **MOSS-Image** | SFT Q8_0, 6 to 8 steps | 5.7 GB more beside SFT, and 12.2 GB for the copy its first Run makes | 512–2048 | Text to image, Image to image and Inpaint; no Image edit. The same model with its picture part stored in 8-bit, for cleaner detail; the standard SFT stays the default | 8 Gen 1 and 8+ Gen 1 only |
| **Ideogram 4** | 8 steps | about 11.6 GB | 512–2048, starts at 768 | Text to image; Image to image is offered too, but not tried yet. The best at readable text in a picture (signs, posters, labels), with an 8-step speed-up applied every time; about 1 minute at 768 on an 8 Elite. Non-commercial use only | 12 GB RAM, and 8 Elite+ |
| **Ideogram 4.6** | 3 steps, or 12 without the speed-up | about 11 GB (5.9 GB with Ideogram 4 installed: it shares its text encoder and VAE) | 512–2048, starts at 768 | Text to image and Image edit; no Inpaint. Readable text in a picture, with a 3-step speed-up, or 12 steps without it (tap the card right of the seed). At 3 steps on a cool Galaxy S25 Ultra, 768x768 takes about 21 s from text and 25 s for an edit, 1024x1024 from text about 28 s; a warm phone takes longer. Non-commercial use only | 12 GB RAM, and 8 Gen 2, 8s Gen 3, 8s Gen 4 or 8 Gen 3+ |
| **FLUX.3** | Image Klein, 16 steps | about 6.2 GB (3.9 GB with Krea 2 installed: it shares Krea 2's text encoder) | 512–2048 | Text to image and Image edit. Black Forest Labs' newest model: sharp detail, good prompt following, readable text; about 45 s at 512 and 2 min at 1024. FLUX Kommunity License, non-commercial use only | 8 Gen 3+ |
| **FLUX.1** | dev, 20 steps | about 10.8 GB | 512–2048 | Text to image, Image to image and Inpaint. Black Forest Labs' FLUX.1 dev: about 4 min at 512 and 6 min at 1024 on an 8 Elite. **FLUX.1 Krea dev** (6.8 GB more, it shares dev's text encoders and VAE) is their version for natural looking photographs. **FLUX.1 Fill dev** (6.8 GB more, it shares dev's text encoders and VAE) is BFL's inpainting model: it sees the hole it fills, Inpaint only. Non-commercial use only | 8 Elite+, 12 GB |
| **Fibo 2.0** | Edit Turbo, 4 steps | about 8.4 GB (6 GB with Krea 2 installed: it shares Krea 2's text encoder) | 512–2048 | Wire a picture into the Image edit flow and say what to change: Bria's 8B editor keeps the rest of the picture and writes text on signs. With no picture, text to image too (about a minute at 896x1600 on an 8 Elite), and Inpaint. **Fibo 2.0 Dev** (4.9 GB more beside Edit Turbo) is the base model: 30 steps, closer to the prompt, about 13 min at 576x1024 on an 8 Elite. **RMBG 3.0** (4.9 GB more) removes a photo's background. Non-commercial | 8 Gen 3+, 12 GB; Edit Turbo also on the 8 Gen 2 (experimental, edits up to 1024x1024) |
| **MiniMax H3 Image** | 6 steps | about 15 GB (13 GB with Krea 2 installed: it shares Krea 2's text encoder) | 512 to 4096, up to 9.4 megapixels, starts at 1536 | Text to image, Image to image and Image edit (edits from about 1536x1536). MiniMax's picture model, made from its H3 video model: 54 to 61 s at 1024 and 3 min 18 s at 2048x3072, 6 steps, on a Galaxy S25 Ultra. Good at text on signs. Under the MiniMax-H3-Image Community License, which does not cover the EU, the UK, South Korea or the US | 8 Gen 3+, 12 GB |

Qwen Image 2.1 and its Turbo each keep their own copy of the text encoder and decoder (6.6 GB),
so installing both takes about 21.6 GB.

Anima and Anima DiT are one family, **Family ▾ → Anima**: the DiT ones first, then the ones
converted for the NPU.

The first model you download also fetches the NPU runtime for your phone's chip (about 36 to 38 MB, once);
it stays through app updates. On an **8 Elite Gen 6** the DiT models run with a Gen 6 build of the
engine's NPU code.

Besides picture models, **Models** also holds:

- **Upscalers**: models that enlarge a picture, most of them small; Kandinsky 4x (2.2 GB) redraws fine detail. [Upscale](../flows/upscale.md)
- **Video**: Wan 2.2 Turbo (6.25 GB), text and image to video; Neodragon (8.6 GB), the fastest; Wan 2.2 14B (about 19.4 GB), the best motion and detail, slow; Wan 2.2 Fun Control (6.87 GB, 3.45 GB beside Wan 2.2 Turbo), for Motion transfer; NSFW Wan 1.3B, listed with **Show mature content** on; MiniMax H3 (17.5 GB), clips with sound, and MiniMax H3 Reference (14.4 GB more), a clip that keeps a picture's subject. [Video](../flows/video.md)

<figure markdown>
  ![The Models tab, SD 1.5 family](../img/models-installed.png){ .screen }
</figure>

**Community** models (a badge on their cards; search for `community`) were converted by
people in the community with npuforge on an 8 Gen 3, so they run on the 8 Gen 3 and newer. They are downloaded unchanged from their converters' pages.

## Which to start with

- **Any phone:** *AbsoluteReality* (realistic) or *AnythingV5* (anime), SD 1.5. Small and quick.
- **To inpaint:** add *AbsoluteReality Inpaint*, a dedicated inpainting model.
- **8 Gen 3 and up:** an SDXL model for sharper, larger pictures.
- **8 Gen 3 and up:** *FLUX.2 Klein*. Prompts in plain sentences, and photo editing.

## In this section

- **[Download, switch and delete](manage.md)**: the Models tab row by row.
- **[Bring your own](bring-your-own.md)**: import a model from CivitAI, LocalDream or npuforge.
- **[LoRAs and embeddings](loras.md)**: small add-ons that change a model's style.
