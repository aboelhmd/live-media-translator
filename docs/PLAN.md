# Floating Media Translator — Plan

Last updated: 2026-11-14

Android app that reads the text of the system Live Caption window, translates
it, and shows the translation in a second floating window. No speech
recognition of our own.

## Pipeline

1. **Live Caption window.** Android System Intelligence (`com.google.android.as`)
   transcribes media audio and draws the caption box. We leave it as is.
2. **Reader.** Our `AccessibilityService` listens for content-change events
   from that one package and reads the caption text node. No screenshots, no
   OCR, no microphone, no MediaProjection.
3. **Stabilizer.** Live Caption rewrites its text word by word and scrolls old
   lines away. The stabilizer turns that stream of snapshots into *committed
   sentences* (final) and one *live tail* (still changing).
4. **Translator.** Committed sentences are translated once and cached. The live
   tail is re-translated on a debounce. Default engine: Google ML Kit on-device
   translation. Other engines plug in behind one interface.
5. **Overlay.** A floating window drawn by the same accessibility service shows
   the translation in roll-up style, like the original caption box.

The stabilizer is the hard part: it decides whether the result is smooth or
flickers. Everything else is standard Android plumbing.

## Decisions

| Area | Choice | Reason |
| --- | --- | --- |
| Capture | `AccessibilityService` whose config lists only `com.google.android.as` in `packageNames`, with `canRetrieveWindowContent` and `flagRetrieveInteractiveWindows` | Events from the caption window only. Exact flags and event types are confirmed in Phase 0. |
| Finding the text | Heuristic locator isolated in `CaptionWindowLocator.kt` | Google can rename internal view IDs in any update. One file to fix. |
| Overlay window | `TYPE_ACCESSIBILITY_OVERLAY`, added by the service | No separate "display over other apps" permission. |
| Overlay UI | Plain Android Views | Compose is awkward inside overlay windows. |
| Translation, v1 | ML Kit on-device translation | Free, no API key, offline after model download, no network round trip. |
| Source language | ML Kit language identification, manual override | We see text only, not the language Live Caption picked. |
| Target language, v1 | English, stored as a setting from day one | Arabic and others become a settings change plus a model download and RTL layout. |
| Online engines, later | One `Translator` interface | Better quality on fragments, at the cost of a key and network latency. |
| Settings / onboarding UI | Jetpack Compose, DataStore | Standard. |
| Async | Kotlin coroutines, `StateFlow` | Snapshots are a stream; Flow gives debounce and "latest only". |
| SDK levels | `minSdk` 29, target the current stable SDK | Live Caption arrived with Android 10. |
| Modules | `:core` (pure Kotlin) and `:app` | The stabilizer is unit-tested on the JVM from recorded caption logs. |

## Test setup

- Phone: Samsung Galaxy S23 Ultra.
- First test pair: Russian captions to English.
- Caption languages offered on the phone (19): Chinese (Simplified,
  Traditional), English (AU, CA, UK, US), French, German, Hindi, Italian,
  Japanese, Korean, Polish, Portuguese (BR), Russian, Spanish (ES, US),
  Turkish, Vietnamese. Most are Beta. Arabic is not offered.

## Project structure

```text
live_media_translator/
├── CLAUDE.md
├── .claude/settings.json
├── docs/
│   ├── PLAN.md
│   └── caption-window-notes.md    # Phase 0 findings, per device and OS version
├── settings.gradle.kts
├── build.gradle.kts
├── gradle/libs.versions.toml      # one place for every dependency version
│
├── core/                          # pure Kotlin/JVM, no Android imports
│   └── src/
│       ├── main/kotlin/.../core/
│       │   ├── CaptionSnapshot.kt        # text + timestamp of one read
│       │   ├── CaptionStabilizer.kt      # snapshots -> committed sentences + live tail
│       │   ├── SentenceSegmenter.kt      # punctuation, pause and length rules
│       │   ├── Translator.kt             # interface: suspend translate(text, from, to)
│       │   ├── TranslationScheduler.kt   # debounce, cache, drop stale results
│       │   ├── SubtitleState.kt          # what the overlay renders
│       │   ├── OverlayModel.kt           # which lines show, when the box hides
│       │   ├── SourceLanguagePolicy.kt   # detected source language, switching rules
│       │   ├── LanguageSampler.kt        # text sampled for language ID
│       │   └── SetupChecklist.kt         # onboarding steps and what is next
│       └── test/
│           ├── kotlin/.../               # unit tests for the classes above
│           └── resources/fixtures/*.jsonl  # caption logs from Phase 0 (local only)
│
└── app/
    └── src/main/
        ├── AndroidManifest.xml
        ├── res/xml/accessibility_service_config.xml
        └── kotlin/.../app/
            ├── capture/
            │   ├── CaptionReaderService.kt     # the AccessibilityService
            │   ├── CaptionWindowLocator.kt     # only file that knows the layout
            │   └── CaptionRecorder.kt          # debug only: snapshots to JSONL
            ├── translate/
            │   ├── MlKitTranslator.kt          # implements core Translator
            │   ├── LanguageDetector.kt         # ML Kit language ID
            │   ├── Languages.kt                # engine language list and names
            │   └── ModelManager.kt             # download / delete language models
            ├── pipeline/                       # snapshots -> stabilizer -> scheduler; Live state
            ├── overlay/
            │   ├── OverlayWindow.kt            # the floating window, drag, text layout
            │   ├── OverlayController.kt        # Live state + OverlayModel -> window
            │   └── OverlayStyle.kt             # system caption style, app size/opacity
            ├── settings/
            │   └── SettingsRepository.kt       # DataStore: languages, overlay, positions
            ├── setup/
            │   └── SystemChecks.kt             # Live Caption / service checks, settings links
            └── ui/
                ├── MainActivity.kt             # tabs: Home, Settings, Debug (debug builds)
                ├── HomeScreen.kt               # checklist: Live Caption, service, languages, try it
                ├── SettingsScreen.kt
                └── LiveScreen.kt, RecordingsPanel.kt  # Debug tab
```

## Phases

Each phase ends with a check on the real phone. Do not start a phase until the
one before it passes.

- [x] **Phase 0 — Capture spike.** Throwaway debug build: an accessibility
  service that dumps the node tree of every `com.google.android.as` window and
  logs each text change with a timestamp to logcat (tag `FMT`) and a JSONL file.
  - Done when: caption text arrives in logcat while a video plays, and
    `docs/caption-window-notes.md` is filled in.
  - Record 5-10 minutes of Russian audio first, then one or two other
    languages, and save the files as test fixtures under
    `core/src/test/resources/fixtures/`. Everything after this depends on them.
  - Passed 2026-11-13: caption text arrives in logcat (`SNAP` lines) and
    JSONL; fixtures ru-01, en-01, tr-01 recorded; notes filled in.
  - Plan change for Phase 1: the caption node's content description is the
    live segment. In en-01 and tr-01 every rewrite stayed inside it, so
    "text minus description" is settled text. The stabilizer should commit
    on that and keep overlap alignment as a fallback (ru-01 has no
    description; front trims at ~2000+ chars; new window id after a 5-7 s
    pause starts a fresh transcript, but rotation keeps it). Sound tags can
    be inline (English) or on their own lines (Turkish) and are localized.
  - Phase 1 design inputs (measured 2026-11-13, not a plan yet): in
    continuous speech the description stays open for a long time. en-01
    median 2.9 s, p90 11 s, max 25 s, up to 480 chars. tr-01 median 6.3 s,
    max 40 s, up to 655 chars. So the stabilizer must not wait for the
    description to restart. Sentences inside it also need committing once
    they are old and stable enough. Rewrites inside it reach ~170 chars back
    (en). A Russian re-recording with `desc` (ru-02) would cover the main
    language pair.
  - Status 2026-11-13: first Russian recording done (`ru-01`, caption text
    arrives in logcat and JSONL). Findings in `caption-window-notes.md`; the
    text is the whole scrollback in one `captions_text` node. Still to do:
    English and Turkish recordings, then tick this phase.
  - Status 2026-11-12: debug APK builds; waiting for the on-device recording.
    Build: AGP 9.5.1 (built-in Kotlin), Kotlin 2.4.21, Gradle 9.9.1,
    compile/target SDK 37, applicationId `dev.livemediatranslator`.
    Decisions: keep the `packageNames` filter but also check the package of
    every event and window in code (the reference project has no filter);
    read on events and on a 1 s poll and tag each snapshot with its trigger;
    the JSONL snapshot line format lives in `:core` (`CaptionLog`) so the
    recordings replay directly as fixtures.
- [x] **Phase 1 — Stabilizer in `:core`.** Build `CaptionStabilizer`,
  `SentenceSegmenter` and `TranslationScheduler` test-first against the
  fixtures, with a fake translator.
  - Rules: ignore identical snapshots; align each new snapshot to what we
    already have, tolerating rewrites of the last few words; commit a sentence
    on end punctuation, on a pause of about 1.5 s, or past a word limit when
    the language has no punctuation; skip sound tags such as `[Music]`.
  - Done when: replaying every fixture yields each sentence exactly once, in
    order, with no duplicates and no lost words.
  - Model: `/model opus` + `/effort high` for this phase.
  - Passed 2026-11-13 (`StabilizerFixtureTest`): ru-01, en-01, tr-01 replay
    with 0 duplicated and 0 missing word runs against the offline
    reference (`replay/ReferenceTranscript`); 1 small edit in tr-01 (a
    word Live Caption rewrote after commit). `PipelineReplayTest`: every
    sentence translated exactly once, in order. Reports:
    `core/build/reports/stabilizer/<fixture>.txt`.
  - Chosen rules (`StabilizerConfig`): settled = text before the live
    segment (`desc`); inside it, words >= 40 chars from the end and
    unchanged 1.6 s; without `desc`, hold back the last 60 chars; pause
    1.5 s commits everything pending (1.0 s would cut 94 of 136 Russian
    sentences before their period arrives); word limit 25 (cut at the last
    comma). The end of the committed text is re-found by word keys, not
    char offsets.
  - Commit latency (last word changed -> committed), p50 / p90: ru-02 1.5 /
    2.7 s, en 1.9 / 2.3 s, tr 1.9 / 2.7 s, ru-01 (no `desc`) 3.6 / 4.7 s. The live tail
    covers this gap on screen, translated 400 ms after it settles.
  - Scheduler (`SchedulerConfig`): tail debounce 400 ms, max wait 1.5 s,
    last 3 lines kept, 500-entry cache; about 0.6-0.8 tail translations
    per second on the fixtures.
  - ru-02 (Russian with `desc`, added after the phase passed) confirms the
    `desc` path for the main pair: 0 duplicated / 0 missing runs, 2 small
    edits (0.4 %).
- [x] **Phase 2 — Translation.** `MlKitTranslator`, language identification,
  `ModelManager`. Translate committed sentences once and cache them;
  re-translate the live tail about 400 ms after it stops changing and at most
  every 1.5 s while speech continues; discard results that arrive after a
  newer request.
  - Done when: a debug screen shows Russian source and English side by side
    for a live video, with models downloaded from inside the app.
  - Status 2026-11-13: built, waiting for the phone test. Decisions:
    `INTERNET` (plus `ACCESS_NETWORK_STATE`, merged from ML Kit) is added
    only for model downloads the user starts; translation stays on the
    device. `MlKitTranslator` never downloads by itself. A missing model
    shows as an error. The source language comes from ML Kit language ID
    through `SourceLanguagePolicy` (:core), because the Live Caption
    dropdown can be wrong, with a manual override in settings. Wiring lives
    in a new `app/pipeline/` package (`CaptionPipeline`, `LiveState`).
    The debug APK is ~100 MB because of the ML Kit libraries and the
    bundled language-ID model.
  - Passed 2026-11-13 on the S23 (Russian vlog, ~2 min, recording
    `recordings/ru-03-raw.jsonl`): Live tab showed ru | en side by side,
    models downloaded in the app, 27 sentences translated once each, in
    order, no errors. ML Kit: first call ~3 s (model load), then 20-80 ms.
    Language stayed `ru`; two single `bg` guesses (0.62, 0.92) were
    ignored by the two-in-a-row rule.
  - Found on the phone: sentences reach the list in bursts, 4-10 s after
    their words first appear (Phase 1's 1.5-2.7 s measured from the last
    *rewrite* of a word, not its first appearance). In nonstop speech the
    live segment grew to 535 chars, so only the age rule commits, and any
    raw rewrite earlier in the text (e.g. a comma or capital added) resets
    the age of every word after it. Unpunctuated speech also waits for the
    25-word limit.
  - Fixed 2026-11-13, before Phase 3: word ages now survive rewrites of
    earlier words (matched by key, not raw prefix); a sentence end settles
    once the next word has appeared and the words are 1 s old; other words
    at 20 chars from the end; word limit 18. The scheduler shares a call in
    flight, so a sentence committed while its text is being translated as
    the tail is not sent twice. Visible latency (sentence fully on screen ->
    committed) p90 is now 1.9-2.3 s on all five fixtures, with 0 duplicated
    and 0 missing runs; `StabilizerFixtureTest` asserts p90 <= 3 s. This
    replaces the Phase 1 thresholds above (40 chars, 1.6 s, 25 words).
    Phone check passed (same video, `recordings/ru-04-raw.jsonl`): most
    sentences reach the list 1.2-1.6 s after they are fully on screen, one
    at a time; it reads better. Cost: Live Caption
    sometimes moves a period after we commit, and 18-word cuts split unpunctuated speech mid-phrase.
    No words lost or repeated. Revisit if fragments hurt translation.
  - ML Kit quality on colloquial Russian is weak, and some errors are Live
    Caption's own (misheard words); see the online-engine question below.
- [x] **Phase 3 — Overlay.** `TYPE_ACCESSIBILITY_OVERLAY` window with two or
  three roll-up lines, draggable, position remembered, hidden a few seconds
  after captions stop, text style from the system caption preferences.
  - Done when: translated captions float over YouTube in portrait, landscape
    and fullscreen, and over a DRM app such as Netflix.
  - Status 2026-11-13: built, waiting for the phone test. Decisions:
    translation only (source line is a Phase 4 setting); the box is 3 text
    lines high and shows the last two committed translations plus the
    tail's, flowing like the Live Caption box; it hides 5 s after the last
    change and at once when the caption window goes away
    (`OverlayModel`, :core, with a fixture replay); position is stored as
    screen fractions, one pair per orientation (defaults: portrait top 12 %,
    landscape top 5 %); style comes from the system caption preferences,
    with the background alpha capped at 70 % so it does not black out the
    video; while hidden the window takes no touches. Code in `app/overlay/`.
  - Passed on the phone 2026-11-13 (S23 Ultra, Android 17): YouTube in
    portrait, landscape and fullscreen, and a YouTube private window (screenshots
    blocked, so a secure window; Netflix itself not tried). Dragging and
    per-orientation positions work. Recording session-20261113-211240: Live
    Caption opens a new window on every rotation and the overlay follows it.
  - Change after the test: one sentence per line, older committed lines
    faded, box 4 lines high, because run-on text made it hard to see where
    you stopped reading.
  - Open, for Phase 5: once after a rotation the caption window was not
    reported for about 11 s while captions continued, so the overlay hid and
    one committed sentence was never shown.
  - Testing note: a Samsung Dual App copy of the app (Android user 95) has
    its own data and no service; install with `adb install --user 0`.
  - Second change after the test: only whole sentences are shown (the
    oldest are dropped until the rest fit) with a small gap before each.
  - Language fixes, confirmed on the phone 2026-11-14: Russian after an
    English opening passed through untranslated, and after the service was
    turned off and on no language was found for 2 minutes (short sentences
    never reached the 30-char sample). Now a confident sample in another
    script switches at once (same-script languages still need two samples),
    samples join the last 3 sentences plus the tail (`LanguageSampler`), and
    the last detected language seeds the policy when the service restarts.
- [x] **Phase 4 — Onboarding and settings.** Checklist screen that detects and
  deep-links each requirement: Live Caption on, accessibility service enabled
  (including the Android 13+ "allow restricted settings" step for sideloaded
  apps), language model downloaded. Settings: target language, font size,
  opacity, show source line.
  - Done when: someone who has never seen the app gets it working unaided.
  - Status 2026-11-14: built, waiting for the fresh-start test. Decisions:
    tabs Home / Settings, plus Debug only in debuggable builds; Home is a
    4-step checklist (`SetupChecklist`, :core) that collapses to a "Ready"
    card. Live Caption state is read from `odi_captions_enabled` in
    try/catch; if the app may not read it, the step counts as done once a
    caption window has been seen. The service step opens our service's own
    accessibility page and shows the restricted-settings hint on Android
    13+ when not installed from a store. Users pick "videos are in"
    languages; adding a language or changing the target downloads the
    models at once (about 30 MB each, any network). The default target is
    the device language if supported and left-to-right, else English.
    Overlay text size (75-200 % of the system caption size) and background
    opacity (default 70 %, replacing the fixed cap) are settings, plus
    "show original" (caption text under each translation). A missing model
    shows "<Language> not downloaded. Open Media Translator to add it." in
    the overlay and a download banner on Home.
  - Passed on the phone 2026-11-14 (fresh install: uninstall, Live Caption
    off, then followed only the screens). Changes from that test:
    - The permission is step 1 and Live Caption step 2: on One UI,
      switching an accessibility service on or off turns Live Caption off.
    - One UI 9 refuses `ACCESSIBILITY_DETAILS_SETTINGS` to normal apps
      (needs the system-only `OPEN_ACCESSIBILITY_DETAILS_SETTINGS`), and its
      only accessibility deep link is `/resetAccessibility`. The button opens
      Accessibility with "Installed apps" highlighted
      (`:settings:fragment_args_key` = `accessibility_installed_services`)
      and Home spells out the taps.
    - Language lists have a search box.
    - A missing model shows in the overlay under older lines while speech
      continues; tapping it downloads the model (about 20 s for Turkish).
    - Tapping the overlay opens a control bar like Live Caption's: language
      (Auto / fixed, cycling), A-/A+, Pin, app. A handle resizes the box in
      whole lines (2-8). Pinned, the box stays up through silence and while
      Live Caption hides. The bar closes after 5 s without a touch.
- [x] **Phase 5 — Hardening.** Second device brand, rotation, split screen,
  long sessions, battery. If the caption node is not found, the overlay says
  so instead of going blank.
  - Status 2026-11-14: built, waiting for the phone tests. Done:
    - The 11 s gap after a rotation: One UI dropped the caption window from
      getWindows() while it still sent events. The service now reads the box
      through the event source ("event-source" snapshots), and such a read
      keeps the window present for 2 s against the poll.
    - "Can't read Live Caption": each poll judges the layout (readable, the
      known "download language" prompt, unrecognised, none); `CaptureHealth`
      (:core) raises the notice after 3 s / 3 scans. The overlay and Home
      say so; the Debug tab can simulate it.
    - Battery: only the 3 event types Live Caption uses; poll every 1 s with
      a caption window up, else every 5 s; stabilizer and overlay ticks
      sleep while nothing is on screen or pending.
    - Long sessions: `LongSessionTest` replays every fixture 10 times
      (20 530 snapshots): state stays bounded (at most 405 words), the cache
      stays at its cap, and every round commits the same 414 sentences.
    - Second device: tried a Pixel 7 / Android 16 Play Store emulator
      (AVD `pixel36`). The app installs and the service binds,
      but Live Caption does not run there ("Model is not available"), so it
      cannot replace a real phone. Decision: the second-brand check moves to
      Phase 6 and needs a real non-Samsung phone with Live Caption. Details
      in docs/caption-window-notes.md.
  - Closed 2026-11-14 on the S23:
    - Rotation, split screen and the simulated "can't read Live Caption"
      notice worked on the phone (phase5-raw.jsonl). Short blanks on
      rotation are Live Caption itself rebuilding its window (no events,
      new window id, 6-7 s). One 7.7 s blank was ours: a known caption
      window kept sending events while neither the window list nor its
      nodes could be read; such a window now stays present (fixed after
      the test, not re-tested).
    - Battery, idle: 35 min with the service on and no video cost 2.6 s of
      CPU and about 0.14 mAh (batterystats, phase5-batterystats-idle.txt).
    - Decision: the 60-minute phone session was dropped as too long to run
      by hand; `LongSessionTest` (10 rounds of all fixtures) stands for it.
      Video battery was not measured.
    - Seen in batterystats: ML Kit's own datatransport job sent about 5 KB
      over Wi-Fi in 35 min (SDK usage logging; captions are translated on
      the device). To review before a store release (Phase 6).
- [ ] **Phase 6 — Later.** A second phone brand (real device; moved from
  Phase 5, the emulator has no Live Caption). Arabic and other targets with RTL overlay text,
  optional online engine, cover-the-original mode, Play Store, Android TV.
  - Arabic (and fa, he, ur) as targets: built (each overlay line takes its
    own direction); installed, not yet tried on the phone.
  - Added from use:
    - No overlay when the video's language is the target language.
    - 12 past sentences are kept, so a bigger box shows more history.
    - Caption reader on/off (Home card and a Quick Settings tile), for
      banking apps that refuse to run with an accessibility service on.
      Confirmed on the phone 2026-12-22 that such an app then
      opens. Turning the reader
      back on in one tap needs `pm grant ... WRITE_SECURE_SETTINGS`;
      without it the switch opens Accessibility settings.
    - Confirmed on the phone 2026-12-23: the reader turns back on and Live Caption
      stays on.
    - Not yet tried on the phone: history in a bigger box, hiding on an
      English video, Arabic, and history clearing on a language change.

## Limits and risks

- Source languages are capped by what Live Caption can transcribe on the phone.
- We depend on a private screen layout; a system update can break capture
  until `CaptionWindowLocator.kt` is adjusted.
- Sideloaded builds on Android 13+ need "allow restricted settings" before the
  accessibility toggle works.
- Expect the translation to trail the caption by roughly 0.5-1.5 s. Fragments
  translate poorly; on-device models are weaker than online Google Translate.
- We cannot hide the original caption box; the user can drag it aside.
- Out of scope for v1: phone-call captions, Android TV, saving transcripts.

## Reference projects

- https://github.com/b1aNaa/samsung-live-caption-translator — same capture
  idea (reads the `com.google.android.as` caption window via accessibility),
  Chinese target, MIT. Timing: translate 0.4-0.5 s after text settles, refresh
  about every 1.5 s during continuous speech. Read its source in Phase 0.
- https://github.com/SakiRinn/LiveCaptions-Translator — Windows equivalent;
  product design reference.
- https://github.com/kenj71737-afk/live-captiono — ML Kit translation and
  overlay wiring (own speech recognition).
- https://github.com/CodeDTX/android-tv-live-captions — overlay drawn as an
  accessibility window; roll-up caption track.

## Open questions

- Sideload only, or Play Store later?
- On-device translation only, or an online engine too?
- Translation alone, or with the original line above it?
