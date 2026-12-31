---
title: "AI songs on Android: ACE-Step, offline"
description: "Make a song from a description and your own lyrics on the phone with ACE-Step 1.5, YuE2 or ACE-Music V1 Flash. Steps, settings and times."
---

# Music

*A song from a description and your lyrics, made on the phone's NPU.*

**Nodes:** Prompt → Music → Output.

## Steps

1. **Flows → Music.** The first Run asks to download ACE-Step 1.5 (about 4.4 GB, once).
2. Tap the **prompt** node and describe the music: style, instruments, voice, mood and tempo
   (`synth-pop, bright female vocal, four-on-the-floor drums, warm pads`). There is no negative box: Music does not read one.
3. Tap the **Music** node and write the **Lyrics**, one line each. Section tags such as `[Verse]` and
   `[Chorus]` help. Leave it empty for an instrumental.
4. **Run.** The song lands on the output node and in Results as a clip: a waveform cover with the song
   as its sound, so it plays, shares and saves like any clip.

**Listen before it is finished** (every model but ACE-Music V1 Flash). Once the first part of the song is made, a **Listen** button appears above Run (and in the Default view and Chat): it plays the song so far and keeps playing as the rest is made. Its
level is set from what has been heard so far, so the finished song can be a little louder or quieter.

## The Music node's settings

| setting | what it does |
|---|---|
| **Model** | **ACE-Step 1.5** is the default. **ACE-Step 1.5 XL**: fuller songs, slower, a separate 5.3 GB download; on an 8 Gen 2 or 8 Gen 3 it needs about 6.6 GB of free memory (close other apps first). **YuE2 3B**: another voice and style, slower still, a separate 4.3 GB download; it needs about 4.5 GB of free memory for a 10 s song and 5.5 GB for 3 minutes. **ACE-Music V1 Flash** (below): it plans each song itself, a separate 4.9 GB download, on an 8 Elite, 8 Elite Gen 5 or 8 Gen 5 and, experimental, on an 8 Gen 3 or 8 Gen 2, where it needs about 5.8 GB of free memory (not yet on the 8 Elite Gen 6). Music models you imported are listed here too (below) |
| **LoRAs** | Under the model, the same picker as the picture nodes'. ACE-Step 1.5 takes one LoRA made for the 2B model (not XL); YuE2 takes several; ACE-Music V1 Flash takes none (the row hides). Add a `.safetensors` file with the folder button in the list. A LoRA trained with a `lora_alpha` twice its rank (ACE-Music's own are) wants strength 2 here |
| **Lyrics** | The words to sing. Empty makes an instrumental |
| **Seconds** | The song's length, 10 s to 3 min, with every model. YuE2 may end a song a little early on its own |
| **Tempo**, **Key** | ACE-Step only (YuE2 and ACE-Music V1 Flash do not take them, so they hide when one is picked); 0 and auto let the model choose |
| **Seed** | 0 makes a new song each run; keep a number to make the same one again |
| **Planner** | On: a planner writes the melody for the words first (ACE-Step), or the score (YuE2). Off is faster, but the singing may follow the words less closely. ACE-Music V1 Flash always plans, so it has no switch |
| **Steps** | Refining passes. 0 (the default) uses the model's own: 8 for ACE-Step, 32 for YuE2, 15 for ACE-Music V1 Flash. More is slower and changes little |
| **Also save as MP3** | Also writes the song as an MP3 file to `Music/Nightmare` on the phone, with every model. For a song that is already finished, keep its seed and settings and switch this on: the next Run makes only the MP3, not the song again |
| **Score (ABC)** | YuE2 only. Empty: YuE2 writes its own score (with the Planner on), and the song's **ⓘ What made this** in Results shows it under **Score**, with a copy button. Paste a score here (that one, edited, or your own in ABC notation) and YuE2 sings it as written, Planner on or off |
| **Cover** | YuE2 only. **Choose a song** (MP3, M4A, OGG, FLAC, WAV or a video's sound): its melody is read into a score first (SheetSage2, a separate 1.0 GB download, **Models → Music → YuE2 covers**), then YuE2 sings your lyrics to it; the score it read is in the run log, so you can edit it into **Score**. A typed Score wins over the Cover |

## ACE-Music V1 Flash

Made with [ACE Music](https://acemusic.ai). A newer model by TimeDomain: its planner writes the song's tempo, key and
structure and then the music itself, and it sings in many languages. On the phone it runs
on the NPU and never on the CPU alone, so it is offered only on an 8 Elite, 8 Elite Gen 5, 8 Gen 5, 8 Gen 3 or 8 Gen 2 (not yet on the 8 Elite Gen 6). The 8 Gen 3 and 8 Gen 2 are experimental: not tried on a real one yet, only on another phone set to their limits. On an 8 Elite, 30 s of song takes about 2 minutes
on an S25 Ultra.
Download it in **Models → Music → ACE-Music V1 Flash** (4.9 GB). Using it means accepting the
[ACE Music v1 Flash Community License](https://huggingface.co/audio-cpp/ACE-Music-V1-Flash-GGUF/blob/b31947a2f4ed738e25ec3f6afc50578bbbfb1cf8/LICENSE)
and its Acceptable Use Policy (no imitating a real artist's voice without consent, among others).

## Your own music models

**Models → +** takes any ACE-Step 1.5 DiT GGUF (a fine-tune, a merge, another quantisation) or YuE2 GGUF: the
file's own header says which, and it gets its own card on the **Music** tab and a place in the Music node's
**Model**. It uses the shipped model's other parts (ACE-Step's text encoder, VAE and planner, or YuE2's VAE), so
download those first. Any quantisation works on the NPU, K-quants included: a Q4_K_M ACE-Step DiT ran twice as
fast as the shipped Q8_0 on an 8 Elite. If a different model of that name is already imported, the new one is
saved as `name_2` (then `name_3`), so the one you had is never replaced; the same file imported again is not
copied twice.

## How long it takes

On the Snapdragon 8s Gen 3, 8s Gen 4 and 7 Gen 4 the NPU gets music wrong in its 16-bit mode, so ACE-Step 1.5 uses
its 8-bit mode there. We tested that on a phone set to the limits of those chips, not on a real one yet. The NPU is checked at every
start: if its 8-bit mode is wrong too, the song is made on the processor, which takes several times longer. To choose the processor
yourself, use **⋮ → Run on** on the ACE-Step card in Models. YuE2 runs there in its 8-bit mode too, without **Cover**. The other music models do not run on those chips yet.

On a Snapdragon 8 Elite (S25 Ultra), ACE-Step 1.5: a sung 30 s song in about a minute, 3 minutes in about 4 minutes. If a phone has too little free memory for YuE2 (or, on an 8 Gen 2 or 8 Gen 3, for ACE-Step 1.5 XL or ACE-Music V1 Flash), the run says so before it starts and names
how much it needs.

On a Snapdragon 8 Gen 2 or 8 Gen 3, ACE-Step 1.5 XL and YuE2 are new and we have not run them on a real one. With an S25 Ultra
held to those chips' limits, a 60 s YuE2 song took about 5 minutes as an 8 Gen 3 and about 10 as an 8 Gen 2. Please tell
us how it goes on yours.

The models are in **Models → Music**, where each can be deleted to free the space.
