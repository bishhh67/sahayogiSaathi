# Sahayogi Sathi — Development Plan & Progress Checklist

Legend: ✅ done & verified · 🧪 implemented, physical-device verification pending

## Environment

| Item | Value |
|---|---|
| Host | Ubuntu 24.04, JDK 17.0.21 |
| Android SDK | `/mnt/storage/android-sdk` (`platforms;android-37.2`, `build-tools;37.0.0`) |
| Gradle / AGP / Kotlin | Gradle 9.9.4 · AGP 9.5.3 · Kotlin 2.4.21 · KSP 2.3.16 · Hilt 2.61 |
| Emulator | `SahayogiPixel` — Pixel 7, API 37, Google APIs + Play Store, x86_64 |
| Physical device | None connected (limitations documented in `README.md` & `TESTING.md`) |

## Phase Status

### Phase 0 — Project inspection & architecture
- ✅ Toolchain installed, Gradle / AGP / Kotlin / compileSdk 37.2 configured
- ✅ Package structure, Hilt DI, Navigation, privacy-aware `AppLog`, `DispatcherProvider`
- ✅ Unit + instrumentation test infrastructure verified

### Phase 1 — Elderly UI & voice
- ✅ Main screen (`MainScreen` + `MainViewModel`: huge `"बोल्नुहोस्"` mic, heard-text banner, Repeat/Try Again, Teach/Do mode indicator, floating bubble toggle)
- 🧪 `NepaliSpeechRecognizer` (`ne-NP`, partials, error/timeout handling, single-session guard) — unit-tested; live mic requires physical device
- 🧪 `NepaliTextToSpeech` (`ne-NP` → `hi-IN` → Romanized fallback, `0.85f` rate, stop/repeat) — unit-tested; physical speaker playback requires device
- ✅ Initial commands: Open WhatsApp / YouTube, Go Back, Go Home

### Phase 2 — Nepali normalisation & offline rule engine
- ✅ `NepaliNormalizer` (Devanagari, Romanized Nepali, postposition splitting, transliteration, STT fixes)
- ✅ `FuzzyMatcher` (Levenshtein distance & similarity)
- ✅ `RuleEngine` + `IntentModels` + `IntentParser` (all 10 intents, critical blocking, 100% offline)

### Phase 3 — Accessibility & screen understanding
- ✅ `SahayogiAccessibilityService`, `ScreenTreeExtractor`, `ScreenNode` (verified live on API 37 emulator)
- ✅ `UiSynonyms` & `TargetMatcher` (exact/partial/fuzzy/synonym matching + ambiguity detection)
- ✅ `ScreenReader` (ordered, deduplicated, password-safe `READ_SCREEN`)
- 🧪 `OcrFallbackEngine` (bundled ML Kit Latin + Devanagari via API 30+ `takeScreenshot`)

### Phase 4 — Floating bubble & visual teaching
- ✅ `FloatingBubbleService` (draggable, edge-snapping foreground microphone service, permission checks)
- ✅ `HighlightOverlayView` & `OverlayController` (spotlight cutout, pulsing ring, auto-flipping arrow, `getLocationOnScreen` inset compensation, cancel pill)
- ✅ `TeachingOrchestrator` state machine (Teach Mode default, 9s stuck timeout → Do Mode consent, safe cancellation)

### Phase 5 — Safety & verification
- ✅ `AiIntentSchemaParser` (strict Kotlin Serialization validation)
- ✅ `RiskClassifier` (deterministic local override), `SensitiveScreenGuard` (eSewa/Khalti/banking/OTP/PIN/password), `SafetyValidator` (`ValidatedAction`), `ConfirmationManager`
- ✅ `ActionVerifier` (evidence-based post-action verification)

### Phase 6 — Gemini fallback & contact aliases
- ✅ `GeminiFallbackClient` (MockWebServer-tested) + `backend/gemini-proxy/server.mjs` (no API key in APK)
- ✅ Room `AppDatabase`, `ContactAliasDao`, `CommandHistoryDao`, `ContactRepository`, `PreferencesRepository`
- ✅ `SetupScreen`, `PermissionScreen`, `ContactAliasScreen` + `PhoneCallManager`

### Phase 7 — End-to-end workflows (Scenarios A–F)
- ✅ `AppCatalog`, `NavigationManager`, `ActionExecutor`, `SahayogiCommandPipeline`
- ✅ Scenarios A–F unit-tested + live Scenario A YouTube launch verified on `SahayogiPixel (API 37)`

### Phase 8 — UI polish, accessibility & reliability
- ✅ Elderly UX polish (example phrases, active-session cancel, high-contrast large touch targets)
- ✅ Room SQLite instrumentation test (`AppDatabaseTest`) & full setup-flow UI test (`AppLaunchTest`)

### Phase 9 — Final testing & delivery
- ✅ Full JVM unit test suite (65 tests passing)
- ✅ Full instrumentation test suite on API 37 emulator (`AppDatabaseTest` + `AppLaunchTest` passing)
- ✅ Debug APK + Release R8 minified APK (`lintVitalRelease` passing)
- ✅ Documentation (`README.md`, `ARCHITECTURE.md`, `DEVELOPMENT_PLAN.md`, `TESTING.md`) complete
