# Privacy policy

Nightmare Mobile is made by AbrahamPaulJ. This page says what the app
collects and where your data goes. Last updated 2 December 2026.

## The short version

Everything happens on your phone. The app has no account, no analytics, no advertising and no
tracking, and the developer receives none of your data unless you send a report: not your
prompts, not your pictures or videos, not your usage.

## What stays on the phone

- Your prompts, flows, settings and drafts.
- The pictures and videos you make, and the pictures you open in the app. They are saved on the
  phone and leave it only when you share them yourself.
- The models you download.
- Any API keys you enter (for CivitAI or a Chat provider). They are stored in the app's private
  storage and sent only to the service they belong to.

## When the app goes online

The app connects to the internet only for things you ask for:

- **Downloading a model or LoRA** from Hugging Face, GitHub or CivitAI. Those sites receive an
  ordinary download request (your IP address and the file asked for), under their own privacy
  policies. A CivitAI search sends your search words to CivitAI, with your CivitAI key if you
  entered one.
- **Chat**, only if you turn it on and enter a key for a provider you choose (for example OpenAI,
  DeepSeek, xAI, Groq or OpenRouter). Your messages, and the app's answers to the assistant's
  questions (such as the list of your models and flows), go to that provider under its privacy
  policy. A picture is sent only when the assistant asks to look at one. Without a key nothing is
  sent.

## Reports

If you report a result or a Chat reply from inside the app, the report is sent to the developer:
the reason you pick, your note, the app version, and the result's model and settings. Your prompt
goes only if you switch that on, and the picture never does. Reports are kept in the developer's
Google Forms account and used only to review what was reported. No account, email or device ID is
sent with them.

## The local API

The Local API is off by default. If you turn it on (Settings, Advanced, API), the app answers
requests from devices on your own local network or tailnet that hold the token it shows you, and
refuses every other address. Nothing is sent anywhere by it; your devices ask, and the phone
answers them directly.

## Permissions

- **Storage and photos**: to read the pictures you pick and to keep models and results.
- **Notifications and a foreground service**: to show progress while a render runs.
- **Internet**: for the downloads, Chat and reports above.
- **Nearby devices** (Android 17 and newer): asked only if you turn on the local API, or use a chat model or
  a download address on your own Wi-Fi.

## Children

The app is not directed at children under 13 and does not knowingly collect data from anyone.

## Deleting your data

Uninstalling the app deletes everything it stored in its private storage. Models and results
saved to shared folders can be deleted from the app's Models and Results screens or with a file
manager. The developer holds no copy of your data apart from reports you chose to send. To have
one deleted, open an issue with the report's date.

## Changes and contact

If this policy changes, the new version is posted on this page with a new date. Questions:
open an issue at
[github.com/AbrahamPaulJ/nightmare-mobile/issues](https://github.com/AbrahamPaulJ/nightmare-mobile/issues).
