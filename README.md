# सहयोगी साथी · Sahayogi Sathi

**Sahayogi Sathi** is a native Android (Kotlin + Jetpack Compose) smartphone **teaching assistant** for elderly Nepali users and individuals with limited digital literacy.

> Core philosophy: **Teach first, execute only with permission, verify every action.**

## Key Capabilities (MVP)

- **Elderly-First Nepali UI:** Huge center `"बोल्नुहोस्"` microphone button, high-contrast colors, large typography, heard-text banner, Repeat (`"फेरि सुन्नुहोस्"`) and Try Again (`"फेरि बोल्नुहोस्"`) buttons, Teach Mode / Do Mode indicator, and Floating Bubble toggle.
- **Nepali Voice Input & Output:** Android `SpeechRecognizer` (`ne-NP`) with partial results, error/timeout handling, and single-session guard; `TextToSpeech` (`ne-NP` → `hi-IN` → Romanized Nepali fallback) at slow `0.85f` speech rate.
- **Offline-First Nepali NLU:** `NepaliNormalizer` (Devanagari, Romanized Nepali, attached postpositions, common STT errors) + deterministic `RuleEngine` (Levenshtein fuzzy matching, intent prioritization, confidence scoring). Works offline in airplane mode.
- **Multi-Layer Screen Understanding:** Genuine `SahayogiAccessibilityService` (`ScreenTreeExtractor`, `TargetMatcher` with Nepali→English UI synonyms & ambiguity detection, password-safe `ScreenReader`) + on-device Google ML Kit OCR (Latin + Devanagari) fallback via API 30+ `takeScreenshot`.
- **Visual Teaching System:** `FloatingBubbleService` (draggable over other apps) + `HighlightOverlayView` (spotlight cutout, pulsing ring, auto-flipping arrow, inset-compensated coordinates, touch-through so the user taps the real button, plus cancel pill) + `TeachingOrchestrator` state machine (Teach Mode default → 9s stuck timeout → consent-gated Do Mode `"मैले थिचिदिऊँ? हो भन्नुहोस्।"`).
- **Safety & Verification:** Strict Kotlin Serialization AI schema (`AiIntentSchemaParser`), deterministic local `RiskClassifier` (AI risk is never trusted), `SensitiveScreenGuard` (hard-blocks eSewa, Khalti, banking, OTP, PIN, password screens from cloud AI and automation), `SafetyValidator` (issues compile-time-gated `ValidatedAction`), `ConfirmationManager`, and evidence-based `ActionVerifier`.
- **Contact Aliases & Calling:** Room SQLite database for family aliases (e.g. `"छोरा"` / `"Chhora"` → `"Ramesh Sharma"`), duplicate prevention, ambiguity detection, safe system dialer (`ACTION_DIAL`) by default, and step-by-step WhatsApp voice/video call guidance.
- **Secure Gemini Flash-Lite Fallback:** Calls a backend proxy (`backend/gemini-proxy/server.mjs`) so `GEMINI_API_KEY` is never shipped in the APK.

## Project Structure

- `app/src/main/java/com/sahayogisathi/app/`
  - `core/` — `AppLog` (privacy-aware), `DispatcherProvider`, `NepaliPhrase`
  - `di/` — Hilt modules (`CoreModule`, `VoiceModule`, `ScreenModule`, `DataModule`)
  - `ui/` — `MainActivity`, `navigation/AppNavHost`, `theme/Theme`, `main/` (`MainScreen`, `MainViewModel`), `setup/` (`SetupScreen`, `PermissionScreen`, `ContactAliasScreen`, `SetupViewModel`), `overlay/` (`FloatingBubbleService`, `HighlightOverlayView`, `OverlayController`)
  - `voice/` — `NepaliSpeechRecognizer`, `NepaliTextToSpeech`, `VoiceCommandManager`
  - `nlu/` — `NepaliNormalizer`, `FuzzyMatcher`, `RuleEngine`, `IntentModels`, `IntentParser`, `AiIntentSchema`, `GeminiFallbackClient`
  - `safety/` — `RiskClassifier`, `SensitiveScreenGuard`, `SafetyValidator`, `ConfirmationManager`
  - `screen/` — `SahayogiAccessibilityService`, `ScreenTreeExtractor`, `ScreenNode`, `UiSynonyms`, `TargetMatcher`, `ScreenReader`, `OcrFallbackEngine`, `ScreenUnderstandingManager`
  - `engine/` — `TeachingOrchestrator`, `TeachingStep`, `ActionExecutor`, `ActionVerifier`, `NavigationManager`, `PhoneCallManager`, `AppCatalog`, `SahayogiCommandPipeline`
  - `data/` — `AppDatabase`, `Entities`, `Daos`, `ContactRepository`, `PreferencesRepository`, `CommandHistoryRepository`
- `backend/gemini-proxy/` — Node.js proxy holding `GEMINI_API_KEY` server-side.
- Docs: [ARCHITECTURE.md](ARCHITECTURE.md), [DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md), [TESTING.md](TESTING.md).

## Setup & Build Instructions

### Prerequisites
- JDK 17
- Android SDK with `platforms;android-37.2` and `build-tools;37.0.0` (minSdk 26, targetSdk 37)

### Build & Test Commands
```bash
# Point to your Android SDK (or set sdk.dir in local.properties)
export ANDROID_HOME=/path/to/android-sdk

# Run JVM unit tests (65 tests)
./gradlew testDebugUnitTest

# Run instrumentation tests (Room SQLite + Compose UI) on a connected device/emulator
./gradlew connectedDebugAndroidTest

# Build Debug APK -> app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleDebug

# Build Release APK (R8 minified + resource shrinking) -> app/build/outputs/apk/release/
./gradlew assembleRelease
```

### Optional: Release Signing
Create a git-ignored `keystore.properties` in the project root:
```properties
storeFile=path/to/release.keystore
storePassword=...
keyAlias=...
keyPassword=...
```

### Optional: Gemini Flash-Lite Proxy
Never put a Gemini API key in Android source code. Run the proxy server:
```bash
cd backend/gemini-proxy
export GEMINI_API_KEY="your-key"
node server.mjs
```
Then add the proxy URL to git-ignored `local.properties`:
```properties
sahayogi.aiProxyUrl=https://your-proxy-host/v1/intent
```

## Permission Configuration (Family-Assisted Setup)

Open **सेटिङ (Settings)** in the app to walk through the Nepali + English disclosure and enable:
1. **Microphone (`RECORD_AUDIO`)** — listen to spoken Nepali commands.
2. **Accessibility Service (`BIND_ACCESSIBILITY_SERVICE`)** — enable **सहयोगी साथी** under Android *Settings → Accessibility* so it can read visible buttons and draw highlights accurately.
3. **Display over other apps (`SYSTEM_ALERT_WINDOW`)** — required for the floating bubble over WhatsApp/YouTube.
4. **Contacts (`READ_CONTACTS`)** — optional, to match spoken names against saved contacts.

## Known Limitations & Next Steps

- **Physical-device testing required before Play Store release:** Live Nepali `ne-NP` SpeechRecognizer accuracy, Nepali TTS voice packs across OEMs (Samsung/Xiaomi/Vivo), real WhatsApp UI variations, and multi-device elderly usability testing cannot be fully simulated on a headless emulator.
- **Google Play Accessibility Policy:** The in-app Nepali + English disclosure (`SetupScreen`) and `accessibility_service_config.xml` are prepared, but Play Store approval additionally requires submitting a Play Console Accessibility declaration form and a recorded demo video showing core teaching functionality.
- **OCR on API 26–29:** `AccessibilityService.takeScreenshot()` requires Android 11 (API 30+); older devices (API 26–29) gracefully fall back to Accessibility node tree only without crashing.
