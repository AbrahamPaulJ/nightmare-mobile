---
title: "Upscale photos with AI on Android, offline"
description: "Make a photo larger and sharper on the phone itself with a small upscaler model, and no upload."
---

# Upscale a photo

*A picture from the gallery, enlarged. No checkpoint involved. The upscaler is its own small
model.*

**Nodes:** Image → Output, with **Upscale** on in the output's **Post-processing**.

## First: install an upscaler

**Models → Upscalers.** Five are offered:

| upscaler | size | best for |
|---|---|---|
| **RealESRGAN x4plus anime** | 8–11 MB | Drawings, anime, flat colour (the Anime button) |
| **4x UltraSharp V2 Lite** | 21–24 MB | Photos (the Realistic button) |
| **Remacri 4x** | 64 MB | Photos with film grain, skin and fabric texture: it keeps them where the others smooth them away |
| **UltraSharp 4x** (the full model) | 64 MB | Lots of detail on photos and art |
| **Winky 4x** (WinkyUpscaler 2 Detailed) | 12–17 MB | Photos with skin, hair and leaves: natural, without added patterns |

The upscale window always shows two buttons, **Realistic** and **Anime**. Each says which model it
runs. Which model that is can be changed right there: the small **arrow joined to the right side of
a button** opens the upscalers that fit it, and choosing one makes it that button's model. It is the
same choice as [Settings → Models → Upscale buttons](../reference/settings.md#upscale-buttons), so
the two always agree. Until you change it, the buttons run the two built-in upscalers.

On a phone without a Snapdragon the built-in two and Winky 4x cannot run. The buttons are then **Remacri 4x** (Realistic) and
**UltraSharp 4x** (Anime), which run on the processor and take longer.

<figure markdown>
  ![The upscale window: two split buttons, each naming its model](../img/upscale-picker-buttons.png){ .screen }
</figure>

You can also import your own upscaler with **+** next to the **Models** title: a converted `.bin`,
or an ESRGAN model as CivitAI and OpenModelDB share them (`.pth` or `.safetensors`, 4x, 2x or 1x,
for example 4x-UltraSharp or RealESRGAN x2plus). An ESRGAN runs on the NPU: about 22 seconds to take
a 1024x1024 picture to 4096x4096 on an 8 Elite. The first one you import also downloads the engine
it runs on (about 23 MB) if no DiT model has fetched it yet.

## Steps

1. **Flows → Upscale a photo.**
2. Tap the **image** node and choose the picture.
3. Tap the **output** node and open **Post-processing**: **Upscale** is on. Tap the line under its name to choose the
   **upscaler** (Realistic or Anime) and the **scale** (2×, 3× or 4×).
   The same arrow is joined to each upscaler button there: tap the button to use it, the arrow to change the
   model behind it.
4. **Run.**

The output node shows what it received **above** what it made, each with its own save and share
buttons.

<figure markdown>
  ![The output node with Upscale on](../img/inspector-auto-upscale.png){ .screen }
</figure>

!!! info "The 4096-pixel limit"
    A result may not exceed 4096 pixels on its longer side. If the scale you chose would pass
    that, the largest scale that fits is used instead, and the app tells you. Scales that would
    not fit are dimmed in the chooser.

## Upscaling any flow's result

The **Upscale** row is on every output node, so any flow can enlarge its own result: switch it on after a Run and the picture
that is there is enlarged at once. Left on, every new picture comes out bigger too.

## Upscaling something you already made

In **Results**, open a picture and tap the **upscale** button. The enlarged picture is kept as a
new item and the original stays. Its **ⓘ What made this** names the upscaler that was used.

To enlarge several at once, select them and tap **Upscale** in the selection bar: see
[Results](../reference/results.md#upscale-the-selection).
