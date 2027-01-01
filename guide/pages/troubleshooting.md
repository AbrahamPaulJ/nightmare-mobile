---
title: "Fix problems with AI models on Android"
description: "A download that stops, a run that fails, an app that closes: common problems in Nightmare Mobile and what to do about each."
---

# Troubleshooting

Find your symptom below. If it is not here, or the fix does not work, please
[open an issue](https://github.com/AbrahamPaulJ/nightmare-mobile/issues) with an
**error report** attached.

## Sending an error report

A failed Run, download, import or flow shows a red message with a **share** icon at its right
end. Tap it to see the full report: the error, the app's stack trace, the backend's own log and
how it stopped, and your phone, chip, RAM and model files. **Your prompt is left out.** Read it,
then **Copy** it or **Share** it as a `.txt` file to attach to an issue.

A Run that finished without an error but looks wrong (noise, a grid, one flat colour) has the same report,
its **Full log**: tap **Log** beside Run, or the share icon next to it to send it.

A message like *"the backend stopped: killed by the system (SIGKILL)"* almost always means the
phone ran out of memory: close other apps, or pick a smaller canvas or a smaller model.

## A flow is dimmed and will not open

It needs a newer chip than your phone has; the card says which (for example *"this flow needs
v79 (Snapdragon 8 Elite+)"*). Text to video, Image to video and Motion
transfer need an 8 Gen 2 or newer (Motion transfer is experimental below the 8 Gen 3); Image edit needs an
8 Gen 3 or newer; Character from one picture needs an
8 Gen 2 or newer (experimental below the 8 Elite).
Nothing can change this. The models are built for that generation of NPU.

One exception: on an 8 Gen 1 or 8+ Gen 1, Text to video and Image to video open while
[NPU for Anima, MOSS and Wan](reference/settings.md#npu-for-anima-moss-and-wan-hexanima-kernels) is on in
Settings.

## A model says "this device cannot run it"

Same reason: the model family needs a newer chip. See the table on the
[home page](index.md#what-your-phone-needs).

## A download is slow, stuck or fails

- Check you are on Wi-Fi and have enough free storage (the row shows the size).
- If Hugging Face is slow or blocked where you are, switch
  [Settings → Models → Download source](reference/settings.md#download-source) to
  **hf-mirror.com**. That covers the DiT engine too: if its download says it cannot reach
  github.com, choose the mirror and tap Download again.
- An interrupted download resumes. A model left **incomplete** shows **Repair**, which
  fetches only the missing file. An import does too when a text encoder, VAE or tokenizer it
  shared with another model is gone.

## Run does nothing, or says there is no model

- Check the generator node has a **Checkpoint** chosen, and that the model is installed
  (**Models**). A flow opened with a model you have since deleted needs a new one picked.
- The first Run after choosing a model loads it; the line beside Run says so.
- The DiT models (FLUX.2, Z-Image, Qwen Image, Anima DiT and the others) share a 23 MB engine that comes with the first one you download. After an app update a new one may still be downloading when you tap Run: a window shows its progress.

## The app closes (or restarts) during a render

Android closed it to free memory. In order:

1. Close other apps and try again.
2. Try a smaller size.
3. For SDXL and Anima, make sure **low RAM mode** is on in
   [Settings → Performance → Memory](reference/settings.md#memory).
4. For a **FLUX.2 edit with a reference picture**, use 512 × 512.
5. On Samsung phones, allow the app to run in the background
   ([Settings → Performance](reference/settings.md#keep-rendering-in-the-background)).

More in [Memory and speed](reference/memory.md).

## A render stops when I switch apps

Allow background running:
[Settings → Performance → Keep rendering in the background](reference/settings.md#keep-rendering-in-the-background).
A render you leave running finishes; a model you are not using is let go a minute after you
leave, which is normal ([why](reference/memory.md#when-you-leave-the-app)). Swiping the app
away from recent apps closes it, and stops a render.

## RAM stays in use after I close the app

Update to 1.6.053 or newer. Before it, swiping the app away kept the model loaded until a
timer that never fired, and only force stop freed it. Now a closed app lets the model go at
once ([when models are let go](reference/memory.md#when-you-leave-the-app)).

## The first Run after coming back is slower

That is the model loading again after it was let go to give your phone its memory back. It
takes a few seconds, once.

## A node is red

The node failed; the reason is written underneath it. Everything after it is blocked. Common
ones:

- no photo chosen on an Image node that a generator needs;
- an Inpaint node with nothing painted in its mask;
- the backend stopping mid-render. Usually memory, see above.

## Image to image or an edit changes too much, or too little

Change **Denoise**: lower keeps more of the photo, higher changes more. Image to image opens at
0.65; an edit at 1.0. For inpainting, also check the mask covers what you want changed and a
little beyond it.

## The picture ignores part of my prompt

- SD 1.5 and SDXL read a limited number of tokens (about 75 for most models); the counter
  under the prompt box shows how much you have used. Put the important words first.
- Anima counts up to 512 tokens. Past that the counter turns red: the words are still read, but
  Anima was trained on prompts no longer than that. Start an Anima prompt with a rating tag
  (`safe`, `sensitive`, `nsfw` or `explicit`); without one the model picks its own.
- FLUX.2, Z-Image and Qwen Image read full sentences, and **ignore the negative prompt** at
  CFG 1. Say what you want instead of what you do not.
- A Russian or Chinese prompt should be translated first (the **文A** button) for SD 1.5 and
  SDXL.

## Video flows say the models are missing

Install one under **Models → Video**. They are separate from picture models: Wan 2.2 Turbo is 6.25 GB, Neodragon 8.6 GB,
MiniMax H3 17.5 GB and Wan 2.2 14B about 19.4 GB.

## Reporting a problem

Include: your phone model, the app version (under the name in the side menu), what you did, and the
**Full log** (the share icon beside **Log**, left of Run, or tap **Log**, then Copy). A screenshot of the canvas helps too.
