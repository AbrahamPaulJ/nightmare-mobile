---
title: "Local API: your phone as an image server"
description: "Let other devices on your network make pictures on your phone. With an AUTOMATIC1111-style txt2img endpoint. Off by default."
---

# Local API

Another device on your Wi-Fi or tailnet (a script, a desktop app, an AI agent) can run your
flows on the phone through a small HTTP API. It is **off by default**.

## Turning it on

**Settings → Advanced → API → Listen on the local network.** The app shows the address to use
(`http://<phone>:8820`) and a **token**. While it listens, a notification says so; its **Stop**
turns the API off. **New token** cuts off every client that had the old one.

Only addresses on your own network are answered: home and office ranges, and Tailscale's
`100.64.x.x`–`100.127.x.x`. A connection that arrives over mobile data is refused; one
through a VPN such as Tailscale works on any network. Every call except `/info` needs the token:

```
Authorization: Bearer <token>
```

**From a web page.** A browser refuses to read another site's answers unless the server allows it.
Turn on **Allow browser pages** under the API switch: every answer then carries the CORS headers
(`Access-Control-Allow-Origin: *`), and a browser's `OPTIONS` preflight is answered without the token.
Every real call still needs it. `EventSource` cannot send headers, so give it `?token=<token>`.

**On Android 17 and newer** the phone asks to let Nightmare reach nearby devices when you turn the API
on. Allow it, or devices on your Wi-Fi get no answer: their calls time out. If you refused, the API
section shows **Allow access**. Tailscale and apps on the phone itself work without it.

## Calls

| call | what it does |
|---|---|
| `GET /info` | the app, its version, whether it is rendering |
| `GET /models` | installed checkpoints and video models: id, family, native size, steps / CFG / scheduler |
| `GET /flows` | the recipes (`txt2img`, `img2img`, `inpaint`, `swap_t2i`, …), your saved flows (`saved:<name>`) and `current`, which is what is on the canvas |
| `GET /flows/<id>` | a flow's nodes with every setting each one takes |
| `POST /run` | runs a flow as described below |
| `GET /results/<run>/<file>` | a result picture (PNG) or clip (MP4) |
| `POST /cancel` | stops the API's render |
| `POST /describe` | asks the phone's vision model about a picture ([below](#asking-about-a-picture)); `POST /vlm` is the same call |

## Apps that speak Automatic1111's API

Apps made for the Stable Diffusion WebUI (Automatic1111), such as Layla, can use the phone as their image
server. Give them `http://<phone>:8820` as the WebUI address and the token as the password (any user
name; it goes as HTTP Basic). An app with no password field takes `http://<phone>:8820/t/<token>` as the address.

| call | what it does |
|---|---|
| `POST /sdapi/v1/txt2img` | text to image: `prompt`, `negative_prompt`, `steps`, `cfg_scale`, `width`, `height`, `seed`, `sampler_name`, `batch_size` (up to 4 pictures). Answers `{"images": [<base64 PNG>], "parameters", "info"}` |
| `GET /sdapi/v1/sd-models` | your installed image models |
| `GET`, `POST /sdapi/v1/options` | `sd_model_checkpoint`: the model the next picture uses (the app's selected one until set) |
| `GET /sdapi/v1/samplers` | the sampler names |
| `GET /sdapi/v1/schedulers` | the schedule names (Karras, Simple, Beta, ...) that `txt2img` takes as `scheduler`, beside `sampler_name` |
| `GET /sdapi/v1/progress` | how far the current picture is |
| `POST /sdapi/v1/interrupt` | stops the current picture and the rest of its batch; `txt2img` then answers with the pictures already made |

The app's own defaults are not errors here: a sampler the model does not have, or not with
that schedule, keeps the model's own, and a size becomes the nearest one the model renders (SDXL and Anima: the
nearest shape). `info` says what ran.

## Running a flow

```sh
curl -H "Authorization: Bearer $TOKEN" -X POST http://192.168.0.4:8820/run -d '{
  "flow": "txt2img",
  "model": "absolutereality",
  "prompt": "a lighthouse on a cliff at sunset",
  "seed": 42, "steps": 20
}'
```

The answer lists the results: `{"run": "…", "results": [{"url": "/results/…/output.png", …}]}`.
Add `"stream": true` to follow the render as server-sent events: each node, the step count and
the run log's lines, ending in a `done` (or `error`) event with the same answer.

What you can set:

- **`flow`**: a recipe id, `saved:<name>` or `current`; or **`graph`**, a whole flow as the `.json` the app
  shares (Flows → Saved → share).
- **`model`**: every generate node switches to it, with its steps, CFG and scheduler.
- **`prompt`**, **`negative`**: every prompt node. Without `negative`, one of the app's own flows with a `model` uses that model's own.
- **`seed`**, **`subseed`**, **`subseed_strength`**, **`steps`**, **`cfg`**, **`denoise`**, **`scheduler`**, **`width`**, **`height`**, **`aspect`**, **`loras`**: every image or inpaint node that has the setting, or the video node in a flow that has no such node (Neodragon has one fixed size, so no `width` or `height`). On the DiT models `aspect` sets the width and height; on SD 1.5 and the other video models send those two yourself. For a music node use `params`, as in `{"music": {"seed": "42"}}` (`GET /flows/<id>` gives the node's name).
- **`params`**: any setting of any node: `{"generate": {"controlnet": "canny"}}`. `"keep_body": "true"` with a ready pose on Anima keeps the person's own build. `"controlnet": "openpose"` on Anima's inpaint node draws another character in the pose of the person under the mask: send `"denoise": "1.0"` and `"control_strength": "1.0"` with it, which the app sets by itself when Pose is picked. Changing `brightness`, `contrast`, `saturation` or `warmth` (-1 to 1) on an Output node switches its `adjust_colours` on, unless you send that too. A frame is `x`, `y`, `w`, `h`
  as fractions of the picture, and may hang off it: `{"inpaint": {"x": "-0.2", "y": "-0.2", "w": "1.4", "h": "1.4"}}`
  outpaints a border all round (the editor stops at about 1.41 times the picture per side). On the DiT models
  (FLUX.2, Z-Image, MOSS-Image and the rest) a frame sent without `width` / `height` renders in the frame's shape
  with the node's pixel count, as the editor would; send a size to choose it yourself.
- **`images`**: a picture for an image node, base64: `{"image": "<base64>"}`.
- **`videos`**: a clip for a video node, base64 MP4: `{"clip": "<base64>"}` (Motion transfer's driving video, `flow: "motion"`).

A name the flow does not have, or a value it does not accept, is refused with a sentence saying
which. Nothing runs. An empty picture is skipped the way the Run button skips it (a warning in
`warnings`). One render at a time: while the app itself is rendering, `/run` answers `409`.

Results are kept for the last 20 runs. They are not added to the app's Results.

## Asking about a picture

`POST /describe` puts a question about a picture to Qwen3-VL 4B, the model behind **Describe**, and answers with text.
Download it in the app first (**Models → Tools**); the API never starts a download.

```sh
curl -H "Authorization: Bearer $TOKEN" -X POST http://PHONE:8820/describe -d '{
  "image": "/results/<run>/output.png",
  "prompt": "Is the face sharp, and how many fingers does each hand show?",
  "max_tokens": 200
}'
```

The answer is `{"text": "…", "ms": 1830}`.

- **`image`**: a PNG or JPEG in base64, or the `url` of a result picture of this API, so it need not be downloaded and sent back.
  A clip is not read: send one of its frames.
- **`prompt`**: your question; or **`style`**: what Describe writes, `prose`, `tags`, `layout` (MOSS-Image) or `flaws` (a negative prompt). One of the two.
- **`max_tokens`**: the longest answer, 1 to 1024. A question gets 256 unless you say otherwise.
- **`unload`**: `true` ends the model after this answer, which frees about 4 GB for the next render. Otherwise it stays loaded for 90 seconds.

| answer | why |
|---|---|
| `400` | the body, the prompt or the picture cannot be used; the sentence says what is wrong |
| `401` | no token, or a wrong one |
| `404` | no such result |
| `409` | not now: a picture or a song is being made and there is no memory for both, or another answer is being written. Try again later |
| `503` | the model is not installed, or cannot run on this phone |

A `/run` that arrives while an answer is being written waits for it, then renders.
