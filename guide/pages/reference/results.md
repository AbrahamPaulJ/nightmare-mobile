# Results

**Results** (top of the screen) holds everything you have made, newest first. Each picture is
kept **together with the flow that made it**: prompt, model, seed, every setting, so you can
always get back to exactly how it was made.

<figure markdown>
  ![Results](../img/history.png){ .screen }
</figure>

## Browsing

- **All** / **Favourites** switch between everything and the pictures you starred. The filter
  icon narrows the list further: pictures or clips; words in the prompt or the negative, or a size (type `2048` to find every picture 2048 pixels on a side); a seed; a
  date (today, 7 days, 30 days or a range); the model, sampler, schedule and size (each with **All**
  and **None**); ranges of steps, CFG and seconds it took; and whether it was upscaled, made from
  a picture or given a reference. It says how many of how many are shown; ✕ clears it.
  While either of them hides pictures, a line says how many are shown, and **Show all** beside
  it brings every picture back.
- The **+** at the top of the Results tab imports pictures a Nightmare app saved (on this phone or
  another): each comes back with the flow that made it. Pictures without that info are skipped.
- A [batch](../flows/batch.md) is kept as one group: its pictures are shown together under one
  card.
- Tap a picture to show it large; tap the large one to see it full screen (pinch or double-tap
  to zoom, up to the full size of a large picture; a video clip zooms the same way while it plays). Full screen, swipe or tap the left
  or right edge for the previous or next picture: a tap switches at once, and both carry on past
  the end of a batch into the rest of Results. The eye in the bottom corner hides every button for
  the picture alone (tap it again to bring them back), and the arrow beside it goes back; turned sideways, the picture fills the screen.
- The arrow above the grid **folds** the large picture away so the grid fills the screen (or
  drag it up; drag down to bring it back). Folded, a tap on a picture opens it full screen.

## The picture's buttons

| button | does |
|---|---|
| 🗑 **Delete** | Removes it (asks first) |
| ★ **Favourite** | Stars it; starred pictures appear under **Favourites** |
| ⬇ **Save to gallery** | Writes a copy to your phone's gallery, with how it was made inside (see below) |
| **Share** | Shares the picture with another app, with the same info, and a thin credit strip under it (Settings, Results, Sharing: on by default, your name optional; its Info can go with it as the message text) |
| **Send to a flow** | Offers the **Chat** (the picture goes with your next message, one at a time), the image nodes of the flow you have open, the built-in flows that take a photo and run on your phone (Image to image, Inpaint, Image edit, Upscale, Image to video and others) and your saved flows, and opens the one you pick with this picture in it. A built-in flow also takes the picture's prompt, negative and LoRAs (the LoRAs only when the flow's model is the same kind as the one that made it) |
| **Upscale** | Enlarges it with an upscaler; the bigger copy is kept as a new item with the prompt, seed, model and flow of the first, and its info names the upscaler. A line at the top of Results shows it at work, with **Cancel**. The same window offers **UltraFix**: see below. To enlarge many at once: [Upscale the selection](#upscale-the-selection) |
| **Edit face** | Smile, eyes, gaze and head turn on the faces in the picture, kept as a new item ([Edit a face](../flows/face-edit.md#from-results)) |
| ⓘ **What made this** | First what went differently from what you asked, if anything did (a LoRA left out, for example), then the prompt, model, seed and settings, what was really done to the picture afterwards (upscaled, colours, face), the chip that made it, and a way to use them on the open flow; **Full log**, the report of the run that made it, to share when a result looks wrong or took too long (kept 30 days); on a DiT picture, **Diagnose**: see below |
| **Open flow** / share the flow | Reopens the flow that made it on the canvas, or shares that flow as a file. The seed that made the picture is shown there: tap its padlock to lock it, or the next Run makes a new picture |

A clip plays on its card; tap it to play it full screen, where a seek bar under it shows the time and jumps to any point (a song from the Music flow too); a button there saves the frame you are on to the gallery. A [chain of clips](../flows/video.md#longer-clips-one-film)
is kept as the whole film plus every part, each with the picture it started from, in one group.

## How it was made, inside the picture

A picture you save or share carries its prompt, negative, model, seed, steps, sampler, CFG, size,
LoRAs, the app version and, for pictures made with 1.6.500 or newer, the phone and chip that made it as an A1111 `parameters` text (CivitAI and A1111 read it), plus the
whole flow. Import the picture in Results, or open it with the **+** of the Flows tab, to get the
flow back. Settings, Results, **Saved pictures** turns it off.

## Use a picture's prompt, seed or the picture itself

In **ⓘ What made this**, the rows you can reuse are tinted: the **picture**, its **prompt**, its
**negative** and its **seed**.

1. **Long-press** one to select it, then tap any others you want.
2. Tap **Use** (it shows how many you picked).
3. For each one, pick the node of the flow that is open now that should get it. Only nodes that
   can take it are offered, each with a line of what it holds now; when only one can, it is
   already picked. **Skip** leaves one out. The picture can also go to a **New image node**.
4. With a prompt or negative among them, tick **Add to the end of the prompt** to keep what the
   node already says; otherwise it is replaced.
5. **Use.** The canvas opens with the changed nodes selected. A copied seed is **locked**, so the
   next Run reproduces it; unlock it on the bottom bar to go back to random.

## Diagnose a picture that came out wrong

On a picture from a DiT model that is still installed (FLUX.2, Z-Image, Qwen, Krea 2, Anima DiT, MOSS, Ideogram, FLUX.3, FLUX.1, Fibo 2.0, MiniMax H3 Image),
**ⓘ What made this** also offers **Diagnose**. Use it when a model makes broken pictures on your
phone (blown colours, grain, stripes) that it does not make elsewhere, or when a picture took much
longer than it should.

1. Tap **Diagnose** and choose how much to run. Each choice says how many renders it takes, and how
   long at least:
    - **Speed check**: one render, as it is, with each part of the work timed. For a picture that
      took too long.
    - **Quick check**: also a few renders with one part changed in each. For a picture that came out
      wrong.
    - **Full check**: every part, one per render. It can take much longer than the time shown,
      because some renders use only the processor.
2. Tap **Diagnose** again and keep the app open. The picture is rendered again with its own settings
   and seed. **Cancel** stops there and still opens the report of what is done.
3. Every picture lands in Results as one group, each labelled with what was changed. A report opens
   at the end: the times of the first render, and which pictures came out different from it.
4. If one looks right, send the report with its label to the developer: that names the part of the
   NPU to fix on your chip. For a speed check, send the report.

## Selecting several

Long-press a picture to start selecting, then tap more. Save, share, upscale and delete then act on
all of them. If some could not be saved, a message says how many, and why. The ✕ stops selecting.

<figure markdown>
  ![Selecting several results](../img/history-selecting-360.png){ .screen }
</figure>

## Review: keep or delete, one at a time

**Review** (▶ in the selection bar) goes through the selected pictures one at a time, full
screen: **Keep** moves on, **Delete** marks the picture and moves on, and ‹ goes back to change
your mind. Nothing is deleted until the end, where one question asks to delete the marked ones.
To clear out a whole tab, tap **All** first. When a batch of two or more pictures finishes, the
app offers to review it straight away.

## Upscale the selection

**Upscale** in the selection bar (the same arrow-up icon as on a single picture) enlarges every
selected picture one after another, so a day's keepers can run while you do something else.

1. Select the pictures, tap **Upscale**, and pick **Realistic** or **Anime** and the scale (2x to 4x)
   once, in the same window a single picture uses. The title says how many pictures it is for.
2. A line at the top of Results shows **Upscaling 3 of 12 with ...** and a **Cancel** button. The
   phone stays awake for the whole run. Each enlarged picture is kept as a new item, as a single
   upscale does; the originals stay.
3. A video clip, or a picture that would pass 4096 px on its long edge at the scale you picked, is
   skipped; a picture that fails does not stop the rest. When it ends, one message says how many
   were upscaled, how many failed and how many were skipped, and a notification tells you if the
   app is in the background (the same Run sound setting as a Run).

Every enlarged picture's **ⓘ What made this** names the **Upscaler** that made it and the scale.

## UltraFix

Upscaling makes a picture bigger, not more detailed. **UltraFix** (from Local Dream) redraws the fine
detail of an upscaled picture tile by tile while keeping its composition, and keeps the result as a
new item. Open it from the **Upscale** window on a picture whose shorter side is at least 512 px
(1024 px for an SDXL model), so upscale a render first. To do both on every Run, turn on
**Hires fix** on the Image node ([nodes](nodes.md)).

| setting | default | what it does |
|---|---|---|
| **Steps** | 10 | The schedule UltraFix runs on |
| **Denoise steps** | 4 | How many of those steps actually redraw. More changes more |
| **Use a quality prompt** | on | On redraws with "masterpiece, best quality, 4k resolution". Off uses the picture's own prompt |

It uses the model that made the picture when that is an SD 1.5 or SDXL model on your phone, otherwise the
one selected. Every tile runs every step, so larger pictures take longer. A 1024² picture took
about 11 s on a Snapdragon 8 Elite.
