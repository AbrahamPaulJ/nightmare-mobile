---
title: "Same character in new scenes, on Android"
description: "Give one picture of a character and get the same character in a new scene, made on the phone, with no LoRA to train."
---

# Character from one picture

One picture of a character in, the same character in a **new scene** out, with no LoRA to train or
find. It runs on **Anima** with **SnapRef v3**, an add-on that lets the model look at your picture
while it draws. On an 8 Elite or newer it also runs on [MOSS-Image](#on-moss-image).

With Anima it needs an **8 Gen 2 or newer**. Below the 8 Elite it is experimental: we tested it on an 8 Elite running in
the 8 Gen 3's and 8 Gen 2's modes, not yet on a phone that has one. On an 8 Elite a 512x768 picture takes about 19 seconds, roughly
7 seconds more than without the reference. It also needs more memory: with little free, the app loads the
model in parts and takes longer.

## Use it

1. In **Models**, download an **Anima DiT** model (Anima Turbo 1.1 is the one it was tested on).
2. Open **Flows**, then **Character from one picture**.
3. Pick a picture on the **image** node. One character, clearly visible, works best.
4. Describe the new scene in the prompt, and press **Run**. The first time, the app offers the SnapRef
   download (373 MB).

## What holds and what changes

- **Hair and face** hold well from picture to picture.
- **The outfit can change**, in about half of our test pictures. Write the clothes into the prompt to
  keep them.
- Each character is read from **one** picture.

## Two characters

On the Anima node, set **Characters** to **Two** and pick a second picture: one character in each.

- Say in the prompt who is there and what they do, for example `1girl, 1boy, standing side by side, market`. Leave
  out `solo`.
- The order of the pictures does not decide who stands on the left. Say it in the prompt.
- Small things can slip, such as glasses or a scarf, and outfits can mix. Describe the clothes to keep them.
- It takes longer and needs more memory than one character.
- If you downloaded SnapRef before two characters were added, the app offers the download once more the first
  time you use Two.

## Only the art style

Set **Take from the picture** to **Art style** to borrow how the picture is drawn and nothing else.

- Say in the prompt who is in the new picture and where: nobody is taken from the reference.
- One picture at a time. A picture of a **character** works best: line weight, colours, shading and proportions carry
  over. In our tests a landscape gave little, and an ink drawing gave harder shadows, not an ink drawing.
- If you downloaded SnapRef before two characters were added, the app offers the download once more the first
  time you use it.

## Reference strength

**Reference strength** says how much the picture counts. **1** is what SnapRef was trained at. Lower leaves
more to the prompt: at 0.5 mostly the hair and face stay. Higher holds closer to the picture, clothes included. A change reloads the model, a few seconds.

## On MOSS-Image

MOSS-Image draws a character from one picture too, with an add-on of its own, **SnapRef v4**. It needs an
**8 Elite or newer**.

- Open the flow, choose **MOSS-Image** as the model and pick the picture. The first time, the app offers the download
  (740 MB) and converts it once; it then takes 363 MB.
- With the small background remover installed (Models), the app cuts the character out of the picture first. Without it the
  whole picture counts, background included, and that takes more memory. A picture that is already transparent is used as it is.
- One character. **Two** and **Art style** are Anima's.
- **Reference strength** starts at 1.3. Lower leaves more to the prompt.
- Colours can drift. Name the ones that matter in the prompt.

## In your own flows

Every Anima DiT generator has a **reference** input, and so has MOSS-Image on an 8 Elite or newer. Wire a picture into it and the render uses
SnapRef; unwire it and it is the ordinary model again. On Anima, once it is wired, a **reference_2** input appears for a second
character. LoRAs work as usual. You can also wire a photo into
**image** to start from it, with the character still coming from **reference**.

## Licence

SnapRef v3 is by [0ppxnhximxr](https://huggingface.co/0ppxnhximxr/snapref-v3), under the same
**CircleStone Labs Non-Commercial License** as Anima: do not use it commercially. [SnapRef v4](https://huggingface.co/0ppxnhximxr/SnapRef-Moss-v4)
for MOSS-Image is by the same author, under Apache 2.0. The app downloads both from the author's own pages.
