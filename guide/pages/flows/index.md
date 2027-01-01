# Flows

A **flow** is a ready-to-run arrangement of nodes for one job. Tap ☰ at the top of the
screen, then **Flows**: **Recommended** holds the flows that ship with the app, **Saved** holds yours.
Tap a card to open it on the canvas. It replaces what is there, so save first if you want to
keep the current one.

<figure markdown>
  ![The Flows tab](../img/workflows.png){ .screen }
  <figcaption>Recommended flows, from the least demanding to the most.</figcaption>
</figure>

The list is ordered by **what the flow asks of your phone**, lightest first:

| flow | what it does | needs |
|---|---|---|
| [Text to image](text-to-image.md) | A prompt in, a picture out | any model |
| [Image to image](image-to-image.md) | A photo re-imagined at the strength you choose | most picture models (not the edit ones: FLUX.2, FLUX.3 Klein, Qwen Image, Fibo 2.0, Ideogram 4.6, Krea 2 Edit) |
| [Inpaint](inpaint.md) | Redo only the area you paint | most picture models (not Ideogram, FLUX.3 Klein or MiniMax H3 Image) |
| [Upscale a photo](upscale.md) | A picture enlarged up to 4× | an upscaler (8–64 MB) |
| [Edit a face](face-edit.md) | Smile, eyes, gaze, mouth and head turn, by sliders | the Face editor (180 MB) |
| [Animate a portrait](face-edit.md#animate-a-portrait) | A photo's face moving like the face in a video | the Face editor (180 MB) |
| **Advanced**: [Text to image / Image to image with LoRA, ControlNet, IP-Adapter](advanced.md) | The same two jobs, steered by LoRAs, a ControlNet and a reference picture | a Swap model (SD 1.5 or SDXL) |
| [Image edit](image-edit.md) | A photo changed to follow an instruction | FLUX.2 Klein, FLUX.3 Klein, Qwen Image, Fibo 2.0 Edit, Ideogram 4.6, Krea 2 Edit or MiniMax H3 Image, 8 Gen 3; Fibo 2.0 Edit, Ideogram 4.6 and Krea 2 Edit also on the 8 Gen 2, Ideogram 4.6 on the 8s chips too |
| [Remove background](remove-background.md) | A photo with a transparent background, soft edges kept | any phone (182 MB), or RMBG 3.0 on an 8 Gen 3 with 12 GB |
| [Character from one picture](character.md) | Your picture's character in a new scene, no LoRA | an Anima DiT model and SnapRef (373 MB), 8 Gen 2 or newer (experimental below the 8 Elite), or MOSS-Image and its SnapRef (740 MB), 8 Elite or newer |
| [Text to video](video.md#text-to-video) | A prompt into a clip of up to 5 seconds | Wan 2.2 Turbo, 8 Gen 2 or newer (experimental on 8 Gen 2, 7+ Gen 3, 8s Gen 3, 8s Gen 4 and 7 Gen 4; also 8 Gen 1 and 8+ Gen 1, up to 832 × 480 and 2 seconds, experimental) |
| [Image to video](video.md#image-to-video) | A photo as the first frame of a clip | Wan 2.2 Turbo, 8 Gen 2 or newer (experimental on 8 Gen 2, 7+ Gen 3, 8s Gen 3, 8s Gen 4 and 7 Gen 4; also 8 Gen 1 and 8+ Gen 1, up to 832 × 480 and 2 seconds, experimental) |
| [Text to video (14B)](video.md) | A picture from your prompt, then a clip that starts on it | Wan 2.2 14B, 8 Gen 3, 12 GB |
| [Motion transfer](video.md) | Your picture's subject moving like the person in a video | Wan 2.2 Fun Control, 8 Gen 2 or newer (experimental on 8 Gen 2, 7+ Gen 3, 8s Gen 3, 8s Gen 4 and 7 Gen 4) |
| [Music](music.md) | A song from a description and your lyrics | ACE-Step 1.5 (4.4 GB) |
| [Image to 3D](image-to-3d.md) | A 3D object from one picture, as a GLB file | TRELLIS.2, 12 GB, 8 Gen 3 or newer, 8 Gen 2 or an 8s chip (experimental on all but the 8 Elite) |
| [Reference to video](video.md#text-to-video-with-sound-minimax-h3) | Your photo's subject in a new scene, with sound | MiniMax H3 Reference, 8 Gen 3, 12 GB |

A flow your phone cannot run is **shown dimmed** and says why, including the chip it has and the
one it needs, instead of opening and failing later.

<figure markdown>
  ![A flow the phone cannot run, dimmed with the reason](../img/workflows-gated.png){ .screen }
</figure>

## The model a flow uses

A flow opens with the model you have selected in **Models** when that model fits the job, and
otherwise with an installed model that does. You can change it on the generator node itself:
tap the node, then **Checkpoint**. Each generator carries its own model, so one flow can use
two, for example generating with FLUX.2, then repainting part of the result with an inpainting
model. The app loads each model once per Run and tells you before you press Run if it will have
to switch.

## Your own flows

- **Save**: the 💾 button at the top of the canvas. The name is pre-filled.
- **Open**: Flows → **Saved**, tap the card. The pencil renames it, the bin deletes it (it asks
  first).
- **Share and import**: a flow is a small `.json` file. The **+** beside **Models** and **Flows**
  at the top of the Flows tab opens one someone sent you, or a picture Nightmare saved: it opens
  the flow that made it.
- **From a result**: every picture in [Results](../reference/results.md) remembers the flow that
  made it. Open it from there to get the exact settings back.

## Batching

Any flow can be run many times with a setting varied each time. Eight pictures with eight new seeds, or a grid of steps × CFG. See [Batching](batch.md).
