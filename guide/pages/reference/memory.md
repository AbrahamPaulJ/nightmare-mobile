# Memory and speed

Image models are large, from about 1 GB to over 10 GB, and a phone has 8 to 16 GB of RAM
for everything. Nightmare manages this for you; this page explains what it does, so a slow
first Run or a model being let go is not a surprise.

## A loaded model stays loaded while you are using the app

The first Run after choosing a model **loads** it, which takes a few seconds (longer for big
models). After that it stays loaded, so the next Run starts at once. A **video** model is the exception: it is let go two minutes after its last clip, even with the app open. The line under the top
bar shows it: `AbsoluteReality (idle)` means loaded and waiting.

Switching to a different model, or, for SD 1.5, a different resolution, means loading again.
A flow that uses two models loads each once per Run, and the app tells you before you press
Run.

## Models too big to keep

Some models take so much of the phone's memory that a second render in a row would not fit.
For those, the model is **let go after each Run**, and the next Run loads it again (a few
seconds, since the phone keeps the files cached). The run log says so when it happens.

On a 12 GB phone this applies to models of about 7.5 GB and more: **Z-Image Turbo**, **NitroFusion 2**, **FLUX.2 Klein 9B**, **Qwen Image 2.1**, **Krea 2**, **Ideogram 4**, **FLUX.1**, **Fibo 2.0** and **MiniMax H3 Image**. A 16 GB phone keeps most of them loaded, but not Qwen Image 2.1, Ideogram 4 or MiniMax H3 Image. Any model is also let go when a Run leaves the phone about 1 GB of free memory or less.

**Qwen Image 2.1** also loads its parts **one at a time**: the text encoder, then the image
model, then the decoder, giving each back before the next. That is why it fits on a 12 GB
phone at all, and part of why it is slower.

## Big models when memory is short

The largest image models (Krea 2, Z-Image, NitroFusion, Ideogram 4, Fibo 2.0, FLUX.1, MiniMax H3 Image, and big
checkpoints you import) are measured against the memory **free when you press Run**. With room to spare, the model
runs whole. When the phone is short, it runs **in pieces**, a few blocks at a time, so it fits and leaves the phone
about 2 GB to keep your other apps alive. In pieces is slower, so closing other apps before a big render can make it
faster. This works the same on 12 GB and 16 GB phones.

MiniMax H3 Image's largest size depends on the chip: up to 3072x3072 (about 9.4 megapixels) on an 8 Elite, smaller on
an 8 Gen 3. A size that does not fit is refused before the render starts, with the largest that does.

## When you leave the app

**Close the app**: swipe it away from recent apps, or back out of it, and the model is let go
**at once**, even in the middle of a render (a closed app has abandoned it).

**Step away**: Home, switching to another app, the photo picker, and the model stays for
**one minute**, so a quick trip does not cost a reload; after that it is let go, or at once if
the phone reports it is short of memory. A render you step away from is never interrupted: it
finishes first, then the minute starts.

Coming back costs one reload on your next Run.

## Low RAM mode (SDXL and Anima)

SDXL and Anima models can either stay fully loaded (faster, with a live preview while they
render) or load each part on demand and free it after use (**low RAM mode**). Below 16 GB of RAM, SDXL always uses low RAM mode; Anima starts with it on, and you can turn it off.

**Settings → Performance → Memory** has a switch for each, set automatically from your phone's RAM.
You only need to touch them if:

- you have **16 GB** and an SDXL or Anima model is killed during a render → turn low RAM mode
  **on**;
- you have **12 GB** and Anima is still killed with low RAM mode on → also turn on
  **Anima DiT sequential loading** (slower per step).

## If the app is killed during a render

Android closes apps that use too much memory. If a render stops and the app restarts:

1. Close other apps, especially games and camera apps, and try again.
2. Use a smaller size. Memory grows with the picture's area.
3. For SDXL or Anima, check low RAM mode is on (above).
4. For a FLUX.2 edit with a reference picture, use 512 × 512.

See also [Troubleshooting](../troubleshooting.md).
