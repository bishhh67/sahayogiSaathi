# Sahayogi Sathi

**Sahayogi Sathi** is a **learn-by-doing** Android assistant that guides users through smartphone tasks with spoken instructions, accessibility-based screen reading, and visual overlays. The Home screen provides voice goal input, an editable contact field, quick-pick contacts, and a setup status card; Settings provides a permission checklist.

The guidance flow reads the visible UI hierarchy, speaks calm step-by-step instructions, highlights relevant controls, and follows a deterministic local rule engine. The Activity and foreground voice service share one reference-counted TTS engine; it caches the best-quality installed offline Nepali and English voices and selects between them for each utterance. Replacing active speech stops the old utterance and waits 200 ms before speaking the latest instruction, so stale instructions do not queue. An LLM is used for deviation recovery and, only when local speech/contact matching or a confirmation is unclear, to correct speech-recognition alternatives. Speech correction sends only the recognized text alternatives; contacts, phone numbers, recent picks, and saved relation names stay on the device. Requests time out after about three seconds and fall back to local behavior. If no API key is configured or a request fails, the app continues with local fallback guidance.

## Family relation memory

The always-on voice parser recognizes common Nepali, English, and Romanized family terms locally, including छोरा, छोरी, नाति, नातिनी, बुहारी, दाइ, भाइ, दिदी, and बहिनी. On first use it asks for the person's name, matches speech alternatives against on-device contacts, offers up to three choices when needed, and asks for confirmation before starting guided calling. Later requests reuse saved names but still ask which person when a relation has multiple contacts and always confirm before guidance. Saved relation labels and display names are stored only in app-private preferences; phone numbers and saved relations are never sent to the LLM. The strict speech-correction JSON includes a canonical `relation` value, but the request still contains only the current recognition alternatives. Settings can correct a saved name or relation or forget it; saying “यो होइन” removes that mapping and asks for the correct name. Relation questions use an installed offline Nepali voice when available; otherwise the app shows install instructions and the English question in the foreground notification and speaks the English fallback.

## On-device contact matching

When a spoken name is matched against saved contacts, the app requests Contacts permission on demand and reads phone contacts locally, caching a dictionary of display, first, middle, last, and nickname tokens. Records sharing a normalized phone number or a case/space-normalized name are merged, retaining their distinct numbers and name fields. Matching evaluates all speech recognition alternatives by both spelling and sound (`v`/`b`, `sh`/`s`, `t`/`d`, `o`/`ou`/`au`, and extra `r` after a vowel), and still offers a strong first-name match when the surname is weak. A single likely match opens a confirmation prompt (*"Do you want to call X?"*) that waits for TTS to finish before listening for English or Nepali yes/negative voice replies (checking negatives first, blinking the Yes button and starting guided mode on yes, retrying once on silence or unclear speech before waiting for a tap, and keeping the Yes/No buttons active). Ambiguous matches show up to three close choices that can be selected by name or ordinal. The Home screen displays up to three recently confirmed contacts as quick picks (newest first, deduplicated, stored locally on the phone, and hidden until a contact is confirmed); tapping one opens the same confirmation flow. Users can also type a name or use Android's system contact picker as a manual fallback. Contact records, recent quick picks, and candidate lists stay on the device; only the confirmed display name is used by the existing guided-call flow. If permission is declined, spoken-name and manual-entry behavior remain available.

Debug builds log guidance timing under `SathiAccessibility`, `SathiOrchestrator`, `SathiTts`, and `SathiLlmRecovery`: accessibility screen event/capture, snapshot receipt, rule evaluation/decision, `speak()` request, speech start/end/stop, TTS initialization and selected offline voice quality, and LLM call start/end/duration. Existing voice/contact timings remain under `SathiSpeech`, `SathiContacts`, and `SahayogiMain`. These diagnostics omit utterance text, contact names, UI text, and contact records. Android's `VolumeShaper` controls only audio from an `AudioTrack` or `MediaPlayer`; Android TTS does not expose its output track, so an in-place fade is not available without replacing the playback stack. The foreground notification explains how to install voice data when no offline voice is available or the best installed voice is low quality. Device timing is required to verify the under-one-second speech-start target.

## Primary demo scenario (guided mode)

Goal: *"I want to call my grandson Kevin on WhatsApp."*

| Step | Screen | What the app does and says |
| :--- | :--- | :--- |
| 1 | Home | Swipe-up animation: *"Swipe up from the bottom of the screen to open your apps."* |
| 2 | App drawer or home-screen pages, WhatsApp not visible | The app checks scroll actions and visible labels, then shows the appropriate swipe direction to find WhatsApp. |
| 3 | App drawer, WhatsApp visible | Blinks the icon: *"Tap the green WhatsApp icon that is blinking."* |
| 4a | Chats, Kevin visible | Highlights the row: *"Tap on Kevin's name at the top of the list."* |
| 4b | Chats, Kevin not visible | *"Kevin isn't at the top, so I'll type his name in the search bar for you."* Re-finds and clears the live search field, tries `ACTION_SET_TEXT`, then verified clipboard paste if needed; asks for manual typing only when filling cannot be verified. On success: *"Great! Now tap on Kevin's name."* |
| 5 | Kevin's chat | Highlights video call: *"Now tap the video call button at the top right to call Kevin."* |

### Deviation recovery

If at step 3 the user opens **Facebook** (`com.facebook.katana`), the Rule Engine pauses and the LLM sees the screen tree and goal. Back guidance adapts to the current navigation mode: it highlights the system Back button when its bounds are accessible, otherwise shows a navigation-bar hint; gesture navigation gets a left-edge swipe animation. The Rule Engine then resumes.

### System panel pause

The accessibility service checks interactive system windows for a wide notification or quick-settings panel. When a full-width panel covers a substantial part of the display, guidance pauses, any step highlight is replaced by an animated upward swipe arrow rendered with the non-touchable accessibility overlay, and the app explains how to close the panel. A small heads-up notification does not meet the panel-size threshold. Closing the panel removes the swipe arrow and triggers a fresh screen capture so the current guide step can resume.

### Auto-complete mode (Milestone 6, not built yet)

*"Call my grandson Kevin on WhatsApp and do it yourself."* The app narrates briefly while it scrolls, taps and types on its own. It announces each action, confirms before sensitive ones, and always shows a Stop button.

## Current status

The app includes the Home and Settings screens, accessibility guidance, speech input/output, on-device contact matching with phonetic/dictionary matching, voice confirmation, recent confirmed quick picks, family relation memory, the local rule engine, and LLM-based deviation recovery. The latest debug build succeeds and 104 local unit tests pass. The family-relation flow and the new smooth-speech behavior have not yet been verified end-to-end on a phone; previous device smoke tests covered other UI and speech-recognition behavior. During manual UI smoke tests, stop before the final WhatsApp video-call action; do not place a real call.

## Stack

Kotlin, Jetpack Compose (Material 3), Android AccessibilityService, TextToSpeech and SpeechRecognizer, `HttpURLConnection`, and the Gemini or OpenAI-compatible REST API.

## Build configuration and device check

| Setting | Version |
| :--- | :--- |
| Gradle | 9.6.0 |
| Android Gradle Plugin | 9.5.3 |
| Kotlin | 2.2.10 |
| Compose BOM | 2026.02.01 |
| Compile SDK | 37 |
| Minimum SDK | 30 |
| Target SDK | 36 |
| Java compatibility | 11 |

UI checks used a vivo V2352 running Android 16 (720 x 1608). The previously documented Poco M2 / Android 11 target was not tested in this session.

## Data contracts

Never send raw XML to the LLM. Send only visible, meaningful nodes:

```json
{"packageName":"com.whatsapp","screenWidth":1080,"screenHeight":2340,
 "nodes":[{"id":1,"text":"Kevin","desc":"","class":"TextView","clickable":true,"editable":false,"bounds":[180,320,960,440]}]}
```

The LLM must reply with strict JSON:

```json
{"status":"RECOVER | RESUME_RULE | DONE | CANNOT_HELP",
 "speak":"You opened Facebook by mistake. Tap the back button to go back.",
 "overlayType":"HIGHLIGHT_RECT | SWIPE_UP | SCROLL_DOWN | NONE",
 "targetNodeId":null,
 "fallbackBounds":[760,2190,980,2320],
 "autofillText":null,
 "reason":"Foreground package does not match com.whatsapp"}
```

`targetNodeId` resolves to bounds from the current snapshot; otherwise use `fallbackBounds`. If `autofillText` is set, fill the highlighted search field.

## Android and MIUI requirements

- Overlays use `TYPE_ACCESSIBILITY_OVERLAY` (preferred) or `TYPE_APPLICATION_OVERLAY`, with `FLAG_NOT_FOCUSABLE`, `FLAG_NOT_TOUCHABLE`, `FLAG_LAYOUT_IN_SCREEN` and `PixelFormat.TRANSLUCENT`.
- Declare `<queries>` for WhatsApp and Facebook.
- Detect and re-check navigation mode at runtime; use the system Back bounds when accessible and gesture guidance for gesture navigation.
- Autofill: re-find the live search field on every attempt, clear existing text, try `ACTION_SET_TEXT`, then select-all plus clipboard `ACTION_PASTE`; verify the exact query before continuing.
- Speech rate is `1.1f` for Nepali and `0.98f` for English; verify clarity and timing on the target phone.

## Setup

1. Optionally add `LLM_API_KEY=your_key` to `local.properties` for remote deviation recovery. Never commit it. `LLM_PROVIDER`, `LLM_MODEL`, and `LLM_BASE_URL` can override the defaults; the default provider is Gemini and the default model is `gemini-3.5-flash-lite`.
2. Connect the phone with USB debugging on.
3. Run `./gradlew installDebug`.
4. In the app, grant: Accessibility, Display over other apps, Microphone, MIUI pop-up windows while in background, Autostart, and Battery "No restrictions".

## Project layout

```
app/src/main/java/com/example/sahayogi_sathi/
├── MainActivity.kt
├── accessibility/  Accessibility service, UI tree serializer, action executor, panel/nav detectors
├── contacts/       Device contact matching, deduplication, and recent confirmed quick picks
├── engine/         Guide orchestrator, rule engine, deviation detector
├── llm/            Recovery prompt and API client
├── model/          Task flow, UI snapshots, recovery actions
├── overlay/        Overlay manager and guidance view
├── speech/         Text-to-speech and speech recognition
├── ui/             Home, Settings, and theme
└── utils/          MIUI permission helpers
```

## Code rules

- Keep it minimal. No new layers or dependencies without a clear need.
- Read element positions from the node tree; never hardcode in-app coordinates.
- Highlight overlays stay non-touchable and non-focusable. A Stop control uses its own small window.
- Call the LLM only on deviation recovery or uncertain speech correction.
- UI strings go in `strings.xml`.

## UI rules

- Settings icon at top right.
- Home: status card, large mic button, text input, recent quick-pick chips (hidden when none confirmed yet).
- Settings: permission checklist with icons and status.
- Text 20sp or larger, touch targets 56dp or larger, high contrast.

## Roadmap

- Future ideas, not part of the current build: automatic task completion and Nepali voice/text.
