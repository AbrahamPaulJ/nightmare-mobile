# Download, switch and delete

Open **Models**. Along the top are chips by what a model does: **All**, **Mr.J**, **Generate**, **Edit**,
**Inpaint**, then **Video**, **Upscalers**, **Faces**, **Music** and **Tools**. Under the chips is a search box
(try `anime`, `inpaint`, `flux`), and under it a **Family** list (**Category** in Tools) with what that chip holds. Pick one and the
page shows only that; the **(i)** beside it says a family's typical size and anything to know before downloading. **Flows** has the same two.

A search in **All** is one list, the best match first: a model whose name starts with what you typed, then one with it in
the name, then its family or kind (`anime`, `video`, `music`, `upscale`). Installed ones come first in each. It finds music
models, upscalers and tools too.

The list has three parts: **Installed** (the model in use first), **Available**, and, folded
away at the bottom, **Not for this phone** (tap it to open it): models your chip or RAM cannot run, music models and upscalers included.
In **Mr.J** it also holds the ones that are not built for your chip or probably will not run on it. You can still
download one of those: the app asks first, so that several GB do not come for nothing.

To see what takes the most space, tap **In use first** beside **Installed** and pick **Largest first**.
**Installed tools**, under the models, has its own: **Recently used first** or **Largest first**.

**All** has two more. **Recommended**, after Installed, is the best model of each kind for your
phone's chip that you do not have yet: best quality, quick edits, anime, the smallest, SDXL and
video, where the chip runs them. Tap **Why is this recommended?** on a card for what it is best at
and its download size. **Music** and **3D** list the music and 3D models you do not
have yet, which are in the **Family** list too. Once downloaded they are under **Installed** with the rest.

## Reading a card

Each card shows the model's name, coloured badges (family, size, *Inpaint* for a dedicated
inpainting model, *Imported* for your own), and a status line: the chip it needs, a dot and a
word, and the size.

| status | meaning | button |
|---|---|---|
| ● **In use** · 1.21 GB | Installed and selected | **Use** (opens a flow with it) |
| ● **Installed** · 1.21 GB | Installed, not selected | **Use** |
| ● **Not installed** · 1.15 GB | Available to download | **Download** |
| ● **Incomplete** | A file is gone (deleted, or a download broke) | **Repair** (also in ⋮) |

**⋮** holds **Delete**, **Repair** and, on a DiT model, **Run on**. Some models add **Rename** (your own imports), **Speed-up** (imported
MOSS) or **Test the NPU** (chips that use the 8-bit mode).

## Download

Tap **Download**. The row shows the size, a progress bar and **Cancel**. Models are large.
Tap **Download** on another model while one is downloading and it says **Queued**: it starts by
itself when the first one ends. Tap **Queued** to take it out of the queue.
You can keep making pictures while a model, a tool or the video models download, and **Use** stays available.
Only a run that needs the thing downloading waits, and says so; so does any run while models are moving.
Use Wi-Fi. If Hugging Face is slow or blocked where you are, change the download source in
[Settings → Models](../reference/settings.md#download-source).

## Use

**Use** opens a flow with the model. A model with one flow (an upscaler, a music model, Motion transfer) opens it
at once; one with more asks which flow to open. Each generator node can also have its own model. Tap the
node and pick under **Checkpoint**.

## Run on

A Stable Diffusion model in MNN format (SD 1.5 on a phone without a Snapdragon, or your own import) has **⋮ → Run on** with **Auto**, **GPU** and **CPU**. For SD 1.5,
Auto takes the GPU on a Snapdragon and the CPU on other chips. For SDXL, Auto takes the GPU on every phone.

For the other models, **⋮ → Run on** picks where a DiT model renders: **Auto** (the app decides, and says what it picks on your
phone), **NPU**, **GPU** or **CPU**. FLUX.2, Z-Image, MOSS-Image, Krea 2 and Anima DiT also have **NPU, faster (INT8)**: on an
8 Gen 3, 8 Elite or 8 Elite Gen 5, Auto uses it for fp8, Q8_0 and Q4_0 files, and **NPU** is the slower 16-bit mode, with a slightly
different picture at the same seed. FLUX.3 Klein and Fibo 2.0 have it too: Auto uses it for FLUX.3 Klein and Fibo 2.0 Edit Turbo on an
8 Elite, elsewhere you choose it. A choice your phone cannot do is greyed out with the reason (no OpenCL
driver, a model family not tested on the GPU yet, weights that are not a GGUF, an NPU that hangs on these
models). The choice is kept per model, across app updates, and the run log says which one ran. On the
8s Gen 4 and 8s Gen 3, Auto runs FLUX.2 Klein 4B on the NPU in its 8-bit mode, imported and Mr.J's 4B models
included, or on the GPU if that mode fails its check on your phone. Klein 9B renders on the GPU when enough memory is
free as it starts. The 7 Gen 4 does the same. NitroFusion 2 renders on the GPU
on all three.

On an 8 Elite, Wan 2.2 Turbo and Fun Control have it too. It pays off for large clips: on a Galaxy S25, 25 frames of Wan 2.2
Turbo at 1280 × 704 went from 89 to 70 seconds, at 832 × 480 it was 3 to 14 % faster, and the clip differs slightly at the
same seed. **Auto** uses it for Wan 2.2 Turbo; pick **NPU** for 16-bit. For Fun Control Auto stays 16-bit.

### Decoder

Where the full decoder of a model would run on the CPU, the app uses a small, fast one: FLUX.2 Klein on the GPU, and Z-Image, Anima
and Qwen Image 2.1 Turbo on the 8s Gen 3, 8s Gen 4 and 7 Gen 4. For those models the same window has **Decoder**: **Auto** is the
small one, close to the full one, and **Full** is the model's own, much slower there. On other phones the choice is not shown, because the
full decoder already runs on the NPU.

## Delete

**⋮ → Delete** asks first, and tells you how many MB it frees and how much it would cost to
download again. Deleting the model in use selects another one. A file another model still reads (a text
encoder two imports share, say) is kept and handed to that model, and the question says so:
*2.3 GB kept: used by ...*

## Free space

Two models often use the very same text encoder, VAE or tokenizer. An import (and a Mr.J download) now
points at a copy already on the phone instead of copying it: two MOSS imports hold one 5 GB encoder, not
two. **Free space**, in **Settings → Advanced**, finds the second copies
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
