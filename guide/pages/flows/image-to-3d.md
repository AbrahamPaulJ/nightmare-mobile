---
title: "Image to 3D on Android, offline"
description: "Make a 3D object (a GLB file) from one picture on the phone with TRELLIS.2: steps, settings, and where the file goes."
---

# Image to 3D

*One picture in, a 3D object you can turn, save and share.*

**Nodes:** Image → Image to 3D → Output.

## Steps

1. **Flows → Image to 3D.** The first Run asks to download TRELLIS.2 and the background remover, once each.
2. Pick a **picture**. One thing that stands out from its background works best; the background is removed for you, and a
   picture that is already cut out is used as it is.
3. **Run.** The object lands on the output node and in Results.
4. **Drag sideways** to turn it. Tap it for full screen: one finger turns it, two fingers zoom and move it. In Results the arrows
   beside the count go to the next result.

**Download** puts the object as a `.glb` file into `Download/Nightmare`; **Share** sends the same file. 3D programs, printing
tools and many web viewers open it.

## Settings

| setting | what it does |
|---|---|
| **Model** | TRELLIS.2 |
| **Seed** | 0 makes a new object each run; keep a number to make the same one again |

The info button on a result shows its triangles, seed and the time it took.

## What to expect

- Things come out best: toys, tools, furniture, food, characters with a clear shape.
- The side the picture does not show is made up.
- Faces of people come out soft, and flat drawings may come out flat.

It needs a phone with 12 GB of memory and an 8 Elite, 8 Elite Gen 5, 8 Gen 5, 8 Gen 3 or 8 Gen 2, or an 8s chip.
Every chip but the 8 Elite is experimental.
