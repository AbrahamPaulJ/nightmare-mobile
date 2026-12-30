---
title: "Make your first AI picture on Android"
description: "Download one model of about 1 GB, open a ready flow, press Run: your first AI picture made on the phone itself, step by step."
---

# Your first picture

This walkthrough uses the small, fast model the app offers first. On most phones that is
**AbsoluteReality**, a realistic SD 1.5 model of about 1 GB. Use Wi-Fi.

## 1. Answer the first questions

1. The app asks **How do you want to work?** Choose **Default (simple)**. You can change it later
   with the view button at the top.
2. It asks **Which model do you want to start with?** Choose **Fastest**. Each card says how
   much it downloads.

**Text to image** opens on that model by itself, with a download window on top.

!!! info "No question about a model?"
    On a few phones the app does not ask it. Download one yourself: see
    [Another model later](#another-model-later). Without a Snapdragon chip it offers one model, **AbsoluteReality** (about 1.2 GB),
    and a picture takes longer than on an NPU.

## 2. Download the model

Tap **Download**. Android may ask whether the app can send notifications: with a yes, the download shows
there too, and it runs either way. A bar shows how far it has got. **Hide** closes the window while the download
goes on; **Cancel download** stops it, and it goes on from there the next time.

When it is done, the window says that the model is ready. Tap **Run** for a first picture with
the prompt that is already there, or close the window and write your own first.

## 3. Write what you want

The **Default** view shows every step one under another. The first one, the prompt, has two boxes:

- **Prompt**: what to draw. For SD 1.5 models, short comma-separated phrases work best:
  `a red fox in snow, morning light, detailed fur`.
- **Negative**: what to keep out: `blurry, low quality, watermark`.

The boxes already hold a starting prompt suited to the model. Replace it with your own.

In the **Advanced** view the same steps are boxes joined by wires: tap the **prompt** node to open its two boxes.

## 4. Run

Tap **Run**. A log above the button shows what is happening: the node running, a percentage,
and each finished node's time. On a recent phone an SD 1.5 picture takes a few seconds; the
very first Run also loads the model, which adds a few more.

The picture appears **in the output**, the last step. Tap it to see it full screen: pinch or double-tap
to zoom, and use the buttons to save it to the gallery, share it, or keep it in favourites.

## 5. Make another

Every Run makes a **new** picture, because the seed is random (the chip beside Run says
`seed: random`). If you like one and want to keep working on *that* picture, changing the
prompt a little, for example, tap the **padlock** on that chip. The seed of the last picture is
locked and every Run starts from it until you unlock it.

!!! success "Every picture is kept"
    Each result is saved in **Results** together with the flow that made it, so you can always
    go back and reopen the exact settings. See [Results](../reference/results.md).

## Another model later

1. Tap the model's name at the top of the screen (or ☰, then **Models**).
2. Find a model, for example one in **All** under **Recommended**, and tap **Download**.
3. When it finishes, tap **Use** and choose **Text to image**. The flow opens with that model.

<figure markdown>
  ![The Models tab with SD 1.5 selected](../img/models-installed.png){ .screen }
  <figcaption>Each row shows the model's size, the size it draws at, and the build your chip gets.</figcaption>
</figure>

To open the flow another time, tap ☰, then **Flows**, then **Text to image**. A panel closes when
you pull it down from its top, and so does **Back**.

## Where next

- Try a different model. Each family has its own style. [Models](../models/index.md).
- Start from a photo instead: [Image to image](../flows/image-to-image.md).
- Learn the canvas properly: [The canvas](canvas.md).
