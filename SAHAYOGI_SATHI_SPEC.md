# Sahayogi Sathi — Complete Technical & Product Specification (AI Build Prompt)

## 1. Product Overview & Core Philosophy
**Sahayogi Sathi** is a native Android application (Kotlin) that teaches elderly and low-literacy Nepali parents how to use smartphones independently through **Nepali voice guidance** and **on-screen visual highlighting**.

- **Core Principle:** It is a **teaching assistant**, not merely a voice-control tool.
- **How it works:**
  1. The user speaks a goal in Nepali (e.g., *"Chhora lai WhatsApp ma phone garnu chha"*).
  2. The app reads the current screen, locates the right UI element, draws a **large highlight circle + arrow** over that exact button, and speaks slow, clear instructions in Nepali (e.g., *"Yaha thichnuhos"*).
  3. **Teach Mode first, Do Mode only with consent:** First it guides the user to tap themselves. If the user is stuck or cannot tap, it asks *"Maile thichidiu? Ho bhannuhos."* It performs the tap **only after explicit voice confirmation**.
  4. **Verify after every action:** After any tap, call, or navigation, the app re-reads the foreground screen to confirm success before announcing it, or explains what went wrong and offers the next step.

---

## 2. Target Users & Objectives
- **Primary Users:** Elderly parents, low-literacy users, and users uncomfortable with English smartphone UIs.
- **Secondary Users:** Family members (often living/working away) who do the one-time setup (permissions, trusted contact aliases).
- **Tertiary Users:** Community trainers, municipalities, and NGOs running digital literacy programs.

### Core Objectives
1. Enable independent calling, WhatsApp calling, YouTube usage, and basic phone navigation.
2. Teach step-by-step in natural Nepali at the exact moment of need.
3. Eliminate fear of wrong taps, accidental deletions, wrong calls, or financial fraud.
4. Work **mostly offline (~80% via local rule engine)** at near-zero cost, surviving no-internet or exhausted LLM quota.
5. Enforce strict privacy and risk-based safety (never sending OTP/PIN/payment screens to cloud models).

---

## 3. MVP Scope & Strict Boundaries

### In-Scope for MVP (Must work reliably)
1. **Call by name:** Find a saved contact (including Nepali/family aliases like *"Chhora"*, *"Chhori"*, *"Bhai"*) and call only after voice confirmation of the contact name.
2. **Open WhatsApp & guide a call:** Open WhatsApp directly (even if on another home screen), locate the contact, highlight the name, then highlight the voice/video call button step by step.
3. **Open YouTube:** Open YouTube directly from anywhere.
4. **Read the screen aloud:** Read visible buttons, labels, and names on the current screen aloud in clear Nepali.
5. **Navigation help:** Back (`GO_BACK`), Home (`GO_HOME`), and Scroll (`SCROLL`) guidance/execution.
6. **Unknown natural sentence demo:** Handle at least one phrasing not covered by static rules via Gemini Flash-Lite fallback, returning a validated JSON action plan.

### Strictly Excluded / Blocked in MVP
- Payments, mobile banking, eSewa/Khalti transfers, OTP/PIN/password entry, and destructive deletions (`CRITICAL` risk tier — hard-blocked in MVP).
- Full photo/document description (deferred to post-MVP).

---

## 4. End-to-End User Experience & Flows

### A. First-Time Family-Assisted Setup
1. Clear **Nepali + English disclosure screen** explaining what Accessibility, Overlay, Microphone, and Contacts permissions allow the app to see and do.
2. Guided permission checklist with one-tap deep links to Android Settings:
   - Microphone (`RECORD_AUDIO`)
   - Accessibility Service (`BIND_ACCESSIBILITY_SERVICE`)
   - Display over other apps (`SYSTEM_ALERT_WINDOW`)
   - Contacts & Phone (`READ_CONTACTS`, `CALL_PHONE`)
3. Optional **Contact Alias Setup**: Map spoken Nepali nicknames (e.g., *"Chhora"* / *"छोरा"* -> `"Ramesh Sharma"`).

### B. Main App UI (Elderly-First)
- **Single huge microphone button** centered on screen (high contrast, large tap target, clear Nepali label *"Bolnuhos"* / *"बोल्नुहोस्"*).
- Large, readable **Heard Text Banner** showing what the app understood, with a big **Repeat / Try Again** button.
- Toggle for **Floating Bubble** (`Sahayogi Bubble`) that stays accessible over any other app (WhatsApp, YouTube, Home screen).
- Simple **Teach Mode (Default)** vs **Assisted Do Mode** indicator.

### C. Canonical Scenario (Hajuraama WhatsApp Video Call)
1. User taps the huge mic or floating bubble and says: *"Chhora lai WhatsApp ma phone garnu chha."*
2. App displays heard text and parses multi-step goal: open WhatsApp -> find contact `"Chhora"` -> start call.
3. App opens WhatsApp (via Intent) or highlights WhatsApp icon on home screen and verifies WhatsApp is in the foreground.
4. Accessibility Service reads visible chats/search bar -> finds `"Chhora"` (or mapped alias `"Ramesh"`).
5. Overlay draws a big pulsing highlight circle + arrow on the contact's row and TTS speaks slowly: *"Chhora ko naam yaha chha. Yaha thichnuhos."*
6. **If user taps:** Accessibility event detects screen transition -> moves to next step (highlighting the Video Call / Call icon).
7. **If user does not tap within timeout (e.g., 8–10s) or says they can't:** App asks *"Maile thichidiu? Ho bhannuhos."*
8. User says *"Ho"* -> Validator checks risk (`HIGH` for placing a call -> confirms target name *"Chhora lai call garne ho?"*) -> executes tap via AccessibilityService.
9. **Post-action verification:** Re-reads foreground screen for active call indicators (`End call`, `Calling`, `Ringing`, etc.) before announcing *"Call lagyo"*; if not detected, explains what happened and offers retry.

---

## 5. System Architecture & Data Flow

### Pipeline Flow
```
Elderly Nepali Voice
  -> Speech-to-Text (Android SpeechRecognizer ne-NP)
  -> Text Normalizer (Devanagari + Roman Nepali + fuzzy cleanup)
  -> Rule Engine (Local Kotlin keyword/fuzzy matcher — handles ~80% offline)
     └─[if no confident rule match & online]─> Gemini Flash-Lite (Structured JSON Action Plan)
  -> Intent & Safety Validator (Schema check, allowed intents, risk level, confidence, sensitive-screen guard)
  -> Screen Understanding Engine (Accessibility Tree -> ML Kit OCR -> Gemini Vision [non-sensitive only])
  -> Teaching Interface (Overlay Highlight Circle/Arrow + Nepali TTS ne-NP)
  -> Confirmation Gate (Required for MEDIUM/HIGH risk or Do Mode)
  -> Action Executor (Android Intents / AccessibilityNodeInfo actions / Global actions)
  -> Post-Action Verifier (Re-read foreground screen state & confirm outcome)
  -> Next Teaching Step or Completion Announcement
```

### Architecture Layers
| Layer | Responsibility | Technology |
|---|---|---|
| **Input** | Listen in Nepali, display heard text, allow repeat/cancel | Android `SpeechRecognizer` (`ne-NP`) |
| **Understanding** | Fast offline rules for known commands; LLM fallback for unknown phrasing | Custom Kotlin Rule Engine; Gemini Flash-Lite |
| **Validator** | Enforce fixed schema, permissions, risk policy, confidence, sensitive screen blocking | Custom Kotlin `SafetyValidator` |
| **Screen Understanding** | Extract visible text, `contentDescription`, bounds, clickable/scrollable state | `AccessibilityService`; `takeScreenshot` + ML Kit OCR; Gemini Vision fallback |
| **Teaching UI** | Draw highlight circle/arrow overlay + floating bubble; speak slow Nepali instructions | `WindowManager` (`SYSTEM_ALERT_WINDOW`); `TextToSpeech` (`ne-NP`) |
| **Execution** | Open apps, tap node, scroll, back, home, initiate call | `AccessibilityService` actions; Android `Intent`s |
| **Verification** | Re-read foreground UI tree after action to confirm state change | `AccessibilityService` state check |
| **Storage** | Contact aliases, user preferences, interaction history | Room Database (SQLite) |

---

## 6. Technology Stack & Recommended Package Structure

### Stack
- **Language / Platform:** Kotlin, Native Android (minSdk 26+, targetSdk 34/35; `takeScreenshot` API available on Android 11 / API 30+ with graceful fallback)
- **UI:** Jetpack Compose (simple, high-contrast elderly UI) + XML/Canvas Views for `WindowManager` overlay
- **Voice Input / Output:** Built-in Android `SpeechRecognizer` (`ne-NP`) & `TextToSpeech` (`ne-NP`, configurable slow speech rate e.g. `0.85f`)
- **Offline Rule Engine:** Pure Kotlin keyword + Levenshtein/fuzzy matching + Roman-Nepali transliteration/alias map
- **LLM Fallback:** Gemini Flash-Lite (via REST API with strict JSON schema / `responseMimeType = "application/json"`)
- **Screen Reading:** Android `AccessibilityService`
- **Offline OCR Fallback:** Google ML Kit Text Recognition (`com.google.mlkit:text-recognition`)
- **Persistence:** Room DB (contact aliases, settings, logs)
- **Architecture:** MVVM + Repository + Kotlin Coroutines / StateFlow (optional Hilt for DI)

### Suggested Package Layout
```
com.sahayogisathi.app/
├── ui/
│   ├── main/           # MainActivity, huge mic button, transcript card, bubble toggle
│   ├── setup/          # Nepali disclosure, permission wizard, contact alias setup
│   └── overlay/        # FloatingBubbleService, HighlightOverlayView (circle + arrow + banner)
├── voice/
│   ├── NepaliSttManager.kt     # SpeechRecognizer wrapper (ne-NP)
│   └── NepaliTtsManager.kt     # TextToSpeech wrapper (ne-NP, slow/clear queue)
├── nlu/
│   ├── NepaliNormalizer.kt     # Devanagari/Roman normalization & phonetic fixes
│   ├── RuleEngine.kt           # Offline deterministic intent matcher
│   ├── GeminiFallbackClient.kt # Gemini Flash-Lite structured JSON client
│   └── IntentModels.kt         # ActionPlan, IntentType, RiskLevel
├── safety/
│   ├── SafetyValidator.kt      # Schema, confidence, risk & confirmation policy
│   └── SensitiveScreenGuard.kt # Detects banking/eSewa/Khalti/OTP/PIN/password fields
├── screen/
│   ├── SahayogiAccessibilityService.kt  # Node tree reader, gesture/action executor
│   ├── ScreenNode.kt                    # Normalized UI element model
│   ├── OcrFallbackEngine.kt             # Accessibility takeScreenshot + ML Kit OCR
│   └── ScreenUnderstandingManager.kt    # Orchestrates Layer 1 -> 2 -> 3 + ambiguity check
├── engine/
│   ├── TeachingOrchestrator.kt  # State machine: Listen -> Plan -> Teach -> Confirm -> Act -> Verify
│   └── ActionVerifier.kt        # Post-action foreground verification
└── data/
    ├── AppDatabase.kt           # Room DB
    ├── ContactAliasDao.kt       # Spoken Nepali name -> Contact lookup
    └── ContactRepository.kt
```

---

## 7. Data Models, Fixed JSON Schema & Safety Policy

### Supported Intents (Strict Allowlist)
The LLM **never executes actions** and **never returns code**. It may only return a JSON object matching this fixed schema:

```json
{
  "intent": "OPEN_APP | MAKE_CALL | GO_BACK | GO_HOME | SCROLL | TAP_ELEMENT | READ_SCREEN | FIND_ELEMENT | TYPE_TEXT | UNKNOWN",
  "target": "whatsapp",
  "secondary_target": "Chhora",
  "direction": "UP | DOWN | LEFT | RIGHT | null",
  "text_to_type": "string or null",
  "risk": "LOW | MEDIUM | HIGH | CRITICAL",
  "requires_confirmation": false,
  "confidence": 0.92,
  "nepali_prompt": "WhatsApp kholchhu.",
  "clarification_question": null
}
```

### Validator Rules (`SafetyValidator`)
1. **Strict Schema Enforcement:** Reject any intent not in the allowlist -> convert to `UNKNOWN` and ask user in Nepali to repeat.
2. **Confidence Threshold:** If `confidence < 0.65`, never act; speak `clarification_question` or *"Maile ramrari bujhina, pheri bhannuhos."*
3. **Server/Client Risk Override:** The local Kotlin validator **always recomputes/overrides** risk level regardless of what the LLM returned (never trust LLM self-reported risk alone).
4. **Risk Policy Matrix:**

| Risk Level | Examples | Policy |
|---|---|---|
| **LOW** | `OPEN_APP`, `SCROLL`, `GO_BACK`, `GO_HOME`, `READ_SCREEN`, `FIND_ELEMENT` | Execute (or highlight first in Teach Mode) and verify |
| **MEDIUM** | Change settings, `TYPE_TEXT`, tapping unfamiliar UI controls | Always confirm first in Nepali |
| **HIGH** | `MAKE_CALL`, sending a message, starting WhatsApp call | Always confirm exact target person/content before acting |
| **CRITICAL** | Payments (eSewa, Khalti, banking apps), delete/uninstall, OTP/PIN/password entry | **Hard-blocked in MVP.** Never send screen content to any cloud model. Announce safety block in Nepali. |

### Sensitive Screen Detection (`SensitiveScreenGuard`)
Before sending *any* UI labels or screenshot to Gemini:
- Check foreground package name against a blocklist (eSewa, Khalti, ConnectIPS, IME Pay, Nepali mobile banking apps, Android System Password/PIN prompts).
- Check `AccessibilityNodeInfo.isPassword == true` or keywords (`OTP`, `PIN`, `MPIN`, `Password`, `CVV`, `Transfer`, `Pay`, `Send Money`, `Confirm Payment`).
- If detected: **block cloud call immediately** and refuse automated execution.

---

## 8. Multi-Layer Screen Understanding Engine
Never trust raw `(x, y)` coordinates alone. Always bind targets to node identity + bounds + post-action verification.

1. **Layer 1 — Primary (`AccessibilityService` Node Tree):**
   - Traverse `rootInActiveWindow` to build a clean list of visible `ScreenNode(id, text, contentDescription, className, bounds, isClickable, isScrollable, packageName)`.
   - Match target by exact/fuzzy text, `contentDescription`, or Nepali-to-English UI dictionary (e.g., *"phone"* / *"call"* -> `Call`, `Voice call`, `Video call`; *"pachhadi"* -> `Navigate up` / `Back`).
2. **Layer 2 — Fallback 1 (`takeScreenshot` + ML Kit OCR):**
   - Triggered when Layer 1 finds no matching node (e.g., custom canvas, icon-only screens, WebViews).
   - Capture screen via `AccessibilityService.takeScreenshot()` (API 30+) and run offline Google ML Kit Text Recognition to extract text blocks and bounding boxes.
3. **Layer 3 — Fallback 2 (Gemini Vision — Non-Sensitive Only):**
   - Triggered only if Layers 1 & 2 fail **and** `SensitiveScreenGuard.isSafeForCloud()` returns `true`.
   - Ask Gemini to identify the target element description/region; still validate before highlighting.
4. **Ambiguity Handling:**
   - If multiple matching contacts or buttons exist (e.g., two contacts named *"Ramesh"*), highlight/read options and ask the user in Nepali to choose instead of guessing.
5. **Post-Action Verification (`ActionVerifier`):**
   - After performing an Intent or Accessibility action, wait briefly (e.g., 600–1200ms) and re-inspect the active window/package/nodes.
   - Only speak success if expected state change occurred; otherwise explain clearly in Nepali and offer to retry.

---

## 9. Offline Rule Engine & Nepali Normalization
Goal: Handle **~80% of daily commands offline** with zero latency and zero API cost.

- **Normalization (`NepaliNormalizer`):**
  - Handle both **Devanagari** (`व्हाट्सएप`, `युट्युब`, `फोन`, `पछाडि`, `घर`, `पढ`) and **Romanized Nepali** (`whatsapp`, `youtube`, `phone`, `call`, `pachhadi`, `back`, `home`, `padha`, `chhora`).
  - Handle common STT mispronunciations (e.g., `"watts up"`, `"you tube"`, `"khol"`, `"kholdinus"`, `"gar"`, `"garnus"`).
- **Deterministic Rules:**
  - App open patterns: `open/khol/kholdinus + [whatsapp | youtube | phone | camera | gallery]` -> `OPEN_APP`
  - Calling patterns: `[name] + lai + phone/call + gar/garnu/garnus` -> `MAKE_CALL` (or multi-step WhatsApp call if `whatsapp` is mentioned)
  - Screen read patterns: `screen padha / ke chha / padhidinus / read` -> `READ_SCREEN`
  - Navigation patterns: `back / pachhadi / firta` -> `GO_BACK`; `home / suru / mukhya` -> `GO_HOME`; `tala / mathi / scroll` -> `SCROLL`
  - Confirmation patterns: `ho / hunchha / thichidiu / yes / thik chha` -> `CONFIRM_YES`; `haina / naparne / cancel / no / roka` -> `CONFIRM_NO`

---

## 10. Teaching State Machine (`TeachingOrchestrator`)
Implement a clean, deterministic state machine:
- `IDLE` -> user taps mic/bubble -> `LISTENING`
- `LISTENING` -> STT result -> `UNDERSTANDING` (Rule Engine -> Gemini Fallback)
- `UNDERSTANDING` -> `VALIDATING` (SafetyValidator)
  - If `CRITICAL` -> speak Nepali safety refusal -> `IDLE`
  - If `UNKNOWN` / low confidence -> speak clarification -> `LISTENING`
- `VALIDATING` -> `LOCATING_TARGET` (ScreenUnderstandingManager)
- `LOCATING_TARGET` -> `TEACHING` (Highlight target + speak *"Yaha thichnuhos"*)
  - If user taps target -> `VERIFYING`
  - If timeout / user asks for help -> `CONFIRMING_DO_MODE` (*"Maile thichidiu? Ho bhannuhos."*)
- `CONFIRMING_DO_MODE` -> if `CONFIRM_YES` (and high-risk target confirmed) -> `EXECUTING` -> `VERIFYING`
- `VERIFYING` -> if goal has more steps -> `LOCATING_TARGET` (next step); else speak completion -> `IDLE`

---

## 11. Phased Implementation Roadmap
Build and verify in 6 phases:
1. **Phase 1:** Main elderly UI, Nepali STT (`ne-NP`), Nepali TTS (`ne-NP`), offline `RuleEngine`, `OPEN_APP`, `GO_BACK`, `GO_HOME`.
2. **Phase 2:** `SahayogiAccessibilityService` screen reading, `ScreenNode` extraction, button finding, `READ_SCREEN`.
3. **Phase 3:** `FloatingBubbleService`, `HighlightOverlayView` (pulsing circle + arrow), step-by-step Teach Mode + Do Mode consent flow.
4. **Phase 4:** Fixed JSON Action Schema, `SafetyValidator`, `SensitiveScreenGuard`, risk-based confirmation, `ActionVerifier`.
5. **Phase 5:** `GeminiFallbackClient` (Gemini Flash-Lite), `OcrFallbackEngine` (ML Kit OCR), unknown natural-language command handling, Room contact aliases.
6. **Phase 6:** Multi-device testing, elderly usability testing, UX polish, Play Store Accessibility disclosure, before/after demo video.

---

## 12. Testing & Verification Checklist
- **Unit Tests:** `NepaliNormalizer`, `RuleEngine` (Devanagari, Roman Nepali, mispronunciations), `SafetyValidator` (reject unknown intents, enforce risk overrides, block `CRITICAL` actions), `SensitiveScreenGuard`.
- **Integration / Edge Tests:**
  - All 5 MVP tasks on at least 2 different Android phones & launchers.
  - Airplane mode / no internet (verify offline rules + ML Kit OCR still work).
  - Simulated LLM quota exhaustion / API error (verify graceful fallback message in Nepali).
  - Wrong STT recognition & ambiguous contact name (verify clarification prompt, zero blind calls).
  - Payment/OTP screen active (verify hard block & zero cloud requests).
- **Usability Metrics (Real Elderly Users):** Task completion rate, time to complete, number of prompts needed, qualitative fear/confidence feedback.
