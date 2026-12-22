# Floating Media Translator

An Android app that translates the system **Live Caption** text and shows the
translation in a floating box over whatever is playing: live translation for
media audio.

It does no speech recognition of its own. Live Caption turns the audio into
text; this app reads that text and translates it on the phone.

## How it works

```text
Live Caption window  ->  Reader  ->  Stabilizer  ->  Translator  ->  Floating box
 (system, audio->text)   (accessibility   (whole        (ML Kit,
                          service)         sentences)    on device)
```

- **Reader:** an accessibility service limited to `com.google.android.as`, the
  app that draws Live Caption.
- **Stabilizer:** Live Caption rewrites its text as it goes. The stabilizer
  turns that stream into finished sentences plus one live tail.
- **Translator:** Google ML Kit on-device translation, with automatic detection
  of the video's language.

## Features

- Floating box you can drag and resize, with a position remembered per
  orientation. A bigger box shows more past sentences.
- Tap the box for language, text size, pin and a shortcut to the app.
- Uses the system caption style; text size, background opacity and "show the
  original text" are settings.
- Stays hidden when the video is already in the target language.
- Setup checklist that walks a new user through every requirement.
- Caption reader on/off (Home screen and a Quick Settings tile), for banking
  apps that refuse to run while an accessibility service is on.
- Right-to-left targets such as Arabic (built, not yet tried on a phone).

## Privacy

- **No audio.** No microphone, no screen capture, no speech recognition.
- **One app only.** The service reads the Live Caption window and nothing else.
- **Translation stays on the phone.** The network is used to download language
  models. The ML Kit library also sends its own usage statistics.
- **Debug builds record captions.** They write the caption text to files in the
  app's storage and to logcat (tag `FMT`), for development. Release builds
  record nothing.

## Requirements

- Android 10 or newer with Live Caption, and the video's language downloaded in
  Live Caption's settings.
- Tested only on a Samsung Galaxy S23 Ultra (Android 17, One UI 9). Other
  phones may lay out the Live Caption window differently.
- To build: JDK 17 or newer and the Android SDK with platform 37.

## Build and install

```bash
git clone https://github.com/aboelhmd/live-media-translator.git
```

```bash
cd live-media-translator && ./gradlew :app:assembleDebug
```

```bash
adb install -r --user 0 app/build/outputs/apk/debug/app-debug.apk
```

`--user 0` keeps a copy out of Samsung's Dual Messenger profile, which has no
access to the main copy's models.

## First run

Open the app and follow the Home screen:

1. Allow the accessibility service. A side-loaded app on Android 13+ first needs
   App info → ⋮ → **Allow restricted settings**.
2. Turn on Live Caption (switching an accessibility service on or off can turn
   it off again on Samsung phones).
3. Choose the video languages and the language to translate to.
4. Play a video.

### Optional: one-tap on/off

Turning the caption reader off always works. To also turn it back on without
going through Accessibility settings, grant once over adb:

```bash
adb shell pm grant dev.livemediatranslator android.permission.WRITE_SECURE_SETTINGS
```

This permission lets the app change protected system settings. It is used only
to switch the reader on and to restore Live Caption.

## Project layout

| Path | Contents |
| --- | --- |
| `core/` | Pure Kotlin: stabilizer, translation scheduler, overlay and setup logic, unit tests |
| `app/` | Android app: accessibility service, ML Kit engine, floating window, screens |
| `docs/PLAN.md` | Phases, decisions and current status |
| `docs/caption-window-notes.md` | What the Live Caption window looks like on each device |

`CaptionWindowLocator.kt` is the only file that knows the Live Caption layout.
If a system update breaks capture, start there.

```bash
./gradlew :core:test
```

The replay tests run on recorded caption logs. Those transcribe other people's
videos, so they are not in this repository and the tests that need them are
skipped. Those tests expect the exact recordings (file names and counts), so
for your own recordings (see `docs/caption-window-notes.md`) add your own
test cases.

## Limits

- Source languages are limited to what Live Caption can transcribe on the phone.
- On-device translation is weak on casual speech, and misheard words come
  straight from Live Caption.
- A system update can change the Live Caption layout; the app then says it
  cannot read it.

## Credits

The capture approach was informed by
[b1aNaa/samsung-live-caption-translator](https://github.com/b1aNaa/samsung-live-caption-translator).

## License

[MIT](LICENSE)
