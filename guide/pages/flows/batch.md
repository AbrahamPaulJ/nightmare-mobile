# Batching

*Run a flow many times with one setting varied each time, or two as a grid.*

Use it to try eight seeds of the same prompt, find the right CFG, or compare step counts
side by side.

## Steps

1. Open the flow and tap the generator node.
2. Beside **Seed**, **Steps**, **CFG**, **Denoise** or **Scheduler** there is a small
   **bars icon** (Seed, CFG and Scheduler are under **Scheduler, seed and CFG**: tap it to open it).
   Tap the icon: a **Batch** window opens for that setting.
3. Choose what to try, from 2 to 10 values (**Seed** goes up to 100 pictures):

    | setting | what you choose |
    |---|---|
    | **Seed** | how many pictures; each gets a new random seed |
    | **Steps**, **CFG**, **Denoise** | sliders for **from**, **to** and **step** |
    | **Scheduler** | tap the ones to compare |

    Underneath, the window shows how many runs that makes.
    With a random seed, the pictures of a **Steps**, **CFG**, **Denoise** or **Scheduler** batch all use the same one, so
    only the setting differs. The next batch takes a new seed. A grid with prompts or seeds in it does not share one: each
    picture gets its own. For the same one there, type a seed first.
4. Tap **Set**, then **Run** as usual. The setting's icon turns violet while it is set. To stop batching it, tap the
   icon again and choose **Clear**.

## A different prompt for each picture

Tap the **prompt** node. On the **Prompt** box's top edge there is the same **bars icon**. Tap it and write up to 10
prompts, **one per line** (a prompt's own commas are fine). Each picture takes the next prompt; the negative and every
other setting stay as they are. The pictures are labelled `prompt 1`, `prompt 2` and so on. A prompt batch combines with
one other setting, such as 5 prompts × 2 seeds = 10 pictures.

Set **two** settings and the batch runs every combination, a grid such as 3 CFG values ×
4 step counts = 12 pictures. A batch makes 100 pictures at most, both settings together.

While it runs, the bar shows `batch 3 of 12`. **Stop after this one** finishes the current
picture and stops. What you change in the flow meanwhile is for the next Run.

Every batch you set is listed on the bottom bar with a **✕** that clears it, and **Reset node**
clears the batches on that node.

## Long batches

- When a batch is expected to take **20 minutes or more**, its window turns red and asks for a tick: a phone that works this
  long gets hot, and heat wears the battery. The time is the one a picture took on your phone with the same model and size.
  Before the first one it is estimated from our own times on a Galaxy S25 Ultra; a model without one does not ask until then.
- When the battery reaches the temperature set in **Pause at** (Settings, Performance), any batch waits before the next picture
  until it is 5 °C cooler, and then goes on.
- It stops by itself when the phone has less than 1 GB free.

## Pictures for a set time

In the **Seed** window choose **How long** instead of **How many**, and set a time from 1 minute to 3 hours. New
pictures are made until the time is over, each with a new random seed; the last one is always finished. The bar shows
which picture it is, the time gone and the time left, and **Stop after this one** ends it early.

- From **1 hour** on the slider is red and asks for a tick: a phone that works this long gets hot, and heat wears the
  battery. A flow you open later keeps its time and asks for the tick again when you press **Run**.
- When the battery reaches the temperature set in **Pause at** (Settings, Performance), the run waits before the next picture until
  it is 5 °C cooler. The end time stays, so a pause makes fewer pictures, not a longer run.
- With another setting batched too, such as three CFG values, the pictures go through them again and again.
- It stops by itself when the phone has less than 1 GB free.

This is for pictures; a video's seed is batched by number, up to 100 clips.

## Where the pictures go

Every run is kept in **Results**, grouped as one card, each picture with the exact flow that
made it, so the one you like can be reopened with its settings and seed.
