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

The 3D program alone, with the picture already cut out, took **about 5 and a half minutes** for a whole figure on a Galaxy S25 Ultra
(8 Elite, two runs). Removing the background comes on top. The more of its space a thing fills, the longer it takes.

## Settings

| setting | what it does |
|---|---|
| **Model** | TRELLIS.2 |
| **Seed** | Random: a new 3D model each run. Open it and keep a number to make the same one again |

The info button on a result shows its triangles, its seed and the time it took.

## What to expect

- One thing with a clear shape comes out best: a toy, a tool, a piece of furniture, a figurine.
- A face that looks straight at you comes out best. A small or turned one can smear.
- The colours follow your picture. Where the 3D model fits it well, the front also takes its details from the picture itself. **Add details from image**, under Post-processing on the result, switches this off and on, without making the object again.
- The side the picture does not show is made up, and small things such as eyes and buttons can be blurred.
