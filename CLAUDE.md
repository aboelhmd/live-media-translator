# Floating Media Translator

Android app that translates the system Live Caption text and shows the
translation in a floating overlay ("live translation for media audio").
Full plan: docs/PLAN.md. Device findings: docs/caption-window-notes.md.

## Hard rules
- Never capture or process audio. No RECORD_AUDIO, no MediaProjection, no
  speech recognition. The only input is the text of the Live Caption window.
- The accessibility service handles events from com.google.android.as only
  (Android System Intelligence, the app that provides Live Caption).
  Never read, log or store text from any other app.
- Only CaptionWindowLocator.kt may know view IDs, class names or the layout
  of the caption window.
- :core has no Android imports. Stabilizer, segmenter and scheduler logic
  lives there, covered by unit tests.
- Translation engines implement core Translator. No engine-specific code
  outside app/translate/.
- Dependency versions live in gradle/libs.versions.toml. Look up the current
  stable version before adding one; do not rely on memory.
- CaptionRecorder exists in debug builds only.

## Stack
Kotlin, coroutines and StateFlow, minSdk 29, Jetpack Compose for activities,
Android Views for the overlay, ML Kit translate and language-id, DataStore.

## Commands
./gradlew :core:test          # run before every commit
./gradlew :app:assembleDebug
./gradlew :app:installDebug
adb logcat -d -s FMT          # every app log uses the tag FMT; -d so it returns

## Test setup
- Device: Samsung Galaxy S23 Ultra (record its Android / One UI version in
  docs/caption-window-notes.md during Phase 0).
- First test pair: Russian captions translated to English.
- Caption languages already downloaded on the phone: English (US), Russian,
  Turkish. Arabic is not offered as a caption language.

## Workflow
- One phase at a time, plan mode first. Stop at the phase's "done when"
  and ask me to test on the phone.
- You cannot see the phone. When device behaviour matters, tell me exactly
  what to do and which logcat output to send back.
- New stabilizer behaviour starts with a fixture-based test.
- Fixtures (core/src/test/resources/fixtures/*.jsonl) transcribe other people's
  videos: never commit them. The repository on GitHub is public.
- Never commit text from real videos (captions or translations), in tests,
  docs or commit messages, or personal details. Test text is invented.
- Never push the local-history branch or use `git push --all` / `--mirror`.
- Small commits, one concern each.
- You cannot change your own model. When Phase 1 starts, remind me to run
  /model opus and /effort high. When Phase 1 passes, remind me to run
  /model opusplan.
- Keep docs/PLAN.md current: tick a phase when its "done when" passes and
  note any decision that changes the plan.
