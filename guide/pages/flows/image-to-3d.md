---
title: "Image to 3D on Android, offline"
description: "Make a 3D model (a GLB file) from one picture on the phone with TRELLIS.2: what to download, how long it takes, turning it and saving it."
---

# Image to 3D

*Turn a picture of a figure, a character or a thing into a 3D model you can turn with your finger. Made on the phone, without the internet.*

**Nodes:** Image → Image to 3D → Output.

## What you need

- **A phone with 12 GB of memory** and an 8 Elite, 8 Elite Gen 5, 8 Gen 5, 8 Gen 3, 8 Gen 2, 8s Gen 3 or 8s Gen 4. Every chip
  but the 8 Elite is experimental.
- **TRELLIS.2**, 6.4 GB, once.
- **The background remover**, 0.2 GB, once. If you have used **Remove background** before, it may be there already.

## Steps

1. **Flows → Image to 3D.** The first Run asks for the downloads that are still missing.
2. Pick a **picture**. One thing that stands out from its background works best. The background is removed for you, and a
   picture that is already cut out is used as it is.
3. **Run.** The line above Run names the stage it is on. The 3D model lands on the output node and in Results.

## Turn it, save it

- **On the page:** drag sideways to turn it. Dragging up or down scrolls the page.
- **Full screen:** tap it. One finger turns it in every direction, two fingers zoom and move it, a tap closes it. In Results
  the arrows beside the count go to the next result.
- **Download** puts it as a `.glb` file into `Download/Nightmare`. **Share** sends the same file. 3D programs, printing tools
  and many web viewers open it.

## How long it takes

Measured on a Galaxy S25 Ultra (8 Elite), one run each, with the picture already cut out:

| picture | time | lowest free memory (at the start) |
|---|---|---|
| a person | 3 min 57 s | 3.3 GB (5.2 GB) |
| a drawn character | 4 min 8 s | 3.3 GB (5.1 GB) |
| a teapot | 6 min 38 s | 2.6 GB (5.3 GB) |

The more of its space a thing fills, the longer it takes.

<!-- OPEN --> **[OPEN: placeholders. These three are runs of the 3D program alone, in an earlier state. A whole run in the app, with the cutting out and the newer colour steps, is still to be measured.]**

## Settings

| setting | what it does |
|---|---|
| **Model** | TRELLIS.2 |
| **Seed** | Random: a new 3D model each run. Open it and keep a number to make the same one again |

The info button on a result shows its triangles, its seed and the time it took.

## What to expect

- Figurines and characters with a clear shape come out best, and things: toys, tools, furniture, food.
- The colours are those of your picture. Where the shape fits the picture well, the front of the 3D model carries the picture itself.
- Seen from the side, the edge of the picture can smear.
- The side the picture does not show is made up, and small things such as eyes and buttons can be blurred.
