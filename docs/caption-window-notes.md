# Caption window notes (Phase 0 findings)

Fill this in from the Phase 0 debug build. One section per device / OS version.

## Reference: b1aNaa/samsung-live-caption-translator

Read at commit `fa04f77` (2026-11-09), MIT. How it finds the caption text:

- **Service config** (`res/xml/caption_a11y_service.xml`):
  `typeWindowStateChanged|typeWindowContentChanged`, `notificationTimeout=100`,
  `canRetrieveWindowContent=true`,
  `flagRetrieveInteractiveWindows|flagIncludeNotImportantViews`.
  It sets **no `packageNames` filter**. It drops events in code with
  `event.packageName != "com.google.android.as"`.
- **Finding the window:** it walks `AccessibilityService.getWindows()` and keeps
  every window whose `root.packageName == "com.google.android.as"`. It does not
  check the window type or the bounds.
- **Finding the text:** it uses **no view IDs and no class names**. It collects
  `node.text` from every node in the window, depth first, splits each on `\n`,
  trims, and drops blanks. Its comment says the caption window "carries the
  whole scrollback": it keeps only the last N lines (setting, default 2,
  range 1-5) as what is on screen now.
- **Trigger:** each matching event triggers a scan, plus a fallback poll every
  1 s "to catch the rare misses". An `AtomicBoolean` stops scans from
  overlapping. It compares the joined text with the previous text to detect
  a change.
- **Timing:** it translates after the text has been stable for the engine's
  debounce (0.4-0.5 s), or forces a translation 1.5 s after the first pending
  change. Only one request is in flight at a time.
- **Not covered:** how it handles rewrites inside a line, line wrap or the
  window being recreated.

What this means for our Phase 0 build:

- Keep the `packageNames` filter (CLAUDE.md rule). Still check the package
  of every event and window in code, because `getWindows()` returns windows
  of all apps.
- Log both event-driven scans and a 1 s poll (tagged `source`), so we can
  measure whether events alone are enough.
- Record every text node with its class, view ID and bounds, so we can decide
  between "last N lines of all text" and a specific node.
- Subscribe to all event types in the spike, and narrow them down once we see
  which ones fire.

## Phase 0 recording format

Each time the service connects, it starts a new file at
`files/captions/session-<yyyyMMdd-HHmmss>.jsonl`, with one JSON object per
line. Every line has `t` (wall clock, ms) and `up` (elapsedRealtime, ms).

| `type` | When | Fields |
| --- | --- | --- |
| `session` | service connected | device, build, ASI version, service flags |
| `window` | caption window first seen, or its type, bounds or layer changed | `win`, `windowType`, `layer`, `title`, `bounds`, `active`, `focused` |
| `windowGone` | a 1 s poll no longer finds the window | `win` |
| `tree` | full node dump: once when the window is first seen, again when its first text appears | `win`, `reason`, `nodes[]` (depth, path, class, id, text, desc, bounds, visible, liveRegion, flags) |
| `event` | every accessibility event from `com.google.android.as` | `event`, `cct` (content change types), `win`, `class`, `text` |
| `snapshot` | the window's joined text changed (`:core` `CaptionLog` format) | `win`, `trigger` (`event`/`poll`), `lines[]` |
| `nodes` | right after each snapshot | the text nodes behind it: path, class, id, bounds, text |

Logcat (tag `FMT`) gets the same records as one-line summaries:
`SESSION`, `WINDOW`, `TREE`, `EVENT`, `SNAP`, `WINDOW_GONE`.

## Samsung Galaxy S23 Ultra

| Item | Value |
| --- | --- |
| Model | SM-S918B |
| Android version | 17 (SDK 37) |
| One UI version | 9.0 (`ro.build.version.oneui=90000`) |
| Android System Intelligence version (com.google.android.as) | `C.9.playstore.oemfull.1009419057` (versionCode 17000039) |
| Caption window type (AccessibilityWindowInfo type) | `TYPE_SYSTEM`, layer 1, no title, never active or focused |
| Caption window bounds, portrait / landscape | Portrait: full width `[0,y][1080,y+h]`, h 272-664 px depending on box size. Landscape/fullscreen: about `[340,544][1977,1035]`. The box moves when dragged (bounds change, same window id). |
| Text node class name | `androidx.media3.ui.SubtitleView` (multiLine, important, no children) |
| Text node view ID (if any) | `com.google.android.as:id/captions_text` |
| Other nodes in the window (buttons, containers) | Root `captions_caption_layout` (desc "Live Caption") → `captions_box` → `captions_box_main_container` → `scrollview_holder` → `captions_scroll_view` (ScrollView) → `captions_text`; `resize_drag_bar`; `multilang_top_bar` with `asr_dropdown` Button (text "Russian (Russia)"), `caption_preferecne_button`, `multilang_top_bar_overflow_button`. Sometimes `download_detected_language_button` / `..._prompt_description` ("Download Polish (Poland) to get captions"). The top bar is missing when the box is collapsed (8-node tree). |
| Event types that fire on text change | `TYPE_WINDOW_CONTENT_CHANGED` from the SubtitleView with content change types 2 (TEXT) then 4 (CONTENT_DESCRIPTION), sometimes 5/6/7 combined; then `TYPE_VIEW_SCROLLED` + `WINDOW_CONTENT_CHANGED` (cct 1/5) from the ScrollView. `event.text` is empty. `TYPE_WINDOW_STATE_CHANGED` when the window appears. |
| Events per second while speech is continuous | 4/s median, 12/s max; text changes ~2/s (median 400 ms apart, p90 1.1 s). Events alone caught 639 of 640 changes; the 1 s poll caught 1. |
| Does the node expose full text or only the visible lines? | Full scrollback as one string, no `\n` in Russian/English speech (Turkish: `\n` around sound-tag lines, up to 11 lines), not just the visible lines. `contentDescription` of the same node holds the phrase being spoken now. |
| How many lines / characters are kept before old text scrolls away? | Russian: grows to ~1950-2010 chars; Turkish reached 2747 chars (with tag lines), so the limit is not a fixed char count. Then then whole sentences are dropped from the front (25-80 chars at a time, always ending at ". "). |
| Does text end with punctuation? (Russian, English, Turkish) | Russian: yes, `.` and `,` and rarely `!`; no `?` at all (questions end with `.`). Capital after `.` is reliable. English: `.` `?` `,` (27 / 11 / 22 in the last 1477 chars), no `!`. Turkish: `.` `?` `,`, sparse (long stretches without any). |
| Sound tags seen (e.g. [Music]) | None in ru-01. English: `[groaning]`, `[sighs]`, `[panting]`, lower-case in square brackets, inline inside the text and inside the live segment (`[groaning] That help it.`). Turkish: `[music]`, `[müzik]`, `[alkış]` (tags are localized, and both `[music]` and `[müzik]` appear), each **on its own line**. |

### Node tree dump

Window 74, portrait, first seen 50 s into ru-01:

```text
[0] RelativeLayout id=captions_caption_layout b=[0,274][1080,765] desc='Live Caption'
  [0.0] RelativeLayout id=captions_box b=[68,274][1012,765]
    [0.0.0] FrameLayout id=None b=[68,274][1012,573]
      [0.0.0.0] FrameLayout id=captions_box_frame_layout b=[79,285][1001,562]
      [0.0.0.1] RelativeLayout id=captions_box_main_container b=[79,285][1001,562]
        [0.0.0.1.0] RelativeLayout id=scrollview_holder b=[124,330][956,517]
          [0.0.0.1.0.0] ScrollView id=captions_scroll_view b=[124,330][956,467] focusable
            [0.0.0.1.0.0.0] androidx.media3.ui.SubtitleView id=captions_text b=[124,330][956,383] multiLine text="…" desc='…'
          [0.0.0.1.0.1] View id=resize_drag_bar b=[455,506][624,517]
    [0.0.1] ViewGroup id=multilang_top_bar b=[79,573][1001,754]
      [0.0.1.0] ViewGroup id=multilang_top_language_info_container
        [0.0.1.0.0] ViewGroup id=multilang_top_bar_asr_title_layout
          [0.0.1.0.0.0] Button id=asr_dropdown clickable text="Russian (Russia)"
      [0.0.1.1] LinearLayout id=icon_holder
        [0.0.1.1.0] ImageButton id=caption_preferecne_button desc='Launch caption preference page'
        [0.0.1.1.1] ImageButton id=multilang_top_bar_overflow_button desc='More settings'
```

(All ids are prefixed `com.google.android.as:id/`. `liveRegion` is 0 everywhere.)

### Observations

English (en-01, 2026-11-13, new build with `desc` recorded):

- **The content description is the live segment.** It is always a suffix
  of the text (397 of 397 snapshots) and restarts after each pause. **Every rewrite
  in the same window (122 of 122) stayed inside the previous snapshot's
  description.** So `text` minus `desc` is settled text that Live Caption
  will not change again. This may make most of the planned "align and
  tolerate rewrites" logic unnecessary; Phase 1 should verify it against all
  fixtures and keep alignment as a fallback.
- English rewrites inside the live segment go deeper than Russian: median
  ~17 chars, up to ~170 (punctuation flips back and forth).
- **A pause of ~5-7 s closes the box.** The window disappears and the next
  speech opens a **new window id with a fresh transcript** (text starts
  from empty). Rotation, in contrast, keeps the text (ru-01). So a new
  window id after a gap = new transcript; right after rotation = same
  transcript.
- When the box is collapsed (smaller, 8-node tree), the top bar with the
  language dropdown is missing; with the top bar it is 18 nodes and has an
  "Expressive Captions" button (`ec_toggle_button`) for English.
- The language picker (`language_picker_title`, `language_name` rows,
  `language_picker_done_button`) opens **inside the caption window**; while
  it is open `captions_text` is gone and the snapshot has no lines. Treat an
  empty snapshot as "no reading", not as "captions cleared".
- Android System Intelligence also owns the **Live Caption settings pages**
  (root `FrameLayout`, no id, nodes `title` / `summary`). The locator now
  accepts only windows rooted at `captions_caption_layout`.
- Two English models: `English (United States)` and `English (Australia)`
  (downloaded during this test). The dropdown text tells which one is
  active.

Russian with description (ru-02, 2026-11-13):

- **The live-segment rule holds for Russian too:** 118 of 118 in-window
  rewrites stayed inside the previous description; it was a suffix of the
  text in 471 of 471 snapshots.
- Russian sound tags are localized as well: `[музыка]`, `[аплодисменты]`,
  on their own lines as in Turkish.
- Casual speech: long stretches with few periods (the last 1325 chars had
  2), so the pause rule and the word limit matter in Russian too.
- The first box showed an English word before Russian speech
  started; it closed and the next box began fresh.
- Window 902 → 910 replaced the box after only 0.8 s, with the text
  carried over (like rotation, but without one).

Turkish (tr-01, 2026-11-13):

- **The live-segment rule held again:** every in-window rewrite (49 of 49)
  stayed inside the previous description; the description was a suffix of
  the text in 367 of 367 snapshots. It never contains a `\n`.
- **Sound tags are separate lines** (`[alkış]`, `[müzik]`, `[music]`),
  e.g. `[music]\n[alkış]\nMerhaba.\n[müzik]\nBugün ...`.
  A stabilizer must drop these lines, and the tag words differ by language.
- **Language auto-switch:** the dropdown said `English (Australia)` while
  Live Caption produced Turkish text. The dropdown is not a reliable source
  language, so ML Kit language ID (already in the plan) is needed.
- A 21 s gap (music only) closed the window; the next window started with
  the same `[music]` text. A 5.8 s pause later started a fresh transcript,
  as in English.

Russian (ru-01):

- **Use `captions_text` only.** Taking every text node, as the reference
  project does, mixes in "Russian (Russia)" and the "Download <language>"
  prompts. Phase 0 snapshots in ru-01 had this bug; the fixture was rebuilt
  from the node alone, and the locator now reads only that node.
- **Tail rewrites.** Live Caption rewrites the end of the text as it goes:
  punctuation and capitals move, words get
  corrected. Rewrites reach back 1-41 chars;
  most are under 16. Earlier text did not change.
- **Front trim.** Past ~2000 chars, whole leading sentences drop off. A
  stabilizer has to align by overlap, not by character offset.
- **Window id changes on rotation.** Portrait window 74; going landscape gave
  94, back to portrait 96, landscape 98. The text carries over to the new
  window unchanged, so a new window id is not a new transcript.
- **Window can disappear for a while.** 163-171 s: the window was gone for
  8 s and came back with the same id (collapsed box, 8-node tree).
- **Live Caption auto-detects language**: it offered to download Polish and
  Portuguese for a few seconds mid-video, even though the audio was Russian.
- `contentDescription` (the current phrase) may be a cheaper signal for the
  live tail in Phase 1. From the next build on, it is recorded in every
  `nodes` line (`desc`).
- The 1 s poll is not needed for text; keep it only to detect the window
  going away.
- `captionPackageVersion` logged as `unknown` (Android 11+ package
  visibility); fixed with a `<queries>` entry.

## Pixel emulator (Phase 5 second-device check, 2026-11-14)

- AVD `pixel36`: Pixel 7 profile, Android 16
  (API 36) Google Play x86_64 image, build BE2A.250530.026.D1, ASI
  B.0.playstore.pixel6.738427685.
- The PC (16 GB) cannot run it with 4 GB guest RAM: the kernel OOM killer
  stopped qemu. With 2 GB guest RAM it needs a host cap above 3 GB
  (`systemd-run --user --scope -p MemoryMax=4500M ...`); at 3 GB the cgroup
  killed it, but only it.
- Our app installs and the service binds (SESSION logged).
- **Live Caption does not run there.** `odi_captions_enabled=1` is accepted,
  but ASI logs "turnCaptionsOff() turning off captions because: Model is not
  available" and keeps CaptionsForegroundService disabled ("Models aren't
  available"). With no caption window, nothing can be read or translated.
- The YouTube app on the image refuses to play until it is updated through
  the Play Store (needs a Google sign-in); m.youtube.com in Chrome plays.
- Conclusion: the emulator cannot stand in for a second brand. The check
  needs a real non-Samsung phone with Live Caption.

## Fixtures recorded

| File | Language | Length | Notes |
| --- | --- | --- | --- |
| `ru-01-car-battery.jsonl` | Russian | ~6.5 min of captions (441 s session) | 632 snapshots; portrait, then ~1 min landscape/fullscreen; box dragged and resized several times; window ids 74/94/96/98 |
| `ru-02-sochi.jsonl` | Russian | ~5 min (338 s session) | 472 snapshots with `desc`; 4 windows; `[музыка]`, `[аплодисменты]` lines; sparse punctuation |
| `en-01-office.jsonl` | English (US / AU) | ~4 min (266 s session) | 398 snapshots with `desc`; 6 windows (293-320), new transcript after each ~6 s pause; sound tags `[sighs]`, `[panting]` |
| `tr-01-show.jsonl` | Turkish | ~4.5 min (329 s session) | 368 snapshots with `desc` (one empty: language picker open); multi-line text with `[alkış]` / `[müzik]` lines; up to 2747 chars |

The fixtures transcribe other people's videos, so they are kept out of the
repository.
