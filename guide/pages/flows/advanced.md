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

ControlNet is on when it has a picture, and off when it has none. Tap the **ControlNet** line on the generator,
pick a type (**canny**, **depth** or **openpose**), then where the picture comes from:

- **Choose from photos** or **Choose from files**, for a picture of its own.
- **Use this photo**, in image to image and Inpaint: the photo you are working on. ControlNet follows its crop.
- **Ready poses**, in text to image with **openpose**: eight figures, from standing to kneeling. Tap one; no photo
  is needed.

The picture is **wired into the generator's `control` input**, so you can see it on the canvas. A picture of its own
gets its own image node.

Once there is a picture, the tile has the strength and the same buttons a photo has: **Photos** and **Files** choose
another one, and the red bin takes it out, which switches ControlNet off. A new picture never changes one that
something else uses, and the photo you are working on always stays.

### On Anima

Anima has the same **ControlNet** tile, with **Depth** and **Pose**. Depth takes a photo or a
depth map and keeps what is near and what is far. In Inpaint, Pose keeps the pose of the person under your mask
([how](inpaint.md#pose-anima)). In text to image, Pose is for the eight ready poses: its ControlNet reads depth, so
the tile shows a plain figure in shades of grey instead of coloured lines. It is one download of 568 MB for Depth and the ready poses, by
[TaihoC](https://huggingface.co/TaihoC/Anima-ControlNet-VACE-Depth), for non-commercial
use, and needs an 8 Gen 2 or newer (experimental below the 8 Elite). It goes together with a [character
picture](character.md): that character, in this pose.

On Anima (text to image) a switch under the poses, **Keep the person's body**, keeps your person's own build: the person
is drawn once without the pose, measured, and the pose is drawn with those measures. Another pose with the same prompt
and seed skips the first drawing. **What the ControlNet sees** shows the figure the model gets: with a random seed the
one of the last run, and the plain one until the person was measured (the app forgets it when it closes). If the body
cannot be measured, the plain figure is used, and a warning, the run log and Info say so. It
needs DWPose, the Auto Segmenter and Segment Anything 2.1 (about 286 MB together, less if you have some of them).

If your prompt says nothing about the direction, the app adds "facing the viewer, looking at viewer" for a ready pose. Info
shows it, and your prompt stays as you typed it.

## IP-Adapter

IP-Adapter works the same way: on when it has a picture, off when it has none. Tap the **IP-Adapter** line, pick
**plus** (subject and style) or **face**, then choose the picture from your photos or files. It gets its own image
node, wired into the generator's `reference` input. The red bin takes it out again.

You can also wire pictures in on the canvas: dragging an image into the generator's
**reference** dot switches IP-Adapter on (Plus), and into **control** switches ControlNet on
(canny, or depth on Anima), if they were off. The generator node shows what the ControlNet sees, whether edges, a depth
map or a skeleton, next to its picture.

## Cropping a ControlNet or reference picture

When the picture is not your img2img photo, the tile has a **Crop** button. It opens the same
crop window as everywhere else: drag to move, pinch to zoom. It is shaped like the render, so change
the generator's aspect ratio and the window (and a crop you made) follows. You can zoom *out*
past the picture's edges, as in inpaint, to make its subject smaller; the empty part is sent
black. Until you crop, a ControlNet picture fills the frame: its middle is used, and what does not fit is cut at the
sides or at the top and bottom. In **image to image** your photo is drawn
**underneath**, as it will be rendered, with the control picture see-through on
top, so you can line them up. **Done** closes it. IP-Adapter reads a square, so its crop window is square: until you
crop, it takes the middle of a wide picture and the top of a tall one, where the face usually is.

An **empty** ControlNet or IP-Adapter picture does not stop a Run: the run log warns and
renders without it. An empty image-to-image photo renders from the prompt alone (an inpaint
still needs its photo).
