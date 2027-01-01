# The canvas

The canvas is the main screen: the flow you are working on, drawn as nodes and wires, with the
controls around it.

<figure markdown>
  ![The canvas with a flow on it](../img/screen-top-bar.png){ .screen }
  <figcaption>Top bar, the flow, and the bottom bar.</figcaption>
</figure>

## The top bar

| control | what it does |
|---|---|
| ☰ (menu) | Opens the sidebar. See below. Under it stand the app's version and your phone's NPU, for example v79 |
| **View button** (e.g. **Default ⇄**) | The view you are in. Tap **⇄** for the next view (Chat, Default, Advanced, round again), or tap the name to pick one from a list. Hold the name to read what the view you are in is for. See below |
| The model's name, with **⇄** | The model the flow renders with. Tap anywhere on it to open Models and take another |
| 💾 (save) | Save this flow under a name. It is pre-filled with the flow it came from. |
| 🖼 (results) | Opens [Results](../reference/results.md), every picture you kept, the same as Results in the sidebar |

### Three views

- **Default**: every step one under another: the prompt, the generate step and the output. The
  easy way in. Turn off **Default view top to bottom** in Settings to swipe between them instead.
- **Advanced**: the whole flow as connected boxes, for building your own.
- **Chat**: ask for pictures in words; an AI model, with your own key or on the phone, builds and runs
  the flow. [Chat](../reference/agent.md) Not using it? **Hide chat view** in Settings.

Default and Advanced show the same flow, with the same bar at the bottom (seed, Run, what is going on, and errors).
The Chat works on a flow of its own, so nothing it does changes yours. The first time you open the app
it asks which one to start on; change it in **Settings → Appearance → Views**. A new install then
asks which model to start with, the fastest or the highest quality, where your phone runs both.

<figure markdown>
  ![The Default view](../img/screen-nodes.png){ .screen }
</figure>

The bar at the bottom is one row: what the bar shows, the seed with its padlock, where the model runs, and Run. On a narrow screen or with large
text, what does not fit stands on a line above. With the seed locked and
nothing else changed Run would only make the same result again: it says so, and the padlock blinks.

- **The sliders at its left end** (Choose what this bar shows) open **Bottom bar**, a small window with three switches: **Free RAM**, **Battery temperature** and **Chip temperatures**. All are off at
  first. What you switch on stands in a line above the row. The chip's temperatures are there only where the phone tells them, and are the same
  switch as in Settings.

- **NPU INT8**, **NPU**, **GPU** or **CPU** is where this flow's model runs. Tap it to change that (**Run on**, the same
  choice as in the model's ⋮ menu). Only the models that have the choice show it: FLUX, Z-Image, MOSS-Image, Krea 2,
Anima DiT and the other DiT picture models, and on an 8 Elite Wan 2.2 Turbo and Motion transfer.

### Zoom in the Default view

The Default view starts at 88% of the normal size, in one column. To change it, open **Settings → Appearance**
and, under **Views**, tap **Open** beside **Adjust the Default view zoom**. Your flow shows, darkened: pinch, or tap **Smaller** and **Larger**, then
**Done**, which brings you back to Settings. The app remembers the size.

- The first steps make everything a little smaller or larger, in one column.
- After them come **Two columns**, down to half size. The output is across the full width below, with its picture beside its
  settings, and an empty frame stands there before the first Run. This is for a phone held upright, with **Default view top
  to bottom** on.
- Everything works where it stands, at every size. While you type, the page keeps its size and only scrolls until your line is above the keyboard; for a
  long prompt, the **Edit in full screen** button on its box gives it the whole screen.

With the phone on its side, the result always stands beside the other steps.

## The sidebar

The ☰ at the top left opens it. On the main screen and at the top of Models, Flows, Results
and Settings. Close it with ✕, a tap beside it, a swipe left or Back.

**Models**, **Flows**, **Results** and **Settings** open as sheets over the flow, each with its
name at the top and ✕ to close (or pull the sheet's top bar down, or tap above it). Picking
another one from the sidebar replaces the sheet.

| part | what it shows |
|---|---|
| **Models** | Download, switch and delete models. [Models](../models/index.md) |
| **Flows** | Ready-made flows (**Recommended**) and your own (**Saved**). [Flows](../flows/index.md) |
| **Results** | Every picture and clip you have made, with the flow that made it. [Results](../reference/results.md) |
| **Current flow** | The flow's name, **Unsaved** when it has changes that are not saved, **Save flow**, and the chat icon, which gives the Chat a copy of it. Opening another model keeps them: each model's flow brings your last changes back the next time you open it (Settings → Appearance → Views, **Keep the edits of each flow**, turns this off). A saved flow opened from Flows is always the version you saved |
| **Model** | The model this flow uses and its state. **Idle**, **Loading** or **Loaded**: and the free memory |
| **Settings** | [Settings](../reference/settings.md) |
| **Device** | Your chip, the free memory and storage, and what runs on this phone. [Install](install.md#check-what-your-phone-can-run) |
| **Support** | **Buy me a coffee**: why donations help, the Buy Me a Coffee and Afdian (爱发电) links, and the author's other two apps (npuforge and FaceFusion Mobile) |

<figure markdown>
  ![The sidebar](../img/sidebar.png){ .screen }
</figure>

## Nodes and wires

A **node** is one step. Its title bar says what it is; its body shows its picture, prompt or a
short summary. Dots on the left edge are **inputs**, dots on the right are **outputs**, and a
**wire** carries a result from an output to an input. The dot colour tells you what kind of
thing travels on it (a prompt, a picture, a video).

These are the main kinds of node. See [Nodes and their settings](../reference/nodes.md):

- **Prompt**: the text.
- **Image**: a photo from your gallery. Pick several at once: the first goes on this node, the
  rest into the generator's free reference slots, then onto new Image nodes below it. **Share**
  in your phone's gallery sends pictures to Nightmare, which offers the flow you have open.
- **Image** / **Inpaint** generators: the model that makes the picture. Its title follows what
  is wired into it: *Text to image*, *Image to image*, *Image edit* or *Inpaint*.
- **Video**: the video generator.
- **Output**: where the result lands, is kept and (optionally) enlarged.
- **Music**, **Face edit**, **Animate portrait** and a **Video** you load: for the flows of those names and Motion transfer.

## Gestures

| gesture | does |
|---|---|
| Tap a node | Opens its settings in a sheet |
| Drag a node | Moves it |
| Drag the bottom-right corner of a node | Resizes it (a bigger node shows more of its prompt) |
| Drag empty space | Pans the canvas |
| Pinch | Zooms |
| Drag from an output dot to an input dot | Connects them with a wire |
| Tap a wire, then tap the bin at its middle | Deletes the wire (a double tap on the middle of a wire does both) |
| Long-press a node | Starts **multi-select**: tap more nodes, then duplicate or delete them together |
| Tap a picture on a node | Shows it full screen |

The two padlocks at the bottom right lock the **zoom** (magnifier) and the **panning**
(four-way arrow) separately, so a pinch or a stray drag cannot move the view while you work.
The number beside them is the zoom level; you can zoom out to 0.15x to see a big flow whole.

!!! tip "What does this icon do?"
    Press and hold any icon and it tells you. A normal tap just presses it.

!!! tip "A wire that would make a loop is refused"
    While you drag a wire, it turns red if connecting it would be refused (for example a wire
    that would make the flow run in a circle). The reason stays in the bar at the bottom.

## The node sheet

Tapping a node opens its **sheet**: every setting that node has, explained under each control.
Along the top of the sheet is every node in the flow, in the order they run; tap one, or swipe
sideways, to move to the next without closing. Pull the sheet down to close it.

At the bottom of each sheet, **Reset node** puts every setting back to its default and
**Delete node** removes it (it asks first, and names what it would remove).

## Adding nodes

**+ Node** opens the palette in three tabs:

- **Common**: Image, Video (a clip you load), Prompt, Output, Remove background, Face edit and Animate portrait.
- **Generate**: the **Image** generator (with a chip per model family), one card for each video model (Wan 2.2 Turbo,
  Wan 2.2 14B, Wan 2.2 Fun Control, MiniMax H3, Neodragon) and **Music**.
- **Inpaint**: the Inpaint generator, per family.

The new node appears in the middle of the screen. Wire it in, set it up, and Run.

<div class="screens" markdown>
<figure markdown>
  ![Add a node: Common tab](../img/palette-common.png){ .screen }
</figure>
<figure markdown>
  ![Add a node: Generate tab with family chips](../img/palette-generate.png){ .screen }
</figure>
</div>

## Running

**Run** runs the whole flow. Nodes whose settings and inputs have not changed since the last
Run are **not** run again. Change the prompt, and only the generator and what follows it runs.

While it runs, the **Default view** turns to the output page, where the picture's frame, shaped
like what it is making, carries the log along its bottom edge: the node running now and its
progress as a percentage, then the latest lines. The other steps are above it (or a swipe away, with **Default view top to bottom** off). When it
is done the picture takes the frame's place.

In every view the bar at the bottom says what is going on, in the seed's place: the step, its progress and about how
long is left, then **Done** with the time it took, or what went wrong. The seed comes back when you change something in the flow, or tap
**Done**.

When a run is over, **Log** opens the **full log**, and the share icon beside it shares it at once. While a run goes, tap the line that says what is going on. The log holds the app build, the phone, what each model ran on, and the engine's own lines,
with your prompts, lyrics and scores removed. Send it with a bug report. The log of every kept picture is also in its **Info** in Results.

To **stop** a render, tap **Cancel** on the Run button. After a minute it asks first, so a stray tap cannot throw the work away: what is being made at that moment is lost. When no seed in the flow is random, the next Run carries on from the nodes that had finished.

If a node fails, it turns red and says why underneath itself, and everything after it is shown
as blocked.

<figure markdown>
  ![A failed run: the failing node shows its reason](../img/screen-run-error.png){ .screen }
</figure>

## The seed chip

`seed: random` means every Run makes a new picture. Tap the **padlock** to lock the seed of
the last picture: from then on every Run starts from that same noise, so you can change the
prompt or a setting and see only the effect of that change. Locked, the chip shows the number
in violet with a closed padlock. Tap again to unlock.

A flow with two or more Image nodes (generate, then inpaint) shows one chip, e.g.
`seeds: 1 locked · 1 random`. Tap it for a list with each node's seed and its own padlock.

## Swap flow and Remove input

On a flow with one Image node, its page has **Swap flow**, the two-arrow icon at the end of its name, in the Default and the Advanced view: open another flow for the same
model (text to image, image to image, inpaint, ...). The prompt, seed and variation seed, steps, CFG, sampler,
size, LoRAs, Fix faces, Fix hands and the picture come with you, the picture only into a flow that takes one; ControlNet, IP-Adapter and a character come where
the new flow has them. When something would stay behind, such as a mask, the picture, or nodes of your own, it asks first and names it: there is no undo. Save the flow
first to keep them.

In the Default view, on the picture's page, the **✕** at the end of its name (**Remove input**) takes the flow back to
text to image, keeping the prompt and settings. It asks first.

The video node of **Text to video** and **Image to video** has the same two: Swap flow goes between the two flows and
keeps the video model you chose (MiniMax H3, Wan 2.2 Turbo, Neodragon), its size, length, seed and your prompt; the
picture's ✕ goes back to Text to video. A prompt you have not changed becomes the other flow's opening prompt. Wan
2.2 14B only animates a picture and NSFW Wan 1.3B takes none, so those two have no swap.

## Saving your work

The canvas saves itself as you go. Close the app and it reopens where you left it, zoom and
position included. To keep a flow for later, tap 💾 and name it; it then appears under
**Flows → Saved**. Flows can also be shared as a `.json` file and imported with
the **+** at the top of the Flows tab (a picture Nightmare saved works too: it carries its flow).
