---
title: "How do I make AI videos on my Android phone with Wan 2.2?"
description: "Make short AI clips on a Snapdragon phone with Wan 2.2 and the free app Nightmare Mobile. Steps, download sizes, measured times on a Galaxy S25 Ultra, limits."
---

# How do I make AI videos on my Android phone with Wan 2.2?

**Install the free app Nightmare Mobile, download Wan 2.2 Turbo once (6.25 GB), and write what should happen in the clip.** The phone
makes a clip of up to 5 seconds from a text or from one of your photos, with no upload. On a Galaxy S25 Ultra a 2 second clip at
832x480 takes 1 minute, and 5 seconds take about 2 minutes 45.

Checked against app version 1.6.486, December 2026.

## What you need

- **Chip:** a Snapdragon 8 Elite is what we measure on. Wan 2.2 Turbo is in an alpha state on the 8 Gen 3, and experimental on the 8 Gen 2,
  7+ Gen 3, 8s Gen 3, 8s Gen 4, 7 Gen 4, 8 Gen 1 and 8+ Gen 1.
- **Storage:** 6.25 GB for Wan 2.2 Turbo.
- **System:** Android 12 or newer.
- **Time and a cool phone.** Video is the hardest thing the app does, and long clips heat the phone.

## Steps: a clip from text

1. [Install the app](../start/install.md) from its GitHub releases page.
2. Open **Models**, tap **Video**, and tap **Download** on **Wan 2.2 Turbo**. Use Wi-Fi.
3. Tap ☰, then **Flows**, then **Text to video**.
4. Tap the **prompt** node. Describe the scene and the movement: `waves rolling onto a beach at sunset, camera slowly panning
   right`.
5. Tap the video node and set **Seconds**. Start with 2 at 832x480.
6. Tap **Run**. The bar moves once for each of the four steps, then the clip is decoded.
7. The clip plays on its node. Tap the **save** button under it to put an MP4 into `Movies/Nightmare`.

## Steps: bring a photo to life

1. **Flows → Image to video.**
2. Choose the photo on the **image** node. It becomes the first frame. Under **Crop**, choose the part you want.
3. Say what moves: `the camera slowly pushes in, the woman turns her head and smiles`.
4. **Run.**

## How long it takes

Measured on a Galaxy S25 Ultra (Snapdragon 8 Elite):

| model | clip | time |
|---|---|---|
| Wan 2.2 Turbo | 2 s at 832x480 | 1 minute |
| Wan 2.2 Turbo | 5 s at 832x480 | about 2 minutes 45 |
| Wan 2.2 Turbo | 5 s at 1280x704, on a 12 GB phone | about 12 minutes |
| Wan 2.2 14B | 2 s at 480x832 | about 9 minutes |
| Wan 2.2 14B | 1 s at 720x1280 | about 12 minutes |
| Neodragon | 2 s at 1024x640 | about 25 seconds |

Neodragon is the quick one and needs a Snapdragon 8 Elite or 8 Elite Gen 5. Wan 2.2 14B has the best motion and detail, needs
12 GB of RAM and about 19.4 GB of storage, and animates a picture.

## More you can do

- **Longer clips:** set **Parts** on the video node, up to 10. Each part starts on the last frame of the one before.
- **Smoother motion:** the **Smooth motion** switch doubles the frames. It needs an 8 Gen 3 or newer.
- **Copy a movement:** the **Motion transfer** flow makes your picture move like the person in a video you choose. It is a separate
  download, for an 8 Gen 2 or newer, and experimental below the 8 Gen 3.
- **Clips with speech and sound:** MiniMax H3 makes them, on an 8 Gen 3 or newer with 12 GB of RAM. Its licence does not
  cover the European Union, the United Kingdom, South Korea or the United States.

All of it is explained in [Video](../flows/video.md).

## Honest limits

- Wan 2.2 clips have no sound.
- Wan 2.2 is made for 1280x704. At smaller sizes, 832x480 included, a clip can look soft or distorted.
- From the 8 Gen 2 to the 8 Gen 3, 8s chips included, a new flow opens on 2 seconds, the longest that has worked on an 8 Gen 3 so far. On an 8 Gen 1 or 8+ Gen 1 you can choose up
  to 2 seconds.
- A long chain of parts can drift darker and redder. **Keep colours**, on by default, holds it back.
- Phones without a Snapdragon cannot make video in this app.

## See also

[Video, every setting](../flows/video.md) · [Demo video](../demo.md) · [Which phones can do it?](which-phones.md) ·
[Download the app](https://github.com/AbrahamPaulJ/nightmare-mobile/releases/latest)
