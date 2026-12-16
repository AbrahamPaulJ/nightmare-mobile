# Download, switch and delete

Open **Models**. Along the top are chips by what a model does: **All**, **Generate**, **Edit**,
**Inpaint**, then **Video**, **Upscalers**, **Faces** and **Tools**, with a search box under them
(try `anime`, `inpaint`, `flux`) and a **Family** menu that opens one family's own page, with
its typical size and anything to know before downloading.

The list has three parts: **Installed** (the model in use first), **Available**, and, folded
away at the bottom, **Not for this phone**: models your chip or RAM cannot run.

## Reading a card

Each card shows the model's name, coloured badges (family, size, *Inpaint* for a dedicated
inpainting model, *Imported* for your own), and a status line: the chip it needs, a dot and a
word, and the size.

| status | meaning | button |
|---|---|---|
| ● **In use** · 1.21 GB | Installed and selected | **Use** (opens a flow with it) |
| ● **Installed** · 1.21 GB | Installed, not selected | **Use** |
| ● **Not installed** · 1.15 GB | Available to download | **Download** |
| ● **Incomplete** | A file is gone (deleted, or a download broke) | **Repair** (in ⋮) |

**⋮** holds **Delete**, **Repair** and, on a DiT model, **Run on**.

## Download

Tap **Download**. The row shows the size, a progress bar and **Cancel**. Models are large.
Tap **Download** on another model while one is downloading and it says **Queued**: it starts by
itself when the first one ends. Tap **Queued** to take it out of the queue.
You can keep making pictures while a model, a tool or the video models download, and **Use** stays available.
Only a run that needs the thing downloading waits, and says so; so does any run while models are moving.
Use Wi-Fi. If Hugging Face is slow or blocked where you are, change the download source in
[Settings → Models](../reference/settings.md#download-source).

## Use

**Use** asks what to do with the model: pick one of the flows it can run to open that flow with
it, or **Keep the flow on the canvas** to leave your flow as it is and just switch its generator
nodes to this model (keeping every wire and your settings). Each generator node can also have its own model. Tap the
node and pick under **Checkpoint**.

## Run on

**⋮ → Run on** picks where a DiT model renders: **Auto** (the app decides, and says what it picks on your
phone), **NPU**, **GPU** or **CPU**. A choice your phone cannot do is greyed out with the reason (no OpenCL
driver, a model family not tested on the GPU yet, weights that are not a GGUF, an NPU that hangs on these
models). The choice is kept per model, across app updates, and the run log says which one ran. On the
8s Gen 4 and 8s Gen 3, whose NPU runs these models without its 16-bit matrix unit, Auto renders FLUX.2 Klein on the
GPU, imported and Mr.J's Klein models included, when enough memory is free as it starts.

## Delete

**⋮ → Delete** asks first, and tells you how many MB it frees and how much it would cost to
download again. Deleting the model in use selects another one. A file another model still reads (a text
encoder two imports share, say) is kept and handed to that model, and the question says so:
*2.3 GB kept: used by ...*

## Free space

Two models often use the very same text encoder, VAE or tokenizer. An import (and a Mr.J download) now
points at a copy already on the phone instead of copying it: two MOSS imports hold one 5 GB encoder, not
two. **Free space**, under Installed on the **All** list (and in Settings, Advanced), finds the second copies
already there, by their content, lists each file and what it frees, and replaces them after asking. Every
model keeps working and renders the same picture. A shared file still loads into memory once per model
that uses it.

## Repair

A model with a missing file says which one, and **Repair** downloads just that file, not the
whole model.

<figure markdown>
  ![A model with a missing file, offering Repair](../img/models-repair.png){ .screen }
</figure>

## Where models are kept

By default, in the app's private storage. Nothing else can see them, and **uninstalling the app
deletes them**. Settings can move them to `Download/Nightmare`, where file managers can reach
them and they survive an uninstall; loading speed is the same. See
[Settings → Models folder](../reference/settings.md#models-folder).
