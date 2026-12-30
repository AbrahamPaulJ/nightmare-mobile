---
title: "Can I run ComfyUI-style workflows on an Android phone?"
description: "ComfyUI itself runs on a computer. Nightmare Mobile gives you nodes and wires that run on the phone. What is the same, what differs, and how to build a flow."
---

# Can I run ComfyUI-style workflows on an Android phone?

**ComfyUI itself is made for Windows, Linux and macOS. For the same way of working on the phone, there is Nightmare Mobile: a free
app with nodes and wires, where every node runs on the phone.** It is a separate app, not a version of ComfyUI, and it does not
open ComfyUI workflow files. If you want your exact ComfyUI workflows, use an app that connects to your own computer.

Checked against app version 1.6.486, December 2026.

## Two different wishes

| you want | take |
|---|---|
| To build picture, video and music flows that run on the phone, also without a connection | Nightmare Mobile |
| Your own ComfyUI workflows, custom nodes included, from the sofa | ComfyUI on your computer and a phone client for it, such as [ComfyChair](https://f-droid.org/en/packages/sh.hnet.comfychair/). The computer does the work and has to be on |

## What is the same, and what is not

| in ComfyUI | in Nightmare Mobile |
|---|---|
| Load Checkpoint, CLIP Text Encode, KSampler, VAE Decode | One **Image** generator node does all of it. The text comes from a **Prompt** node |
| Load Image | **Image** node |
| Save Image | **Output** node, and every picture is kept in **Results** with the flow that made it |
| Fifteen nodes for a normal flow | Three or four |
| Only the changed part runs again | The same: nodes that did not change are not run again |
| Custom nodes | None |

## Steps: open a flow and look inside

1. [Install the app](../start/install.md) and download a model in **Models**.
2. Tap ☰, then **Flows**, then **Text to image**.
3. Tap the view button at the top and choose **Advanced**. You now see three boxes joined by wires: Prompt, Text to image,
   Output.
4. Tap a box to open its settings. Drag it to move it, pinch to zoom.
5. Tap **Run**.

## Steps: build your own

This makes a picture and then draws it again with a second model.

1. Start from **Text to image** in the **Advanced** view.
2. Tap **+ Node**. In the **Generate** tab, choose **Image** and the family of your second model.
3. Drag from the output dot of the prompt node to the new node's prompt dot.
4. Drag from the output dot of the first generator to the new node's image dot. Its title changes to **Image to image** (or
   **Image edit** on a model made for editing).
5. Tap the old wire into **Output**, then the bin at its middle. Now drag from the new node's output dot to **Output**.
6. Tap the new node and choose its **Checkpoint**. For image to image, set **Denoise**: lower keeps more of the first picture.
7. Tap **Run**. The app loads each model once per Run.
8. Tap 💾 to save the flow. A saved flow is a small `.json` file that you can share with other people who use the app.

A wire that would make a loop turns red and is refused.

## Things ComfyUI users ask for

- **Grids:** tap the small bars icon beside Seed, Steps, CFG, Denoise or Scheduler. Two settings at once make a grid. See
  [Batching](../flows/batch.md).
- **Pictures made with ComfyUI:** import one, and it opens as a Text to image flow with its prompt, seed, steps, CFG, size and
  LoRAs filled in. The rest of the graph is left out.
- **LoRA:** on the Swap models and the DiT models such as FLUX.2, Z-Image and Anima. **ControlNet:** on the Swap models and
  Anima DiT. **IP-Adapter:** on the Swap models. All are chosen for each picture. See [Advanced](../flows/advanced.md).
- **Checkpoints:** FLUX.2, Z-Image, Krea 2, Anima and MOSS-Image files from CivitAI or Hugging Face import without conversion, as
  `.safetensors` or `.gguf`. See [Bring your own model](../models/bring-your-own.md).
- **An API:** off by default. When it is on, other devices on your network can run your flows. It also answers
  AUTOMATIC1111's `/sdapi/v1/txt2img`. See [Local API](../reference/api.md).

## How long it takes

Measured on one Galaxy S25 Ultra (Snapdragon 8 Elite) at 1024x1024: FLUX.2 Klein 4B 21 s, MOSS-Image with 4 steps 29 s, Z-Image
Turbo 57 s, Qwen Image 2.1 Turbo about 1 minute, Krea 2 Turbo 1 minute 54. A flow with two models takes both times, and the
loading of each model on top.

## Honest limits

- You need Android 12 or newer and a Snapdragon chip. What runs depends on the chip: see
  [Which phones can do it?](which-phones.md)
- There are no custom nodes, so a flow can only use what the app has.
- A phone has 8 to 16 GB of memory for everything. The largest models run in pieces and are slower then.

## See also

[The canvas](../start/canvas.md) · [Nodes and their settings](../reference/nodes.md) · [Flows](../flows/index.md) ·
[Download the app](https://github.com/AbrahamPaulJ/nightmare-mobile/releases/latest)
