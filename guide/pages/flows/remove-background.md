# Remove background

A photo in, the same photo out with its background made **transparent**, saved as a PNG. Hair, fur
and other soft edges stay soft rather than cut out with scissors.

It runs **BiRefNet**, a small background remover that works on **any phone**. On an 8 Elite a photo took
5 to 8 seconds.

## Use it

1. Open **Flows**, then **Remove background**.
2. Pick a photo on the **image** node and press **Run**. The first time, the app offers the
   **Background Remover (BiRefNet)**, a 182 MB download. It is also in **Models**, **Tools**.

The result is the whole photo at its own size, with the background see-through. Save it from the
output or from **Results**; it stays a PNG, so the transparency is kept.

Something in front of the subject, such as a branch, is kept with it.

## The large one: RMBG 3.0

**RMBG 3.0** is Bria's background remover built on Fibo 2.0 Edit Turbo. It needs an **8 Gen 3 or newer
with 12 GB of RAM**, and takes about 2 minutes on an 8 Elite. In **Models** it is a 4.9 GB download, and borrows Fibo 2.0
Edit Turbo's text encoder and VAE when that is installed (otherwise those come with it).

Press **Use** on it to open this flow with it. If it is the only one of the two you have downloaded, **Flows** opens
it too. There is no prompt: it was trained on one fixed instruction, and the flow always sends that one.

## Only part of the background, or a mask to repaint

In the [Inpaint](inpaint.md#mask-the-subject) mask editor, the **sparkle** button masks the subject
the same way, so you can repaint the subject or (with **Invert**) the background, or save the
cut-out.
