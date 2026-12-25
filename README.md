# Sahayogi Sathi — Engineering & Build Specification (for Google Antigravity)

> **Purpose:** This document is the single source of truth for building **Sahayogi Sathi**, an Android digital-literacy and guided-assistance app for elderly users. It defines the target device constraints, architecture, core modules, rule engine, smart search autofill, LLM deviation-recovery contract, auto-task-completion mode, and phased implementation plan.

## 1. Project Overview

**Sahayogi Sathi** is a **learn-by-doing** Android assistant that teaches elderly users how to use their smartphone by:

1. Reading the live UI hierarchy on screen (app icons, buttons, text fields, labels, scrollable containers, bounding boxes).
2. Speaking clear, calm, step-by-step instructions aloud in **English** (for v1).
3. Drawing **non-blocking, blinking visual highlights and gesture animations** (e.g., swipe-up arrow, scroll indicator, pulsing ring around an icon) directly over other apps.
4. Driving the happy path with a **deterministic local Rule Engine** (fast, zero API cost, predictable).
5. **Smart Search Bar Autofill (Priority):** When a target item (like a contact) is not immediately visible on screen, highlighting the search bar and automatically typing the search query into it so the user doesn't struggle with the tiny keyboard, then immediately resuming guided teaching.
6. Escalating to an **LLM API only when the user deviates** from the expected step (e.g., tapping Facebook instead of WhatsApp), returning structured recovery guidance to steer the user back onto the Rule Engine path.
7. **Auto Task Completion / "Do It For Me" Mode (Final Milestone — Low Priority):** Allowing the user to opt out of learning for a request (e.g., *"Call my grandson Kevin on WhatsApp and do it yourself"*) so the app executes the full sequence of scrolls, taps, and inputs automatically.

### Primary Reference Scenario (MVP Demo Flow — Guided Mode)

* **User voice/text goal:** *"I want to call my grandson Kevin on WhatsApp."*
* **Step 1 (Home Screen):** Show swipe-up animation; speak *"Swipe up from the bottom of the screen to open your apps."*
* **Step 2 (App Drawer - Scrolling):** If WhatsApp is not visible in the UI tree, show scroll-down animation; speak *"Scroll down a little more to find WhatsApp."*
* **Step 3 (App Drawer - WhatsApp Visible):** Blink/highlight the WhatsApp icon bounding box; speak *"Tap the green WhatsApp icon that is blinking."*
* **Step 4a (WhatsApp Chats List — Contact Visible at Top):** If `"Kevin"` is already visible in the UI tree, highlight the chat row; speak *"Tap on Kevin's name at the top of the list."*
* **Step 4b (WhatsApp Chats List — Contact Not Visible / Search Autofill):** If `"Kevin"` is **not** visible, locate and highlight the WhatsApp search bar, speak *"Kevin isn't at the top, so I'll type his name in the search bar for you,"* and **autofill** `"Kevin"` using `AccessibilityNodeInfo.ACTION_SET_TEXT` (with clipboard/focus fallback). Once `"Kevin"` appears in the filtered results, highlight his chat row and resume teaching: *"Great! Now tap on Kevin's name."*
* **Step 5 (WhatsApp Chat Screen):** Locate the video call icon; highlight it; speak *"Now tap the video call button at the top right to call Kevin."*

### Deviation Recovery Example

If at Step 3 the user taps **Facebook**, detect the unexpected foreground package (`com.facebook.katana`). The Rule Engine pauses and invokes the **LLM Recovery Module**, which sees the current screen tree + goal, and returns a recovery instruction: highlight the bottom-right Android Back button and speak *"You opened Facebook by mistake. Tap the back button at the bottom right to go back, then we will open WhatsApp."* Once back on the launcher/app drawer, resume the Rule Engine.

### Auto Task Completion Example (Milestone 6 — Post-MVP)

* **User voice/text goal:** *"Call my grandson Kevin on WhatsApp and do it yourself."*
* **Mode:** `AUTO_COMPLETE` (detected by intent phrases like *"do it yourself"*, *"do it for me"*, or an explicit toggle/button).
* **Behavior:** Instead of waiting for the user to tap, the app still narrates briefly (*"Okay, I'm opening WhatsApp and calling Kevin for you"*) while programmatically scrolling the app drawer, clicking WhatsApp, autofilling/searching `"Kevin"` if needed, tapping his chat, and tapping the video call button step by step.

## 2. Target Hardware & Software Constraints (CRITICAL)

All technical decisions, permissions, and UI dimensions MUST be compatible with this exact test device:

| Parameter | Specification |
| :--- | :--- |
| **Device** | Poco M2 (`shiva` / `M2004J19PI`) |
| **Chipset / RAM / Storage** | MediaTek Helio G80 / 6 GB RAM / 128 GB Storage |
| **Display** | 6.53" IPS LCD, `1080 x 2340` pixels (~395 ppi), 20:9 aspect ratio |
| **OS / Skin** | Android 11 (`RP1A.200720.011`) with **MIUI Global 12.5.7 Stable** (`V12.5.7.0.RJRINXM`) |
| **minSdk / targetSdk** | `minSdk = 26`, `targetSdk = 30` (Android 11) for reliable overlay/accessibility behavior without Android 12+ untrusted-touch restrictions |
| **Language** | English only for v1 (keep strings/prompts externalized in `strings.xml` and JSON for future localization) |

### MIUI 12.5.7 & Android 11 Implementation Requirements

1. **Touch-Pass-Through Overlays:** Use `WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY` (preferred, tied to the Accessibility Service) or `TYPE_APPLICATION_OVERLAY` with:
   * `FLAG_NOT_FOCUSABLE`
   * `FLAG_NOT_TOUCHABLE`
   * `FLAG_LAYOUT_IN_SCREEN`
   * `PixelFormat.TRANSLUCENT`
   This guarantees highlights and animations **never block the elderly user's taps** from reaching the app underneath.
2. **MIUI Special Permissions Checklist Screen:** Build an in-app onboarding/setup screen that checks and links the user directly to:
   * **Accessibility Service** (`Settings.ACTION_ACCESSIBILITY_SETTINGS`)
   * **Display over other apps** (`Settings.ACTION_MANAGE_OVERLAY_PERMISSION`)
   * **MIUI "Display pop-up windows while running in the background"** (deep-link via `miui.intent.action.APP_PERM_EDITOR`)
   * **MIUI Autostart** & **Battery Saver -> No restrictions** (to prevent MIUI from killing the Accessibility Service)
3. **Package Visibility (Android 11 `<queries>`):** Declare `<queries>` in `AndroidManifest.xml` (or `QUERY_ALL_PACKAGES` if needed) so the app can identify installed apps like WhatsApp (`com.whatsapp`) and Facebook (`com.facebook.katana`).
4. **Navigation Bar Awareness:** Account for both **3-button navigation** (Back button on the lower-right on MIUI default) and **gesture navigation** by reading window insets / screen bounds dynamically instead of hardcoding pixels.
5. **Search Bar Autofill Compatibility:** Use `AccessibilityNodeInfo.ACTION_SET_TEXT` with `ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE` on editable nodes (`isEditable == true`). If the search button must be tapped first to expand the `EditText` (as in WhatsApp), perform `ACTION_CLICK` on the search icon/bar, wait briefly for the input node to appear, then call `ACTION_SET_TEXT`. Keep a clipboard (`ClipboardManager`) + `ACTION_PASTE` fallback if an app rejects `ACTION_SET_TEXT`.

## 3. Recommended Tech Stack

* **Language:** Kotlin (100%)
* **UI Framework (App & Setup Screens):** Jetpack Compose + Material 3 (high contrast, large typography >= 20sp, large touch targets >= 56dp for elderly accessibility)
* **Overlay Rendering:** Custom Android `View` using `Canvas` + `ValueAnimator` (pulse/blink ring, directional swipe arrow, fade/scale animation) attached via `WindowManager`
* **Screen Reading & Actions:** `AccessibilityService` (`TYPE_WINDOW_STATE_CHANGED`, `TYPE_WINDOW_CONTENT_CHANGED`, `TYPE_VIEW_SCROLLED`), `ACTION_SET_TEXT`, `ACTION_CLICK`, `ACTION_SCROLL_FORWARD` / `dispatchGesture()`
* **Voice Output (TTS):** Android built-in `TextToSpeech` (English US/GB, configurable slower speech rate `0.85f` for elderly clarity)
* **Voice Input (STT - optional toggle in v1):** Android `SpeechRecognizer` with a simple text-input fallback button for quiet/fast testing on the Poco M2
* **Networking (LLM API):** `OkHttp` + `kotlinx.serialization` calling an OpenAI-compatible or Gemini REST endpoint (API key stored in `local.properties` / `BuildConfig`, never hardcoded in Git)
* **State Management:** Kotlin Coroutines + `StateFlow`

## 4. System Architecture & Module Layout

```
app/src/main/java/com/sahayogisathi/
├── MainActivity.kt                  # Onboarding, permission checklist, goal input (Voice/Text), Mode toggle, Start/Stop
├── model/
│   ├── UiNodeSnapshot.kt            # Flattened screen node (text, contentDesc, className, pkg, bounds, clickable, editable)
│   ├── GuideStep.kt                 # Single step definition (targetMatcher, instructionText, overlayType, actionType)
│   ├── TaskFlow.kt                  # Complete flow (e.g., whatsapp_video_call) + ExecutionMode (GUIDED | AUTO_COMPLETE)
│   └── RecoveryAction.kt            # Structured JSON returned by LLM on deviation
├── accessibility/
│   ├── SathiAccessibilityService.kt # Core service: reads UI tree, emits screen snapshots, exposes action hooks
│   ├── UiTreeSerializer.kt          # Trims & compresses AccessibilityNodeInfo into lightweight JSON for LLM/rules
│   └── AccessibilityActionExecutor.kt # Performs ACTION_SET_TEXT (autofill), and later Milestone 6 click/scroll/gesture
├── engine/
│   ├── GuideOrchestrator.kt         # Central state machine coordinating Rule Engine, Autofill, Overlay, TTS, LLM & Auto-Mode
│   ├── RuleEngine.kt                # Deterministic matcher for happy-path steps (with conditional branches like search autofill)
│   ├── IntentParser.kt              # Lightweight parser distinguishing GUIDED vs AUTO_COMPLETE intent + parameters (e.g., "Kevin")
│   └── DeviationDetector.kt         # Detects wrong foreground app, unexpected screen, or timeout/stuck state
├── llm/
│   ├── LlmRecoveryClient.kt         # Calls LLM API only on deviation; parses strict RecoveryAction JSON
│   └── RecoveryPromptBuilder.kt     # Builds concise system + user prompt with screen state & goal
├── overlay/
│   ├── OverlayManager.kt            # Adds/updates/removes non-touchable overlay window via WindowManager
│   └── GuidanceOverlayView.kt       # Custom Canvas drawing blinking highlight rings & animated swipe arrows
├── speech/
│   ├── TtsManager.kt                # Android TextToSpeech wrapper (queue flush, slower speech rate, callbacks)
│   └── SttManager.kt                # Optional SpeechRecognizer wrapper for spoken English goals
└── utils/
    └── MiuiPermissionHelper.kt      # Checks & opens MIUI 12.5 Autostart, Pop-up, Battery, and Overlay settings
```

## 5. Data Contracts

### 5.1 Simplified UI Node (`UiNodeSnapshot`)

Never send raw verbose XML to the LLM. Flatten `AccessibilityNodeInfo` to only visible, meaningful nodes:

```json
{
  "packageName": "com.whatsapp",
  "screenWidth": 1080,
  "screenHeight": 2340,
  "nodes": [
    {
      "id": 1,
      "text": "Kevin",
      "desc": "",
      "class": "TextView",
      "clickable": true,
      "editable": false,
      "bounds": [180, 320, 960, 440]
    }
  ]
}
```

### 5.2 LLM Recovery Response (`RecoveryAction`)

When the user deviates, the LLM **must** respond with strict JSON matching:

```json
{
  "status": "RECOVER | RESUME_RULE | DONE | CANNOT_HELP",
  "speak": "You opened Facebook by mistake. Tap the back button at the bottom right to go back.",
  "overlayType": "HIGHLIGHT_RECT | SWIPE_UP | SCROLL_DOWN | NONE",
  "targetNodeId": null,
  "fallbackBounds": [760, 2190, 980, 2320],
  "autofillText": null,
  "reason": "Foreground package com.facebook.katana does not match expected com.whatsapp"
}
```

*If `targetNodeId` is provided, resolve its exact pixel bounds from the current `UiNodeSnapshot`. Otherwise use `fallbackBounds` (e.g., for the system Back button on 3-button nav). If `autofillText` is non-null, highlight the target search field and fill it via `AccessibilityActionExecutor`.*

## 6. Build Plan (Phased Milestones for Antigravity)

Build and verify sequentially on the Poco M2:

### Milestone 1: Skeleton, Permissions & Overlay Proof-of-Concept

* Create Android project (`minSdk 26`, `targetSdk 30`), Jetpack Compose setup screen.
* Implement `MiuiPermissionHelper` + status indicators (Accessibility, Overlay, Pop-up, Battery).
* Implement `OverlayManager` + `GuidanceOverlayView` with a **Test Blinking Highlight** and **Test Swipe-Up Arrow** button so we can verify touch pass-through on MIUI 12.5.7.

### Milestone 2: Accessibility Tree Reader & TTS

* Implement `SathiAccessibilityService` with `UiTreeSerializer` (capture `packageName`, visible text, `contentDescription`, `isClickable`, `isEditable`, `getBoundsInScreen`).
* Log simplified JSON snapshot to Logcat (and a debug toggle in the app UI).
* Implement `TtsManager` with slower English speech (`0.85f` rate) and a test speak button.

### Milestone 3: Rule Engine & Smart Search Bar Autofill (Priority)

* Implement `RuleEngine` + `GuideOrchestrator` with the **WhatsApp Video Call** flow (`flows/whatsapp_video_call.json`, parameterized by contact name e.g., `"Kevin"`).
* Wire screen events -> Rule Engine -> `OverlayManager` + `TtsManager`.
* Implement `AccessibilityActionExecutor.autofillSearchBar(node, query)` using `ACTION_SET_TEXT` (with click-to-expand and clipboard `ACTION_PASTE` fallback).
* Handle the complete guided path:
  * Step 1 (Home -> Swipe Up)
  * Step 2 (App Drawer -> Scroll Down until WhatsApp bounds exist)
  * Step 3 (Highlight WhatsApp)
  * Step 4a (If `"Kevin"` is visible at the top -> Highlight `"Kevin"`)
  * Step 4b (If `"Kevin"` is **not** visible -> Highlight WhatsApp search bar, autofill `"Kevin"`, wait for filtered results, highlight `"Kevin"`, and **continue teaching**)
  * Step 5 (Highlight Video Call button).

### Milestone 4: Deviation Detection & LLM Recovery

* Implement `DeviationDetector` (triggers when foreground package != expected package for the current step, or when user lands on an unexpected screen).
* Implement `LlmRecoveryClient` using `BuildConfig.LLM_API_KEY` (support Gemini API or OpenAI-compatible endpoint via a single config interface).
* On deviation: pause Rule Engine -> send `UiNodeSnapshot` + `goal` + `expectedStep` -> parse `RecoveryAction` -> show highlight/animation + speak recovery instruction -> automatically resume Rule Engine when back on the expected package/screen.

### Milestone 5: Voice Goal Input & Elderly-Friendly Polish

* Add simple one-tap **Speak** button (`SttManager`) on the main screen plus quick-select preset chips (e.g., *"Call Kevin on WhatsApp"*) for fast demos.
* Add a floating minimal **Stop / Repeat** pill control (optional) so the user can always exit guidance safely.
* Test end-to-end on the **Poco M2 (MIUI 12.5.7)** for: happy path, search-bar autofill when Kevin isn't at the top, accidental Facebook tap recovery, and MIUI background stability.

### Milestone 6: Auto Task Completion / "Do It For Me" Mode (Final — Low Priority)

> **Important:** Start this milestone **only after Milestones 1–5 are working reliably** on the Poco M2.

* Add `ExecutionMode.AUTO_COMPLETE` alongside `ExecutionMode.GUIDED` in `TaskFlow` and `GuideOrchestrator`.
* Detect opt-out phrases in `IntentParser` (e.g., *"Call my grandson Kevin in WhatsApp and do it yourself"*, *"do it for me"*) and provide a clear optional toggle on the main screen.
* Extend `AccessibilityActionExecutor` with programmatic step execution:
  * `performClick(node)` (fallback: `dispatchGesture` tap at node center bounds)
  * `performSwipeUp()` / `performScrollDown()` via `ACTION_SCROLL_FORWARD` or `dispatchGesture`
  * Reuse `autofillSearchBar(node, query)` from Milestone 3.
* Add **safety guardrails**:
  * Always speak what action is about to be performed before executing it.
  * Require explicit confirmation before irreversible/sensitive actions (e.g., payments, deleting data, sending messages to unknown contacts).
  * Keep a visible floating **Stop / Cancel** button active throughout `AUTO_COMPLETE` execution so the user can halt the app at any instant.

## 7. Instructions for Antigravity

1. **Start with Milestone 1 only** and verify it compiles cleanly before moving to Milestone 2.
2. **Never hardcode screen coordinates** for UI elements inside apps—always read them dynamically from `AccessibilityNodeInfo.getBoundsInScreen()`.
3. **Always ensure overlay windows are non-touchable (`FLAG_NOT_TOUCHABLE`)** so the user can tap icons underneath the blinking ring.
4. Keep **Smart Search Bar Autofill** in **Milestone 3** as a core priority alongside the Rule Engine; leave **Auto Task Completion (`AUTO_COMPLETE`)** strictly for **Milestone 6** after the full guided system works properly.
5. Keep the **LLM strictly as a fallback on deviation**, not in the loop on every UI event, to minimize latency and API cost.
6. Read the LLM API key from `local.properties` / `BuildConfig` and include a placeholder `local.properties.example`.