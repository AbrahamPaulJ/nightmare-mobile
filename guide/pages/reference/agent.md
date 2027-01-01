# Chat

Ask for pictures in words. The agent behind the chat is an AI model **you bring your own key
for**, or, as an experiment, a small one that runs on the phone itself: it looks at what is installed, picks a flow and a model, writes the prompt, runs it on your
phone, and shows you the picture in the chat. Tell it what to change and it edits the flow and
runs again. It never sends your pictures to the AI model. Open it with **Chat** at the top, beside
**Default** and **Advanced**: switch to either to see the flow it built; the chat stays where
you left it.

<figure markdown>
  ![The agent](../img/agent-chat.png){ .screen }
</figure>

## Setting it up

The first time, the agent shows its setup (the ⚙ brings it back):

- **Provider**: OpenRouter (one key, hundreds of models), OpenAI, DeepSeek, xAI, Groq, or
  **Other** for any OpenAI-compatible address, such as `llama-server` or LM Studio on your PC
  (`192.168.1.20:8080/v1` is enough, without `http://`).
  On Android 17 and newer the phone asks to reach nearby devices first: allow it for a PC on your Wi-Fi.
- **Qwen3.5 4B (on this phone)**, on a Snapdragon 8 Gen 3 or newer with 12 GB of memory: a
  2.4 GB download the app offers when you save the setup or send the first message (also in **Models**,
  **Tools**). It needs no key, and your messages stay on the phone. When memory is
  short the image model is unloaded while it answers and loaded again for the run. It can pick a flow,
  write the prompt, change settings and press Run. In a PC test it got about two in three single requests right and about
  half of the turns in longer chats, so keep requests short and check what it set up.
  On a Galaxy S25 Ultra each step takes about 8 to 30 s, and most requests take 2 to 6 steps. The first one takes
  about 5 s longer, while the model loads, and so does the next one after a picture or a pause of a minute and a half.
- **API key**: from the provider's site (**Get a key from …** opens it). It is stored
  encrypted with Android's keystore and never shown again; leave the field empty to keep it.
- **Model**: start typing in the box and pick from the provider's models as they filter. The
  model must support **tool calling**; it does not need to see pictures. With OpenRouter the list
  shows only models the chat can run on your key: they call tools, hold a long enough
  conversation, and a reply fits what your credits allow per request (with few or no credits, the
  cheap and free models). If a reply would cost more than that, the chat asks for a shorter one
  instead of failing. You can still type any model's name.
- **Your instructions** (optional): added to the agent's own, such as a style, a language, or what is fine.
- **Web search** (off by default, only with a provider's model): the Chat looks up current facts on the internet and
  names its sources. Pick a **Search provider** (Tavily, Exa, Perplexity, Brave Search or Serper) and enter your own key for it.
  Each keeps its own key, stored like the other one; **Delete key** removes it. It is the same for every saved setup.
- **Save as a setup named…** (optional): keep this provider, model, key and instructions under a
  name; **Saved setups** at the top of the setup switches between them.

<figure markdown>
  ![Agent setup](../img/agent-setup.png){ .screen }
</figure>

## Starting a chat

Just say what you want. Ask for a picture ("a watercolour fox in snow") and the agent builds the
flow and runs it. You see the picture forming in the chat, and the line under it names the model at work. Ask about that flow
("make it 3:4 and darker", "add a pixel-art LoRA") and it changes that flow. Say "set up" or
"don't run" and it builds the flow and stops, so you can check it and press Run yourself. Ask for the same picture with one
thing changed and it keeps the seed. A message you have not sent yet stays in the box while you look at another view.

<figure markdown>
  ![Starting a chat](../img/agent-start.png){ .screen }
</figure>

## What it can do

| it can | how |
|---|---|
| open a flow, or change the one it has | any setting of any node, the model, the prompt; it can add, wire and remove nodes |
| save the flow and press Run | exactly as you would. The result lands on the output node and in **Results**; a clip or a song has an **Open to play** button in the chat |
| find and download LoRAs | searches CivitAI (or Hugging Face) for your model's family, downloads one and uses it with its trigger words |
| delete a LoRA | asks you first |
| rework a result | feeds it into image to image |
| search the web, if you switch it on | asks the search service you chose, answers from what it finds and names the pages |
| find the settings people use with a checkpoint | reads CivitAI: base model, trigger words, sampler, steps, CFG and example prompts from its most-liked pictures |

Its answers are formatted (headings, lists, code); the tools it used fold into one line per
answer. Tap to see them. Every message has a copy button. The bar with **Run** is not shown in the
Chat. If you started a run in another view, its bar with **Cancel** is there until it ends.

The Chat works on **a flow of its own**: what you have open in Default and Advanced stays as it is. While the Chat draws, the bar there
says so, with **Cancel**; one picture is made at a time. To go on with your flow in the Chat, open the sidebar (☰) and tap the
chat icon beside **Save flow**: it gets a copy. **Stop** ends its turn, answers any question with Cancel and stops a render in
flight. The chat stays when you close the app, words and pictures, on the phone only. The bin clears it.

Scroll up to re-read and the chat stays put: replies that arrive meanwhile show as a
**N new messages** button, which takes you to the first of them.

### The finished picture

It has the same icons as on the output in your flow: delete, keep, share, use in another flow, star, download, upscale
and Info, and **Open flow** at the end: the flow that made the picture opens in Default. Tap it for full screen.

**A picture is enlarged only when you ask for it**, for example with "make a poster and upscale it", or "yes" when the chat
offers it. That holds even if **Auto upscale** is on in its flow, and the flow keeps its switch. The Upscale flow
always enlarges, since that is all it does.

### How long it took

Under each answer stands the time it took and, if it made pictures, the time without them. **Log** beside the newest one
opens a window that shows where the time went; the icon next to it shares it. If pictures were made, that window has the
tick **Include the log of the pictures**, on from the start. Your prompt is left out.

## Attaching a picture

**+** beside the message box attaches a picture. The phone describes it and tags it (with the
describe models, if installed) and tells the agent what it shows; the agent then uses it where
the flow needs it: the photo to rework, a ControlNet picture, or an IP-Adapter reference. Ask
for another shape ("make this photo 16:9") and the whole photo stays in the frame. The picture itself stays on the phone.

## Privacy

With the model on this phone your messages stay on the phone. Otherwise your messages and the tools' answers (the list of your
models and flows, render results) go to the provider you chose. That is how it thinks. Pictures never leave the phone: one you attach is described
in words there. When it searches for a LoRA or a checkpoint's settings, the search words go to CivitAI or Hugging Face. With **Web search** on, the search words the model writes go to the search service you chose, and what it finds goes to your provider. Nothing else leaves the phone, and with neither a key nor the model on this phone the chat sends nothing at all.

What the agent will write is up to the model, its provider and your instructions. Adult and NSFW
requests included. Nightmare holds one line itself, whatever the model: no sexual content
involving minors. Enhance and Describe keep the same rule for what they write.
