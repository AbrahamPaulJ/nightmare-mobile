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
3. If you have them, add pictures of its **other sides**: Left, Right, Back. Each is optional.
4. **Run.** The line above Run names the stage it is on. The 3D model lands on the output node and in Results.

## Pictures of the other sides

- **A picture of the back helps most.** The 3D model then more often comes out whole and facing forward. If a part is wrong, change the seed.
- Use the **same thing in the same pose**, from its left, its right or its back. Less has to be made up that way.
- In the **Left** picture a figure looks to the left, in the **Right** picture to the right.
- **Each picture adds about 2.5 minutes** on a Galaxy S25 Ultra (8 Elite).
- In Advanced they are the ports **left**, **right** and **back** of the node.

## Turn it, save it

- **On the page:** drag sideways to turn it. Dragging up or down scrolls the page.
- **Full screen:** tap it. One finger turns it in every direction, two fingers zoom and move it, a tap closes it. In Results
  the arrows beside the count go to the next result.
- **Download** puts it as a `.glb` file into `Download/Nightmare`. **Share** sends the same file. 3D programs, printing tools
  and many web viewers open it.

## How long it takes

**About 6 minutes** in the app on a Galaxy S25 Ultra (8 Elite, one run with other apps in use), from Run to the finished colours, removing
the background included. The more of its space a thing fills, the longer it takes.

## Settings

| setting | what it does |
|---|---|
| **Model** | TRELLIS.2 |
| **Steps** | 12 to 50, 12 at the start. How many passes the rough form, the shape and the colours each get. More take longer |
| **Triangles** | 10,000 to 300,000, 150,000 at the start. Fewer make a smaller file, for games or printing, and small details such as eyes go flat |
| **Seed** | Random: a new 3D model each run. Open it and keep a number to make the same one again |

The info button on a result shows its triangles, its seed and the time it took.

## What to expect

- One thing with a clear shape comes out best: a toy, a tool, a piece of furniture, a figurine.
- A face that looks straight at you comes out best. A small or turned one can smear.
- The colours follow your picture. Where the 3D model fits it well, the front also takes its details from the picture itself. **Add details from image**, under Post-processing on the result, switches this off and on, without making the object again.
- A side that no picture shows is made up, and small things such as eyes and buttons can be blurred.
