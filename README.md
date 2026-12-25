# Sahayogi Sathi

**Sahayogi Sathi** is a **learn-by-doing** Android assistant that teaches elderly users how to use their smartphone by:

1. Reading the live UI hierarchy on screen (app icons, buttons, text fields, labels, scrollable containers, bounding boxes).
2. Speaking clear, calm, step-by-step instructions aloud in **English** (for v1).
3. Drawing **non-blocking, blinking highlights and gesture animations** (swipe-up arrow, scroll indicator, pulsing ring) directly over other apps.
4. Driving the happy path with a **deterministic local Rule Engine** (fast, no API cost, predictable).
5. **Smart search autofill (priority):** when a target such as a contact is not visible, highlighting the search bar and typing the query for the user, then resuming guided teaching.
6. Calling an **LLM only when the user deviates**, which returns structured recovery guidance back to the Rule Engine path.
7. **"Do It For Me" mode (final milestone, low priority):** the app completes the whole task itself when the user asks.

## Primary demo scenario (guided mode)

Goal: *"I want to call my grandson Kevin on WhatsApp."*

| Step | Screen | What the app does and says |
| :--- | :--- | :--- |
| 1 | Home | Swipe-up animation: *"Swipe up from the bottom of the screen to open your apps."* |
| 2 | App drawer, WhatsApp not visible | Scroll-down animation: *"Scroll down a little more to find WhatsApp."* |
| 3 | App drawer, WhatsApp visible | Blinks the icon: *"Tap the green WhatsApp icon that is blinking."* |
| 4a | Chats, Kevin visible | Highlights the row: *"Tap on Kevin's name at the top of the list."* |
| 4b | Chats, Kevin not visible | *"Kevin isn't at the top, so I'll type his name in the search bar for you."* Autofills, then: *"Great! Now tap on Kevin's name."* |
| 5 | Kevin's chat | Highlights video call: *"Now tap the video call button at the top right to call Kevin."* |

### Deviation recovery

If at step 3 the user opens **Facebook** (`com.facebook.katana`), the Rule Engine pauses and the LLM sees the screen tree and goal. It highlights Back and says: *"You opened Facebook by mistake. Tap the back button at the bottom right to go back, then we will open WhatsApp."* The Rule Engine then resumes.

### Auto-complete mode (Milestone 6, not built yet)

*"Call my grandson Kevin on WhatsApp and do it yourself."* The app narrates briefly while it scrolls, taps and types on its own. It announces each action, confirms before sensitive ones, and always shows a Stop button.

## Status

Milestones 1–5 are built: overlay and permissions, screen reading and speech, rule engine and autofill, LLM recovery, voice goal input. Current work is cleanup and UI polish.

## Stack

Kotlin, Jetpack Compose (Material 3), AccessibilityService, Android TextToSpeech and SpeechRecognizer, OkHttp, Gemini or an OpenAI-compatible API.

## Target device

Poco M2, Android 11, MIUI 12.5.7, 1080 x 2340. `minSdk 26`, `targetSdk 30`.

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
- Support both 3-button and gesture navigation using window insets.
- Autofill: click the search icon if needed, wait for the field, use `ACTION_SET_TEXT`, fall back to clipboard paste.
- Speech rate is `0.85f` for clarity.

## Setup

1. Add `LLM_API_KEY=your_key` to `local.properties`. Never commit it.
2. Connect the phone with USB debugging on.
3. Run `./gradlew installDebug`.
4. In the app, grant: Accessibility, Display over other apps, Microphone, MIUI pop-up windows while in background, Autostart, and Battery "No restrictions".

## Project layout (target after cleanup)

```
com/sahayogisathi/
├── MainActivity.kt
├── ui/             Home, Settings, Theme
├── accessibility/  Service, UiTreeSerializer, ActionExecutor
├── engine/         Orchestrator, RuleEngine, IntentParser, DeviationDetector
├── llm/            LlmRecoveryClient
├── overlay/        OverlayManager, GuidanceOverlayView
├── speech/         TtsManager, SttManager
└── model/          Data classes
```

## Code rules

- Keep it minimal. No new layers or dependencies without a clear need.
- Read element positions from the node tree; never hardcode in-app coordinates.
- Highlight overlays stay non-touchable and non-focusable. A Stop control uses its own small window.
- Call the LLM only on deviation.
- UI strings go in `strings.xml`.

## UI rules

- Settings icon at top right.
- Home: status card, large mic button, text input, preset chips.
- Settings: permission checklist with icons and status.
- Text 20sp or larger, touch targets 56dp or larger, high contrast.

## Roadmap

- Auto-complete "do it for me" mode, with confirmation and a Stop button.
- Nepali voice and text.