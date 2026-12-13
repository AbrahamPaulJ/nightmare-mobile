# Music

*A song from a description and your lyrics, made on the phone's NPU.*

**Nodes:** Prompt → Music → Output.

## Steps

1. **Flows → Music.** The first Run asks to download ACE-Step 1.5 (about 4.4 GB, once).
2. Tap the **prompt** node and describe the music: style, instruments, voice, mood and tempo
   (`synth-pop, bright female vocal, four-on-the-floor drums, warm pads`). The negative box is not used.
3. Tap the **Music** node and write the **Lyrics**, one line each. Section tags such as `[Verse]` and
   `[Chorus]` help. Leave it empty for an instrumental.
4. **Run.** The song lands on the output node and in Results as a clip: a waveform cover with the song
   as its sound, so it plays, shares and saves like any clip.

## The Music node's settings

| setting | what it does |
|---|---|
| **Model** | `turbo` is ACE-Step 1.5 (the default). `xl` is ACE-Step 1.5 XL: fuller songs, slower, a separate 5.3 GB download; it needs an 8 Elite or newer (an 8 Gen 3 cannot hold it). `yue2` is YuE2 3B: another voice and style, slower still, a separate 4.3 GB download |
| **Lyrics** | The words to sing. Empty makes an instrumental |
| **Length** | 10 s to 3 min. YuE2 may end a song a little early on its own |
| **Tempo**, **Key** | ACE-Step only (YuE2 does not take them, so they hide when it is picked); 0 and auto let the model choose |
| **Seed** | 0 makes a new song each run; keep a number to make the same one again |
| **Planner** | On: a planner writes the melody for the words first (ACE-Step), or the score (YuE2). Off is faster, but the singing may follow the words less closely |
| **Steps** | Refining passes. 0 (the default) uses the model's own: 8 for ACE-Step, 32 for YuE2. More is slower and changes little |
| **Also save as MP3** | Also writes the song as an MP3 file to `Music/Nightmare` on the phone |

## How long it takes

On a Snapdragon 8 Elite (S25 Ultra), ACE-Step 1.5: a sung 30 s song in about a minute, 3 minutes in about
6 minutes. The models are in **Models → Music**, where each can be deleted to free the space.
