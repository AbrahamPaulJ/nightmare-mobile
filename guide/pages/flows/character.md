# Character from one picture

One picture of a character in, the same character in a **new scene** out, with no LoRA to train or
find. It runs on **Anima** with **SnapRef v3**, an add-on that lets the model look at your picture
while it draws.

It needs an **8 Elite or newer**. On an 8 Elite a 512x768 picture takes about 19 seconds, roughly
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
- Only **one** reference picture is read.

## In your own flows

Every Anima DiT generator has a **reference** input. Wire a picture into it and the render uses
SnapRef; unwire it and it is ordinary Anima again. LoRAs work as usual. You can also wire a photo into
**image** to start from it, with the character still coming from **reference**.

## Licence

SnapRef v3 is by [0ppxnhximxr](https://huggingface.co/0ppxnhximxr/snapref-v3), under the same
**CircleStone Labs Non-Commercial License** as Anima: do not use it commercially. The app downloads it
from the author's own page.
