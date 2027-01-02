---
title: "Edit photos with AI on Android, offline"
description: "Change a photo by instruction, on the phone, with FLUX.2 Klein, FLUX.3 Klein or Qwen Image 2.1. For Snapdragon 8 Gen 3 or newer."
---

# Image edit

*A photo and a prompt: the whole picture is re-rendered to follow it, rather than nudged.*

**Nodes:** Prompt and Image → Image edit → Output. **Needs a Snapdragon 8 Gen 3 or newer** and
one of the edit models: **FLUX.2 Klein** (4B or 9B), **FLUX.3 Klein**, **Qwen Image 2.1**, **Fibo 2.0 Edit**, **Ideogram 4.6**, **Krea 2 Edit** or **Krea 2 Identity Edit** or **MiniMax H3 Image**.
On an **8 Gen 2** with 12 GB of RAM it opens with **Ideogram 4.6**, **Fibo 2.0 Edit** (experimental, up to 1024x1024) and the two **Krea 2** edits (experimental, up to 640x640).
FLUX.3 Klein follows direct changes best ("Change the text on the sign to say Fibo, and make the scarf blue");
for a change to the whole scene ("make it winter"), use Fibo 2.0 Edit.

Where [Image to image](image-to-image.md) repaints a photo loosely, an edit model reads the
photo as a reference and follows an **instruction**: the composition survives, the content
changes. *Make it winter*, *turn the car red*, *put a hat on the dog*.

## Steps

1. Install **FLUX.2 Klein**, **FLUX.3 Klein**, **Qwen Image 2.1**, **Fibo 2.0 Edit**, **Ideogram 4.6**, **Krea 2 Edit** or **MiniMax H3 Image** under Models (see below for which).
2. **Flows → Image edit.** It opens on the edit model selected in Models; if the selected model is not an edit model, it opens as FLUX.2.
3. Tap the **image** node and choose the photo.
4. Write the instruction in the **prompt**: `make it a snowy winter evening`.
5. **Run.**

To change only one part of the picture with FLUX.2, open the **edit** node's page (Default view), tap the **Swap flow** icon and choose **Inpaint**: the same picture opens with a **Mask** to paint. Klein then edits around the mask and only the
masked part is pasted back, so the rest stays exactly as it was ([Inpaint](inpaint.md)).

## FLUX.2 or Qwen?

| | FLUX.2 Klein 4B | Qwen Image 2.1 |
|---|---|---|
| Download | 6.7 GB | 10.8 GB (13.8 GB FP8 on a 16 GB phone) |
| Speed (edit, 8 Elite) | about a minute at 512 | about 14 minutes at 1024 (Turbo: about 8) |
| Strength | Fast, good at style and scene changes | Follows long instructions; reads the photo with a vision model; can write legible text |
| Best size | **512 × 512** with a reference (see below) | smaller sizes are much faster |

Start with FLUX.2. Reach for Qwen when FLUX.2 does not understand what you asked.

## More pictures: references

Up to **four pictures** can go into one edit: the base photo is **image 1** and up to three
references are **image 2, 3 and 4**. Name them in the prompt:
`put the jacket from image 2 and the hat from image 3 on the person in image 1`.

- **Default view:** the edit page has a **References** row. Tap **+** to add a picture, tap a
  thumbnail to replace it, and its **x** to remove it (the ones after it move up a number). The
  **+** is dimmed, and says why when tapped, once there are four pictures or when this phone does
  not have the memory for another at the current size.
- **Advanced view:** the node has a **reference** input; wiring a picture into it shows a
  **reference 3** input, and that one shows **reference 4**.

Each reference makes the edit slower and needs more memory, so add only the ones you need.

**Krea 2 Edit** and **Krea 2 Identity Edit** read one picture, the one you wire into **image**; they have no References row.

<figure markdown>
  ![The Image edit node with a reference](../img/inspector-flux-reference.png){ .screen }
</figure>

You can also wire **only** a reference and no base photo: *generate something new, guided by
this picture*.

!!! warning "Keep FLUX.2 at 512 with a reference"
    With FLUX.2, a reference is processed at your **output** size, not its own. On a 12 GB
    phone a 1024 × 1024 edit with a reference runs out of memory; 512 × 512 finishes in about
    a minute. The Reference tab warns you when the size is too big. For Qwen, reference editing
    is new. Please report how it goes.

    On a Snapdragon 8 Gen 3, a reference is read at about half a megapixel (around 724 × 724)
    whatever the output size, so a 1024 × 1024 output fits; the output keeps its size. Where a size was measured not to fit (Klein 9B, Qwen Image 2.1 Turbo), the run log says so before rendering and
    names a size that does.

## Krea 2: which of the two edits

Both run on Krea 2 Turbo's own files: 0.9 GB each if you have Krea 2 Turbo, about 10.4 GB without it. 8 steps, for personal and
non-commercial use only.

| | Krea 2 Edit | Krea 2 Identity Edit |
|---|---|---|
| Use it to | change something in a photo, such as a jacket or the season | put the person in a photo into a new scene |
| Write | what should change | the new scene, with the person in it |
| Time for one edit at 768x768, loading included (Galaxy S25 Ultra, cooled) | 2 min 18 s | 2 min 21 s |
| Time in the app at 640x896, loading included (Galaxy S25 Ultra, one run) | not measured | 2 min 49 s |

In the one comparison made so far, Edit changed a whole jacket where Identity Edit changed only its sleeves, and Identity Edit
kept the face closest in a new scene.

- **One photo at a time.** With a photo, the size starts at 768x768 and goes up to 1024x1024 in any shape on an 8 Elite or newer. On an 8 Gen 3 it goes up to 768x768, on an 8 Gen 2 up to 640x640. For a picture from text alone, use Krea 2 Turbo.
- **Phones:** 12 GB of memory and an 8 Gen 3 or newer, or an 8 Gen 2. On the 8 Gen 2 they are experimental. Not on the 8s chips today.
- On an 8 Elite or newer with less than 16 GB of memory, an edit needs about 4.5 GB of it free. Above 768x768 it needs about 5.8 GB free, on a 16 GB phone too. With less, the app says so before it starts.

## MiniMax H3 Image: large edits

MiniMax H3 Image is made for big pictures, and an edit below about 1536 × 1536 comes out smeared. So its edits start at
2.4 megapixels in any shape (1536 × 1536, or 2048 × 1152 for a wide photo); a smaller size is raised, and the run log says
so. An edit at 1536 × 1536 with 6 steps takes 3 min 28 s on a Galaxy S25 Ultra, longer with a reference. The photo and every reference are read at 1024 pixels on their short edge. **Reference size** raises
that for the references (1536 or 2048) when the model misses small detail, at the price of a slower run. It reads the prompt
as text only, so describe what is in a reference as well as numbering it ("the tabby cat from image 2"). With a reference it
may redraw the scene from a new angle; to keep the photo's exact framing, edit with the photo alone.

It is in [Image to image](image-to-image.md) too, where denoise starts at 0.65. There the photo is only the starting point,
so any size works, and the picture is re-imagined rather than edited.

## Denoise and padding

- An edit starts at **denoise 1.0**: the full schedule runs and the photo guides it as a clean
  reference. Lower values start from the photo itself and change less.
- In the crop window, zooming out stops where the photo fills the frame. Changing the width or height
  keeps your centre and zoom.
- **Allow padding** in the crop window lets the frame zoom out past the photo; the empty part
  is filled with the **Pad** choice (black, blur, or green for an outpaint LoRA) and generated.
