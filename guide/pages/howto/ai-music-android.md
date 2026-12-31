---
title: "How do I make a song offline on my phone with ACE-Step?"
description: "Make a sung song from your own lyrics on an Android phone with ACE-Step 1.5 and the free app Nightmare Mobile. Steps, size, measured time, chips and limits."
---

# How do I make a song offline on my phone with ACE-Step?

**Install the free app Nightmare Mobile, open the Music flow, and let it download ACE-Step 1.5 once (about 4.4 GB).** Then you describe the
style, write your lyrics and press Run. The song, up to 3 minutes long, is made on the phone without a connection. On a Galaxy S25
Ultra a 30 second song takes 50 seconds.

Checked against app version 1.6.486, December 2026.

## What you need

- **Chip:** the app makes ACE-Step songs on the NPU (the phone's AI chip) of the Snapdragon 8 Gen 2, 8 Gen 3, 8 Elite and 8 Elite
  Gen 5. On the 8s Gen 3, 8s Gen 4 and 7 Gen 4 it uses the NPU's 8-bit mode, which we have not tried on a real one yet. Older Snapdragons use
  the processor; we have not timed a song on one. Music does not work on the 888 and 888+ yet.
- **Storage:** about 4.4 GB.
- **System:** Android 12 or newer.

## Steps

1. [Install the app](../start/install.md) from its GitHub releases page.
2. Tap ☰, then **Flows**, then **Music**.
3. Tap the **prompt** node and describe the music: style, instruments, voice, mood, tempo. For example `synth-pop, bright female
   vocal, four-on-the-floor drums, warm pads`.
4. Tap the **Music** node and write the **Lyrics**, one line each. Tags such as `[Verse]` and `[Chorus]` help. Leave it empty for
   music without singing.
5. Set **Seconds**, from 10 seconds to 3 minutes. Start with 30.
6. Tap **Run**. The first Run asks to download ACE-Step 1.5.
7. When the first part is ready, a **Listen** button appears: you can listen while the rest is still being made.
8. The finished song is on the output node and in **Results**. Switch on **Also save as MP3** in the Music node and it is also written to
   `Music/Nightmare`.

## How long it takes

Measured on a Galaxy S25 Ultra (Snapdragon 8 Elite):

| model | song | time |
|---|---|---|
| ACE-Step 1.5 | 30 s, sung | 50 seconds |
| ACE-Step 1.5, **Planner** off | 30 s, sung | about 40 seconds |
| ACE-Step 1.5 | 3 minutes | about 4 minutes |
| ACE-Music V1 Flash | 30 s | about 2 minutes |

The planner writes a melody for your words first. Without it the singing may follow the words less closely.

## More you can do

- **Another voice and style:** ACE-Step 1.5 XL (fuller, slower), YuE2 3B and ACE-Music V1 Flash are separate downloads in the
  Music node's **Model** list.
- **A cover:** YuE2 can sing your lyrics to the melody of a song you choose.
- **Your own models:** ACE-Step and YuE2 files in GGUF format import with the **+** beside **Models**. ACE-Step 1.5 also takes one LoRA.

Every setting is explained in [Music](../flows/music.md).

## Honest limits

- 3 minutes is the longest song.
- The same words can come out sung better or worse. Leave **Seed** at 0 for a new version each time, and keep the number of
  the one you like.
- ACE-Step 1.5 XL and YuE2 are new on the 8 Gen 2 and 8 Gen 3. We have not run them on a real phone with those chips yet.
- ACE-Music V1 Flash runs on the 8 Elite, 8 Elite Gen 5 and 8 Gen 5 and, experimental and not tried on a real one yet, on the
  8 Gen 3 and 8 Gen 2. It has its own licence, which you accept before you use it.

## See also

[Music, every setting](../flows/music.md) · [Which phones can do it?](which-phones.md) ·
[Download the app](https://github.com/AbrahamPaulJ/nightmare-mobile/releases/latest)
