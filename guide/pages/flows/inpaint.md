---
title: "Inpaint and outpaint on Android, offline"
description: "Remove, replace or repair one part of a photo, or extend it past its edges, on the phone itself and with no upload."
---

# Inpaint

*Paint over part of a photo and only that part is re-imagined.*

**Nodes:** Prompt and Image → Inpaint → Output.

Remove something, replace it, change clothes, fix a face, or extend the photo past its edges
(outpainting).

## Steps

1. **Flows → Inpaint: paint an area to redo.**
2. Tap the **image** node and choose the photo.
3. Tap the **Inpaint** node. Its sheet shows small pictures: **Crop**, **Mask** and **Draw**.
4. Tap **Mask** and paint over what you want redone (details below). Pull the window down to
   close it.
5. Write the prompt: describe **what should be in the painted area**, in the context of the
   whole picture. `a red leather jacket` rather than `change the jacket`.
6. Optional: tap **Draw** and paint, inside the masked area, what should be there in its colours and rough
   shape (a red blob where a red scarf should go). The repaint follows it. The drawing is on the image node, so
   it shows on that node too.
7. **Run.**

<div class="screens" markdown>
<figure markdown>
  ![The Inpaint node's sheet](../img/inspector-inpaint.png){ .screen }
  <figcaption>The sheet: Crop and Mask, with the settings below.</figcaption>
</figure>
<figure markdown>
  ![The mask editor](../img/inpaint-popup-mask.png){ .screen }
  <figcaption>The mask editor. Red is what gets repainted.</figcaption>
</figure>
</div>

## Which model to use

Any SD 1.5, SDXL or Anima model inpaints. **AbsoluteReality Inpaint** (in Models → SD 1.5) is
a dedicated inpainting model: it sees the hole and the pixels around it, so the new part fits
better, especially for large areas. Use it when you can. An SD 1.5 Swap or SDXL Swap model
converted in npuforge with **Inpaint** ticked is one too.

**FLUX.1 Fill dev** is the inpainting model of the DiT families: like AbsoluteReality Inpaint it sees the hole and the
pixels around it, so it can fill a large area (remove a person, add a window) and the new part fits. It runs at Denoise
1.0 and opens only in Inpaint. Describe what should be there (`a red wooden door`), not a change. 8 Elite or newer, 12 GB.

**Z-Image**, **Qwen Image**, **Krea 2**, **Anima DiT**, **FLUX.1 dev**, **FLUX.1 Krea dev** and **MOSS-Image** inpaint as well (Qwen Image 2.1 Turbo not on the 8s Gen 3, 8s Gen 4 and 7 Gen 4), by redrawing the area around your
mask at the **Denoise** strength and blending the result back along the mask. They do not see
the hole the way an inpainting model does, so they are best for changing what is there
(Denoise 0.5–0.8) rather than filling a large empty area.

**FLUX.2 Klein** inpaints as an edit: write the change as an instruction (`make the jacket red`), not a
description. It edits the area around your mask and only the masked part is pasted back, so everything
outside the mask stays exactly as it was. Its **Denoise** starts at 1.0, the full edit, as on Image edit; lower values make Klein start from your picture too, which tends to keep it as it is. Try it.

**Fibo 2.0 Edit** inpaints the way Bria made it to: the masked area is painted grey and Fibo fills it, then only the
masked part is pasted back. Describe what goes there (`a small red wooden shed on the lawn`); an instruction such as
`replace the tree with a shed` works too. About 70 s for a 512x512 area on an 8 Elite.

## The mask editor

| tool | does |
|---|---|
| 🖌 **Paint** | Paint the area to redo. Pinch to zoom in for precise edges |
| **Erase** | Remove paint |
| ↶ ↷ | Undo / redo a stroke |
| ◑ **Invert** | Swap what is redone and what is kept, the mask picture included: "redo everything except this" |
| 🖼 **Mask picture** | Load a black-and-white picture as the mask: white is redone, black is kept. Paint on top to add to it; tap it again to remove it |
| **Clear** | Remove all paint (and the mask picture) |
| **Size** | Brush size in pixels |

The line under the tools says how much of the picture is covered. In the Advanced view every Inpaint node also has a
**mask** input: wire any picture into it (white = redo, black = keep), for example a mask made by another node.
A picture with see-through parts, such as a Remove background result, is read by them instead: its solid part is
redone and its clear part is kept, whatever its colours. A black-and-white picture with see-through parts still reads
white = redo, black = keep, and its clear part is kept.

### Tap to select

In the **Mask** window, **Enable tap to select** is under the picture. The Inpaint flow opens with it on; the first time, download the model there (87 MB). Then choose the **Select an object** tool and tap an object: the mask follows its outline. Tap it again
to take more of it, and once more to let it go. This is Segment Anything 2.1, running on the
phone's CPU.

**Save cut-out** under the editor saves what is selected with its background removed: a PNG
with a transparent background in your gallery, cropped to the selection, for stickers or to
paste onto something else.

### Mask the subject

The mask editor has a **sparkle** button. Tap it and the app finds the photo's subject, people, animals
or things, and masks all of it, with hair and other soft edges kept soft. It works on any phone, and takes
5 to 8 seconds the first time on each photo on an 8 Elite. Download the **Background Remover (BiRefNet)** in **Models**, **Tools** first (182 MB). If you
have only [RMBG 3.0](remove-background.md#the-large-one-rmbg-30), that one is used, about 2 minutes. Tap it again to
take the mask away, or **Invert** to repaint the background instead of the subject. **Save
cut-out** saves the subject with its background removed. To do only that, use the
[Remove background](remove-background.md) flow.

### Auto mask

Switch on **Enable auto mask** (a 29 MB download) and chips appear in the mask editor:
**Clothes**, **Face**, **Hair**, **Shoes**, **Bag**. Tap one and that part of the person is
masked. The flow **remembers** the choice and masks every new photo by itself. For example a
clothes-swap flow where you only change the photo and press Run.

After a tap or a pick, **Grow** widens or narrows the selected area, and **Feather** softens its
edge.

### Inpaint fix (Anima)

With an **Anima DiT** model on an 8 Gen 2 or newer, the Inpaint node has an **Inpaint fix** switch, on by default. It uses an inpainting model
by [kohya-ss](https://huggingface.co/kohya-ss/Anima-LLLite) that makes the painted part fit the rest of the picture. It helps most at high
**Denoise**; at a lower one, switch it off to keep the pose of what was there. The node offers its download (62 MB) in the same place; without it, Inpaint works as before. It cannot be used together with the
Depth ControlNet, so it is off while Depth is picked. Anima 2.9B has neither this nor Pose. For non-commercial use.

### Pose (Anima)

With an **Anima DiT** model on an 8 Gen 2 or newer, the **ControlNet** tile of the Inpaint node offers **Pose** beside Depth: the
person under your mask becomes another character and stays in the same pose. Anima Turbo 1.1 is the model it was made with.

1. Mask the whole person, clothes and hair included, with **Paint**, **Select an object** or the **sparkle** button.
2. Open the **ControlNet** tile and pick **Pose**. The first time it offers its two downloads: **Anima Pose** (48 MB) and the pose reader.
3. Back in the mask window, a skeleton lies on the photo. That is the pose that will be kept.
4. Write who should be there: hair, clothes, the look on the face. The pose needs no words.

Picking Pose starts **Control strength** and **Denoise** at 1.0. You can change both, and your earlier values come back when you leave Pose. While it is on, the whole picture is drawn (**Only masked** does not apply) and the mask is
made a little larger all round in place of **Grow**, so nothing of the old outline is left. **Control strength** says how strictly the pose is
followed. Remove the ControlNet to change only the clothes, for example.

If no pose can be read, for example in a close-up, the picture is drawn without one and the run says so. Pose runs on the NPU only. Leave
**Inpaint fix** on with it. The pose model is by [toyxyz](https://huggingface.co/toyxyz/Anima_ControlNet-LLLite), for non-commercial use.

### Layout boxes (MOSS-Image)

With a **MOSS-Image** model, the Inpaint node has a **Layout** row: choose the photo, then open **More options** and tap **Layout**. Draw a box on your photo where
each new thing should go and say what it is (an object, a character, or text with its exact words).
Every box is repainted, so the boxes are the mask: you do not have to paint anything. Describe the
whole edited picture in the prompt. The first box adds a light **Feather**. Set **Denoise** to 1 yourself: together they give the cleanest edits. Boxes can overlap what is already there: a title box placed over a
tree comes out woven through its branches.

## Only masked, and Stitch to original image

- **Only masked** (on by default): the model works on a crop around your mask rather than the
  whole photo, so the painted area gets far more detail. Leave it on for small areas.
- **Stitch to original image** (off by default): off, the result is the frame you chose; on, the
  repainted area is pasted back into the original photo, at the photo's own size. Outpainting
  grows the picture up to 2048 pixels on its longer side (or the photo's own size, if that is
  bigger); past that, the extended picture comes back scaled down to fit.

## Outpainting: extending the photo

In the **Crop** view you can zoom *out* past the photo's edges (up to twice its area). The empty
part is generated. What fills it before generation is the **Pad** choice:

| pad | use it for |
|---|---|
| **Black** | Plain extension; the model invents everything |
| **Blur** | The photo's own edges, blurred: a smoother start for scenery |
| **Green** (`#00FF00`) | Outpaint LoRAs trained on a green screen |

<figure markdown>
  ![Framing past the photo's edge](../img/inpaint-popup-crop.png){ .screen }
</figure>

## Tips

- Paint a little **beyond** the edge of the thing you are replacing, so the model can blend it.
- If the result ignores your prompt, raise **denoise**; if it changes too much around the edge,
  lower it or tighten the mask.
- To paste in a real object from another photo instead of generating one, see
  [Add Objects](add-objects.md).
