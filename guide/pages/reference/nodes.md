# Nodes and their settings

These are the nodes you can place. Every flow, ready-made or yours, is built from them.

| node | palette tab | inputs | output |
|---|---|---|---|
| [Prompt](#prompt) | Common | - | prompt |
| [Image](#image) | Common | - | image |
| [Video](#video) | Common | - | video |
| [Image generator](#image-generator) | Generate | prompt, image (+ reference, + control; an Image edit model takes up to 4 pictures) | image |
| [Inpaint generator](#inpaint-generator) | Inpaint | prompt, image, mask (+ reference, + control) | image |
| [Video generator](#video-generator) | Generate | prompt, image | video |
| [Wan video](#wan-video) | Generate | prompt, image | video, last frame |
| [Motion transfer](#motion-transfer) (Wan Fun Control) | Generate | prompt, image, control | video, last frame |
| [Video with sound](#video-with-sound) (MiniMax H3) | Generate | prompt, image, reference | video, last frame |
| [Music](../flows/music.md#the-music-nodes-settings) | Generate | prompt | video (the song) |
| [Image to 3D](../flows/image-to-3d.md) | Generate | image | object |
| [Face edit](../flows/face-edit.md) | Common | image | image |
| [Animate portrait](../flows/face-edit.md#animate-a-portrait) | Common | image, driver | video |
| [Remove background](../flows/remove-background.md) | Common | image | image |
| [Output](#output) | Common | media | - |

Every node's sheet ends with **Reset node** (all settings back to default, and any batch on
it released) and **Delete node**.
Double-tap a node's name in its sheet to rename it.

---

## Prompt

Holds the text. Both boxes are shown on the node itself; tap one to edit it.

| setting | what it does |
|---|---|
| **Prompt** | What to draw |
| **Negative** | What to keep out of the picture (ignored at CFG 1. FLUX.2, Z-Image, Qwen Image). The box is shown only where a model it feeds can read it: not for video, Music or the background remover. What you typed is kept and is back with a model that reads it |

A token count under each box tells you how much of the model's prompt limit you have used, the **Prefix** included.
While you edit a box, a row of buttons under it works on the tag your cursor is in: **↑** and
**↓** make it heavier or lighter by 0.1 (written `(tag:1.1)`; back at 1.0 the brackets go; on a `<lora:name:0.8>` tag they change its strength),
**✕** deletes it, **+** starts a new tag after it, and the two arrows at the end undo and redo.
If the prompt is in **Russian or Chinese**, a **文A** button translates it to English on the
phone; the same button undoes it. See [Settings → Prompts → Translation](settings.md#translation). While you type, **tag autocomplete** offers matching tags under the box, or above the keyboard in two columns ([Settings → Prompts → Tag autocomplete](settings.md#tag-autocomplete)).

The **picture button** on the prompt box writes a prompt from a picture. Pick one already on the
canvas (an image node's photo, or what an output node made) or **From your phone**, and what to
write:

| | writes | for | model, time |
|---|---|---|---|
| **Short** | one sentence | photo models, SDXL, FLUX.2 | Florence-2 PromptGen, about 4 s |
| **Detailed** | a paragraph. Subject, clothes, pose, light, background | the same | Florence-2 PromptGen, about 4–5 s |
| **Tags** | Danbooru tags, the character if it knows them, and a rating | Illustrious, Anima, Pony | WD tagger, about 1 s |

Tap a picture to select it (one alone is selected already), choose the **Model** and how to **Write as**, then **Describe**. It
opens on the tagger when the prompt feeds an anime checkpoint and on **Detailed** otherwise. You always see the answer first:
**Use it** puts it in place of your prompt, **Add after your prompt** keeps yours in front. Each model (548 MB and 378 MB) is offered the first time
you need it and listed in [Models → Tools](../models/manage.md). Sentences can get details wrong;
for anime, Tags is the accurate one. Nothing is filtered, and nothing leaves the phone.

On phones with 10 GB of RAM or more there is one more model, **Qwen3-VL**: sentences, tags or a layout for MOSS-Image, picked
under **Write as** (about 15 s, a layout up to a minute). In the Default view **Negative** is a heading while it holds the
model's own text: tap it to open the box. On the **Negative** box the same button lists what looks wrong in a
picture, as a negative prompt. The **sparkle** button, **Enhance the prompt**, turns your idea into a fuller prompt with the
same Qwen3-VL model: use it, add it after yours, try again, or undo it afterwards. When more than one prompt model is on the
phone, its window lets you choose.

In Image to image, Inpaint and Image edit, Enhance can also **look at the picture** you start from: the picture stands in the window
with a switch, off until you turn it on. A prompt model that reads text only says so there. What is told the model with a picture has a default of its own, apart from the one without.

**Character swap (anime)**, under **Other prompts** in the same window, writes the prompt for putting an anime character in a person's place. It is always listed in
Inpaint with an Anima model. Add a photo, mask the person, write who comes in (`make her Rem from Re Zero`), open
Enhance, tap **Other prompts**, then **Use it** on the character swap, and tap **Write**. That holds for one time; **Set as default** makes every
Enhance in Inpaint with an Anima model a swap. While the photo or the mask is missing, **Write** says which one, and nothing is written. The character's usual hair, eyes and clothes come from a list inside the app, the
place and the other people from your picture. Above the prompt you see which character was taken and who is replaced, so check both, and read
the prompt before you use it: the model can misread a person. No character found? Write the full name and the series.

With **Picture of the character** you can add a picture of who comes in. Their hair, eyes and clothes are then read from it and written
into the prompt in place of the usual look, with or without a name. The answer says which of the two it used.
Hair, eyes, marks and everyday clothes come from the picture. Anything else you want them to wear, add to the prompt yourself.

**What the model is told** is yours to change, in both windows. The **default prompt** stands there in full: type in it, and your
version is kept and used from then on. **Reset** makes the app's own prompt the default again wherever this list is used, also while the character swap was the default; what you wrote stays in the list. **Other prompts** lists them all: the app's own, which always stays, and yours, each with
**Set as default**, a pencil and a bin. **New prompt** adds one. Each way of writing has its own list: tags, sentences, a layout,
MOSS-Image, MiniMax H3, and what looks wrong for the Negative box. Florence-2 and the tagger take no instructions, so they show none.

<figure markdown>
  ![A prompt with the describe and translate buttons](../img/inspector-prompt-describe.png){ .screen }
</figure>

## Image

A photo from your gallery. The empty node offers **Choose from photos**, which opens your phone's
**photo picker** (on a phone without one, your **Gallery** app, which may ask for the Photos and
videos permission), **Choose from files**, the file browser for a picture that is not in your
gallery, and **Blank page** to draw on. It appears on the node straight away, no Run needed. Once
there is a picture, a row of square buttons sits above it: **Photos** (another picture from the
picker), **Files**, **Draw** (paint over it, see Image to image) and the red bin (clear it), then
the file's name.

<figure markdown>
  ![The Image node before a photo is chosen](../img/inspector-load-image.png){ .screen }
</figure>

## Video

A video from the gallery (or **Files**), for [Motion transfer](#motion-transfer)'s **control**:
the motion your picture copies. It shows the video's first frame; which part of the video is used,
and how it is cropped, is chosen on the Motion transfer node.

## Image generator

The node that makes the picture. Its **title follows what is wired into it**:

| wired in | title |
|---|---|
| prompt only | *Text to image* |
| prompt + image | *Image to image*, or *Image edit* on FLUX.2, Qwen Image, FLUX.3, Fibo 2.0 and MiniMax H3 Image |
| prompt + reference | *Image edit* (the same models); on SD 1.5 Swap the title stays because the reference is IP-Adapter's picture |

The palette card is **Image** with a chip per family: **SD 1.5**, **SD 1.5 Swap**, **SDXL**,
**SDXL Swap**, **Anima**, **FLUX.2**, **Z-Image**, **Qwen Image**, **Krea 2**, **Krea 2 Edit**, **Anima DiT**, **MOSS-Image**, **Ideogram 4**, **Ideogram 4.6**, **FLUX.3**, **FLUX.1**, **Fibo 2.0**, **MiniMax H3 Image**. The family decides which settings appear.

**Scheduler** (with its Schedule), **Seed** and **CFG** sit under **Scheduler, seed and CFG**, closed until you
open it; closed, it shows what they are set to (`Euler A · seed random · CFG 1.5`). The seed's padlock beside Run
still locks the seed without opening it.

Hires fix (or Enlarge ×2), Match colours, Fix faces, Fix hands and Fix strength sit under **More options** at the end of
the node's settings. It opens and closes with a tap and remembers which; closed, it lists the ones that are on.

| setting | families | what it does |
|---|---|---|
| **Checkpoint** | all | The model. Switching family rewrites the node and keeps its wires. Keeping your steps, CFG and scheduler when asked also keeps the size, pulled inside what the new model can render (SD 1.5 and SDXL take their own sizes) |
| **Steps** | all | Refinement passes. Opens on the model's own recommended value |
| **CFG** | all | How strictly the prompt is followed. FLUX.2, Z-Image and Qwen are made for **1**: above 1 the negative prompt is read, but the picture burns quickly |
| **Seed** | all | `0` = a new picture every Run. Type a seed shown on a node to get that one back |
| **Scheduler** | all | The sampling method; a distilled model usually wants its author's choice. SD 1.5 / SDXL: DPM++ 2M, 2M SDE, 3M, 3M SDE, DPM++ SDE (2x slower), Euler, Euler A, LCM, LCM Trailing (DMD2). DiT models: Euler (default), Euler A, Heun (2x slower), DPM++ 2M, DPM++ 2M SDE, ER-SDE, Res Multistep, iPNDM, LCM; MiniMax H3 Image also Euler Spectral. Anima: Euler, Euler A |
| **Hires fix** | SD 1.5, SDXL (not inpaint) | After the render, enlarge it ×2 with your first upscaler and redraw the detail with [UltraFix](results.md#ultrafix): one Run, a picture twice the size. Uses UltraFix's last Steps / Denoise steps. On the Snapdragon 8 Elite: SD 1.5 512 → 1024 about 16 s in all, SDXL 1024 → 2048 about 2½ min. Needs an upscaler: switching it on offers one to download, and so does a Run |
| **Enlarge ×2** | every Image node without Hires fix: FLUX.2, Z-Image, Qwen, Krea, Anima, the Swap models and every inpaint | After the render, enlarge it ×2 with your first upscaler, nothing redrawn. The node's own picture is the enlarged one, so wire it into an inpaint (with **Only masked**) to fix faces at the larger size. E.g. Z-Image text to image → enlarge → an inpaint over the face. Needs an upscaler: switching it on offers one to download, and so does a Run |
| **Fix faces**, **Fix hands** | every Image node but inpaint, Ideogram, FLUX.3, FLUX.1, Fibo 2.0 and MiniMax H3 Image | After the render (and Hires fix or Enlarge), each face or hand is found and redrawn zoomed in, with this node's prompt and model, then blended back (ADetailer). A face or hand that is already large in the picture (from about a third of its height) is left as it is: redrawing it would only soften it. A Swap model redraws it with its LoRAs, without its ControlNet or reference picture. Up to 4 of each, the largest first. Needs the **Face and hand detector** from Models, Tools: switching it on offers it, and so does a Run. Each patch's tone is matched to the picture along its edge, so it leaves no lighter or darker ring. Each one found adds a render: on SD 1.5 about 2 s, more on bigger models |
| **Detection settings** | with Fix faces or Fix hands on | Opens a sheet with a Faces and a Hands tab, each showing your last picture with what the detector finds: solid boxes are fixed, dashed ones skipped. **Confidence** (0.30): lower finds small or blurred faces, higher skips things that only look like one. **Padding** (0.12): how far the redraw reaches past the box. **Mask blur**: how soft the patch's edge is. **Fix strength**: how much of a face (or hand) is redrawn, set apart from the other tab; it follows the node's Fix strength until you move it. Saved with the flow |
| **Fix strength** | with Fix faces or Fix hands on | How much of each face or hand is redrawn. 0.4 keeps the pose and fixes the detail |
| **Fix seed** | with Fix faces or Fix hands on | The seed of the fix. `0` = a new face or hand every Run, and a second padlock beside the picture's seed. Lock the picture's seed, leave this one free and Run again: the picture is kept (not rendered again) and only the face is redrawn. Turning Fix faces on, or changing Fix strength, keeps the picture the same way. It cannot carry a face to another picture: the fix redraws the face that is there |
| **Variation seed**, **Variation strength** | SD 1.5, SDXL and Anima (not the DiT models yet) | A second seed mixed into the starting noise, as in the WebUI: a picture you like, nudged. Strength 0 is the seed alone; 0.05 to 0.3 keeps the picture and changes details; 1 is the variation seed alone. Under **More options** |
| **Match colours** | every Image node but MOSS, Ideogram, FLUX.3, FLUX.1, Fibo 2.0 and MiniMax H3 Image; in text to image only with a fix on | Image to image, inpaint and Fix faces / hands come back in the colours of the picture going in, so a redrawn patch has no tinted seam. Does nothing when nothing goes in and nothing is fixed |
| **Schedule** | SD 1.5, SDXL, the DiT models but Wan | How the noise steps are spaced: Normal, Karras or Exponential (not with LCM, LCM Trailing or Euler Spectral); the DiT models also have SGM Uniform, Bong Tangent, Simple, Beta, Beta57, Linear Quadratic and Radiance Shift. Normal is each model's own; on a 4- or 8-step DiT model the other two need about 12 steps |
| **Shift** | the DiT models but Wan | From 0 to 20. 0 is the model's own (Z-Image 3, NitroFusion 2 6). Higher spends more of the steps on the layout, lower on fine detail. A change reloads the model, a few seconds. Under **Scheduler, seed and CFG** |
| **Layout** | MOSS-Image | Under **More options**: draw a box for each thing in the picture and say what it is (an object, a character, or text with its exact words). The prompt stays the picture's overall description. MOSS-Image was trained on this kind of prompt, so things land where you put them, and text is spelled as written. A layout written for ComfyUI's MOSS Layout Prompt node can be pasted into the prompt instead. Also on MOSS Inpaint: the boxes sit on your photo and each one is repainted, so a box alone is a mask. Ported from LinXce's ComfyUI node |
| **Denoise** | with an image | How much of the photo is replaced. 0 keeps it, 1 replaces it. Image to image opens at 0.65, Image edit at 1.0 |
| **Resolution** | SD 1.5 | The sizes this model supports. A new size reloads the model on the next Run |
| **Aspect** | SDXL, Anima; the DiT models | SDXL and Anima: crops the fixed 1024 square to that ratio. The others: sets Width and Height to that ratio. No reload |
| **Width**, **Height** | the DiT models | 512–2048 in 64-pixel steps (MiniMax H3 Image up to 4096, within what your phone can hold). No reload |
| **LoRAs** | the DiT models (FLUX.2, Z-Image, Qwen Image, Krea 2, MOSS-Image, Anima DiT and the rest), SD 1.5 Swap, SDXL Swap | Adapters on top of the model, each with a strength. [LoRAs](../models/loras.md) |
| **ControlNet** tile | SD 1.5 Swap, SDXL Swap, Anima | On when it has a picture, off when it has none. Type (**canny**, **depth** or **openpose**; on Anima **Depth** and **Pose**: the ready poses in text to image, [the person under the mask](../flows/inpaint.md#pose-anima) in Inpaint), the picture, and strength. For openpose, **Ready poses** are eight figures to tap (text to image only); on Anima **Keep the person's body** (off at first) draws the pose with the person's own build, and on the Swap models **Pose from a photo** picks what is read: **Body** (the joints), or **Body, hands and face** (DWPose, which finds more people and joints and takes longer; about 170 MB to download, or 36 MB if Motion transfer already has it). Always an image node wired into **control**: **Use this photo** wires the node's own photo in (image to image and Inpaint), any other picture gets its own image node, and the red bin takes the picture and its wire out. The node's own photo follows its **crop window**; any other picture has its own **Crop** (drawn over the photo, shaped like the render, zoomable out past its edges) and fills the frame until you crop it. A ready pose is drawn again when the size changes. An empty picture is skipped with a warning. Canny finds the edges; openpose finds the pose in a photo (the **Pose Detector**, 19 MB) or uses a skeleton as it is; depth makes a depth map from a photo (the **Depth Estimator**, 99 MB, about 1 s) or uses a ready-made one. Each ControlNet (SD 1.5 about 370 MB, SDXL about 1.3 GB, 8 Gen 3 and newer) and each estimator is a download offered on the tile and in Models → Tools; a ControlNet not yet built for your chip says so. On an SDXL Swap conversion made without ControlNet the tile is dimmed and says why: of the defaults, **Illustrious XL Swap** has ControlNet and IP-Adapter (a copy downloaded before 1.6.122 does not. Delete it and download it again) and **Juggernaut XL Swap** has LoRA only. The tile shows what the ControlNet sees; **⬇** above that picture saves it to the gallery |
| **IP-Adapter** tile | SD 1.5 Swap (npuforge 1.0.7+ and the defaults), SDXL Swap (npuforge 1.0.12+ with IP-Adapter ticked, and the Illustrious XL Swap default) | A reference picture the render follows, on when it has one and off when it has none: an image node wired into **reference**, taken out by the red bin, with its own square **Crop** (an empty picture is skipped with a warning). **plus** carries its subject and style, **face** a face; strength 0–1.5 (0.6 to start). The encoder (1.3 GB, about 6 s a picture) and each adapter (SDXL's 425 MB) are downloads offered on the tile and in Models → Tools. The tile shows the square the encoder reads. An older Swap model says to convert it again (or, for a default, to download it again) |
| **Crop** frame | with an image | Which part of the photo is used. Tap the picture on the node to frame it |
| **Pad** | Image edit, with **Allow padding** on | What fills the frame where it runs past the photo: **Black** (the default), **Blur** or **Green** |
| **Allow padding** | the Image edit models | Lets the frame zoom out past the photo; the padding is generated |
| **Reference** region | the Image edit models, Anima DiT, SD 1.5 Swap, SDXL Swap | Which part of the reference picture is used |

The **bars icon** beside Seed, Steps, CFG, Denoise and Scheduler arms that setting for a
[batch](../flows/batch.md).

## Inpaint generator

Everything the image generator has, plus the mask. Families: **SD 1.5**, **SD 1.5 Swap** (with its LoRAs and ControlNet; a blend inpaint, so a big fill can leave a soft seam), **SDXL**, **SDXL Swap** (with its LoRAs, ControlNet and IP-Adapter; a real inpainting model when converted with *Inpaint*), **Anima**, **Z-Image**, **Qwen Image**, **Krea 2**, **Anima DiT**, **MOSS-Image** and **FLUX.1** (the area is redrawn at the Denoise strength and blended back along the mask. Best at 0.5–0.8; FLUX.1 Fill at 1.0), and **FLUX.2** and **Fibo 2.0** (the area is edited as in Image edit, at Denoise 1.0, and only the part inside the mask is pasted back into your picture).

| setting | what it does |
|---|---|
| **Mask** | The area to repaint. [Inpaint](../flows/inpaint.md#the-mask-editor) |
| **Draw** | Paint colours and rough shapes inside the mask; the repaint follows them. It draws on the image node feeding the inpaint, the same layer as that node's own Draw |
| **Only masked** | *On (default):* work on a crop around the mask. More detail where you painted |
| **Stitch to original image** | *Off (default):* the result is the frame you chose. *On:* pasted back into the whole photo |
| **Grow** | Widen or narrow a tapped or picked area |
| **Feather** | Soften the mask's edge |
| **Enable tap to select** | Tap an object in the mask editor to select it (Segment Anything, 87 MB) |
| **Enable auto mask** | Pick Clothes, Face, Hair, Shoes or Bag by name (29 MB); the flow remembers it |
| **Enable Add Objects** | Paste objects from another photo and repaint only their edges. [Add Objects](../flows/add-objects.md) |
| **Pad** | **Blur** (the default), **Black** or **Green**, for frames that run past the photo (outpainting) |
| **Inpaint fix** | Anima DiT on an 8 Gen 2 or newer, *on* by default: makes the painted part fit the rest of the picture. [Inpaint](../flows/inpaint.md#inpaint-fix-anima) |

The three *Enable* boxes remember how you last left them: a new Inpaint node starts the same way.

## Video generator

The text- and image-to-video model. Needs the video models (Models → Video).

| setting | what it does |
|---|---|
| **Seed** | `0` = a new clip every Run |
| **Upscale** | *On (default):* 2× to 1024 × 640. *Off:* 512 × 320, a little faster |
| **Crop** frame | With a photo wired in: which part is animated |

## Wan video

Wan 2.2: text or a photo to a clip of up to 5 seconds. Needs Wan 2.2 (Models → Video).

| setting | what it does |
|---|---|
| **Seed** | `0` = a new clip every Run |
| **Seconds** | 0 to 5 (a new flow opens on 5 on an 8 Elite and newer, on 1 on an 8 Gen 1 or 8+ Gen 1, on 2 between them), 24 frames a second; 0 makes one still picture (Wan 2.2 14B: 1 to 3 at 16 frames a second, 1 by default). On an 8 Gen 1 or 8+ Gen 1: 0.4, 1 or 2 |
| **LoRAs** | LoRAs made for the model on the node (Wan 2.2 Turbo 5B, or Wan 2.2 14B), chosen like on the image nodes. None on an 8 Gen 1 or 8+ Gen 1; `<lora:name>` tags in the prompt work too |
| **Width**, **Height** | Any shape in 32 px steps, up to 1280 × 704 worth of pixels (832 × 480 by default; 1280 × 704 takes about three times as long) |
| **Crop** | With a photo wired in: tap the preview, then drag the frame to choose which part becomes the first frame |
| **Model** | A dropdown: Wan 2.2 Turbo, Neodragon (the fastest), MiniMax H3 (with sound), Wan 2.2 14B in Image to video only, NSFW Wan 1.3B in Text to video only; the node becomes that model's node and back, and keeps the seed, the parts with their prompts and **Smooth motion** where the other model has them; size, length and LoRAs are each model's own. **Swap flow** on the node goes between Text to video and Image to video with the model kept ([how](../start/canvas.md#swap-flow-and-remove-input)) |
| **Smooth motion** | Off by default. Twice the frames, a new one between every two, for smoother movement. 8 Gen 3 or newer |
| **Parts** | 1 to 10: a longer clip made in parts, each starting on the last frame of the one before, joined in one file |
| **Part prompts** | With 2 parts or more: a line for each part after the first; an empty line repeats the one before |
| **Keep colours** | On by default. Holds the clip to its first frame's colours, so it does not slowly turn darker or redder. Works with 2 or more parts, and on Wan 2.2 Turbo also with one part that starts from a picture. Turn it off for a clip meant to change its light |

Its **last frame** output is the clip's final frame as a picture: wire it into another Wan video
node's **image** to continue the clip with a new prompt. That node's **video** is then the whole
film so far, both clips joined ([longer clips](../flows/video.md#longer-clips-one-film)).

## Video with sound

MiniMax H3: a prompt into a clip with its sound (speech, sound effects, music), up to 5.2 seconds (10.1 at the smallest size). Needs MiniMax H3
(Models → Video). Its prompt is written in H3's sections, who speaks, the scene and the line, the sounds, the music ([how](../flows/video.md#text-to-video-with-sound-minimax-h3)).
A picture on **image** is the clip's first frame; a picture on **reference** is a subject the clip keeps in a new scene (MiniMax H3 Reference, its own download, 1.5 to 2.5 times slower), one or the other.

| setting | what it does |
|---|---|
| **Width**, **Height** | 384 to 1344 in 32 px steps, up to 768 × 1344 worth of pixels (832 × 480 by default; 384 × 384 is the quickest) |
| **Seconds** | 0.9, 1.6, 2.3 (default), 3.0, 3.8, 4.5 or 5.2, 24 frames a second; a larger size fits fewer. Also 10.1, at 384 × 384 or smaller on an 8 Elite or newer |
| **Smooth motion** | Twice the frames, as on the Wan nodes |
| **Seed** | `0` = a new clip every Run |
| **LoRAs** | LoRAs made for MiniMax H3 |
| **Parts** | 1 to 10. Each part after the first goes on from the last moment of the one before, picture and sound, so it adds 0.2 seconds less than **Seconds** |
| **Crop**, **Model** | As on Wan video |

Powered by MiniMax H3 (MiniMax H3 Community License: not for the EU, the UK, South Korea or the US).

## Motion transfer

Wan 2.2 Fun Control: the picture wired into **image** moving like the video wired into
**control** (a [Video](#video) node). Needs Wan 2.2 Fun Control (Models → Video).

| setting | what it does |
|---|---|
| **Seed** | `0` = a new clip every Run |
| **Width**, **Height** | As on Wan video |
| **Motion mode** | Pose or As is: how the video becomes the motion. The ⓘ says which to use when ([Motion transfer](../flows/video.md#motion-transfer)) |
| **Crop** | Which part of your picture is used, as on Wan video (with **Line up my picture** on, the app crops it to match the dancer instead) |
| **Frame rate** | 24, 12 or 8: how often the video is read. Lower is faster, with bigger jumps between frames |
| **Follow the person** | The crop moves with the person on every frame (on by default) |
| **Line up my picture** | Your picture's person starts where and as large as the dancer (on by default) |
| **Keep audio** | The video's sound over the same part goes into the clip (on by default) |
| **Smooth motion** | Twice the frames, as on Wan video |
| **Video** | Tap the preview. Two handles choose the part of the video that drives the clip; its length is the clip's (up to 30 s, made in pieces past one pass). With Follow the person off, a box on that part's first frame, at the clip's shape, cuts every frame the same way |

It has no **Seconds** (the part of the video sets the length) and takes no LoRAs.

## Output

Where the result lands. It shows the picture or clip; tap it to see it full screen. On a flow that starts from a picture (image to image, an edit, a style change) a **line** with a handle compares the two: drag it to see the picture you started from. It works full screen and zoomed in too. Its finishing steps sit under **Post-processing** at the end of its settings, folded until you open it (closed, its header names the ones switched on). It remembers whether you left it open, apart from a sampler's **More options**. There are three rows, **Upscale**, **Colour correction** and **Adjust colours**, each with a switch. Press the ⓘ beside a name to read what it does.

- They work on the picture that is **there**, at once: nothing is drawn again and the seed stays as it is. The next Run uses the same settings.
- Under **Upscale** and **Adjust colours** is what they are set to (for example *Anime 4x · 4x*). Tap it for the settings: the upscaler and scale, or the four sliders. **Done** in the upscale settings is for the next Run; **Upscale now** enlarges the picture that is there.
- An upscale shows its progress. Meanwhile a tap still opens the picture full screen, and the enlarged one takes its place there. **Cancel** in place of Run stops it and puts the picture back. A Run cancelled while it enlarges keeps the picture as it was drawn.
- **‹ ›** under the picture step back and forward through the looks you tried on it. The first is always the untouched picture; on every other one the line compares it with that first picture, full screen too.

| setting | what it does |
|---|---|
| **Autosave** | *On (default):* every picture is kept in Results with the flow that made it, one item per picture: it holds the look you leave it with. The save icon keeps the look on screen as an item of its own. *Off:* the save icon keeps the picture as you see it |
| **Upscale** | Enlarge the result before keeping it. Greyed out on an output wired a video: a clip cannot be upscaled |
| **Colour correction** | Fixes a dull or tinted picture: darks darker, brights brighter, a colour cast removed, after any upscale. A warm scene stays warm |
| **Adjust colours** | **Brightness**, **Contrast**, **Saturation** and **Warmth** sliders (each -1 to 1, 0 unchanged) in its window, after Colour correction |
| **Upscaler** | In the Upscale window: which upscaler to use. Install them under Models → Upscalers |
| **Scale** | In the Upscale window: 2×, 3× or 4×. A result that would pass 4096 px gets the largest scale that fits |
| **Repaint with Klein 4B** | On an output fed by [Image to 3D](../flows/image-to-3d.md), and the only setting there: FLUX.2 Klein 4B paints the finished 3D model from several sides. Off at the start; 8 Gen 3 or newer |

To put a picture or a clip in your phone's gallery, tap the save button on it. A clip goes to `Movies/Nightmare`.
