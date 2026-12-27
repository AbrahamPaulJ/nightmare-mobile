---
title: "LoRA, ControlNet and IP-Adapter on Android"
description: "Use LoRAs, ControlNet and an IP-Adapter reference picture with SD 1.5 and SDXL on the phone, chosen for each picture."
---

# Advanced: LoRA, ControlNet and IP-Adapter

*Text to image and image to image on a **Swap** model (SD 1.5 or SDXL), with all three tools on
the generator.*

Under **Advanced** in Flows there are two cards: **Text to image** and **Image to image:
LoRA, ControlNet, IP-Adapter**. Both open with an SD 1.5 Swap model. Pick an SDXL Swap model
in Models and the flow follows it, with every tool **switched off**, so nothing changes until you turn one on. Open the generator node to find
them: **LoRA** in its settings, **ControlNet** and **IP-Adapter** as tiles beside the picture.

## ControlNet

Pick a type (**canny**, **depth** or **openpose**) in the ControlNet tile. The picture it reads
is **wired into the generator's `control` input** so you can see it on the canvas:

- In **image to image**, the photo you are re-imagining is wired in. ControlNet follows it.
- In **text to image**, a new **image** node appears, wired in; tap it (or **Choose picture**
  in the tile) and pick the control picture.

To use a **different** control picture, tap **Replace** in the tile, or change the picture on
its image node on the canvas. Replace puts the picture into the control's own image node. It
never changes a picture something else uses. Your img2img photo, or one image node you wired
into both ControlNet and IP-Adapter: then a new image node takes the new picture. **Remove**
empties the control's image node and keeps it, so the next picture goes back into it. Switch ControlNet to **none** and its wire and image node are removed
(your img2img photo always stays).

With **openpose**, the tile also has **Ready poses**: eight figures, from standing to kneeling. Tap one and it
becomes the control picture; no photo is needed.

### On Anima

Anima has the same **ControlNet** tile, with **depth** and **openpose** (no canny). Its ControlNet reads depth,
so for a pose the tile shows a plain figure in shades of grey instead of coloured lines. It is one download of
596 MB for both, by [TaihoC](https://huggingface.co/TaihoC/Anima-ControlNet-VACE-Depth), for non-commercial
use, and needs an 8 Gen 2 or newer (experimental below the 8 Elite). It goes together with a [character
picture](character.md): that character, in this pose.

## IP-Adapter

Pick **plus** (subject and style) or **face** in the IP-Adapter tile. A new **image** node is
wired into the generator's `reference` input. Choose the reference picture there or with
**Choose picture** in the tile. **none** switches it off again and removes that image node. While a
tile has no picture it shows a **+**.

You can also wire pictures in on the canvas: dragging an image into the generator's
**reference** dot switches IP-Adapter on (Plus), and into **control** switches ControlNet on
(canny, or openpose on Anima), if they were off. The generator node shows what the ControlNet sees, whether edges, a depth
map or a skeleton, next to its picture.

## Cropping a ControlNet or reference picture

When the picture is not your img2img photo, the tile has a **Crop** button. It opens the same
crop window as everywhere else: drag to move, pinch to zoom. It is shaped like the render, so change
the generator's aspect ratio and the window (and a crop you made) follows. You can zoom *out*
past the picture's edges, as in inpaint, to make its subject smaller; the empty part is sent
black. Until you crop, the whole picture is used. In **image to image** your photo is drawn
**underneath**, as it will be rendered, with the control or reference picture see-through on
top, so you can line them up. **Done** closes it. IP-Adapter reads a square, so a crop that
is not square reaches it with black bars above and below (or at the sides).

An **empty** ControlNet or IP-Adapter picture does not stop a Run: the run log warns and
renders without it. An empty image-to-image photo renders from the prompt alone (an inpaint
still needs its photo).
