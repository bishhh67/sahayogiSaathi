# Sahayogi Sathi — Testing Guide & Reports

## How to run

```bash
export ANDROID_HOME=/mnt/storage/android-sdk GRADLE_USER_HOME=/mnt/storage/gradle-home

# JVM unit tests (normaliser, rule engine, safety, matcher, state machine, schema …)
./gradlew testDebugUnitTest

# Instrumentation + Compose UI tests (needs a running emulator or device)
./gradlew connectedDebugAndroidTest

# Build debug APK
./gradlew assembleDebug
```

Start the project emulator:
```bash
ANDROID_AVD_HOME=/mnt/storage/android-avd $ANDROID_HOME/emulator/emulator -avd SahayogiPixel
```

### Debug-only command injection

Speech cannot be injected into an emulator reliably, so **debug builds only** register a broadcast
receiver that feeds text into the exact same pipeline used after speech recognition
(normaliser → rule engine → safety → orchestrator). It does not exist in release builds.

```bash
adb shell am broadcast -a com.sahayogisathi.app.debug.COMMAND \
    -p com.sahayogisathi.app.debug --es text "youtube kholnu"
```

## Test layers

| Layer | Location | Runs on |
|---|---|---|
| Unit (pure Kotlin) | `app/src/test` | JVM |
| Room / repository | `app/src/androidTest` | emulator/device |
| Compose UI | `app/src/androidTest` | emulator/device |
| Manual / exploratory | this document | emulator + physical devices |

## Phase test reports

### Phase 0 — Project inspection & architecture
- **Build:** `./gradlew assembleDebug` — PASSED (compileSdk 37.2, AGP 9.5.3, Kotlin 2.4.21, Hilt 2.61).
- **Unit tests:** `./gradlew testDebugUnitTest` — PASSED (`AppLogTest`).
- **Instrumentation tests:** `./gradlew connectedDebugAndroidTest` on `SahayogiPixel (AVD) - API 37` — PASSED (`AppLaunchTest`).
- **Issues resolved:** Upgraded compileSdk to `37.2` for Compose BOM `2026.12.00`; pinned Kotlin to `2.4.21` for Hilt 2.61 metadata compatibility.

### Phase 1 — Elderly-friendly UI & voice system
- **Build:** `./gradlew assembleDebug` — PASSED.
- **Unit tests:** `./gradlew testDebugUnitTest` — PASSED (`VoiceCommandManagerTest` 6 tests, `InitialCommandDispatcherTest` 6 tests, `AppLogTest` 2 tests).
- **Instrumentation tests:** `./gradlew connectedDebugAndroidTest` on `SahayogiPixel (AVD) - API 37` — PASSED (`AppLaunchTest` verifying `"बोल्नुहोस्"` mic button, Teach Mode indicator, Repeat/Try Again buttons, Floating Bubble toggle).
- **Device limitation noted:** Live microphone Nepali STT (`ne-NP`) and physical speaker Nepali TTS playback require a physical Android device with Google Speech Services & Nepali TTS voice data; verified via unit tests and debug broadcast injection on emulator.

### Phase 2 — Nepali normalization & offline rule engine
- **Build:** `./gradlew assembleDebug` — PASSED.
- **Unit tests:** `./gradlew testDebugUnitTest` — PASSED (31 total tests: `FuzzyMatcherTest`, `NepaliNormalizerTest`, `RuleEngineTest`, plus Phase 0–1 tests). Verified 100% offline operation (pure Kotlin, zero network calls).
- **Issues caught & fixed by tests:** Priority conflict between `MAKE_CALL` and `FIND_ELEMENT` for `"भिडियो कल कहाँ छ देखाउनुहोस्"`, and between `FIND_ELEMENT` and `TAP_ELEMENT` for `"search मा थिच्नुहोस्"`.

### Phase 3 — Android Accessibility & screen understanding
- **Build:** `./gradlew assembleDebug` — PASSED.
- **Unit tests:** `./gradlew testDebugUnitTest` — PASSED (37 total tests: `TargetMatcherTest`, `ScreenReaderTest` added).
- **Emulator live test:** Installed debug APK on `SahayogiPixel (API 37)`, enabled `SahayogiAccessibilityService`, launched Android Settings, verified `Accessibility service connected` in logcat with zero crashes.
- **Issue caught & fixed by tests:** `UiSynonyms.expand` substring check caused `"video call"` to pull in `"voice call"` synonyms; tightened to exact synonym-entry matching.

### Phase 4 — Floating bubble & visual teaching system
- **Build:** `./gradlew assembleDebug` — PASSED (zero warnings).
- **Unit tests:** `./gradlew testDebugUnitTest` — PASSED (41 total tests: `TeachingOrchestratorTest` verified Teach Mode user-tap advancement, 9s timeout → Do Mode consent prompt, affirmative execution, decline safety, and immediate cancellation).

### Phase 5 — Safety system & action verification
- **Build:** `./gradlew assembleDebug` — PASSED.
- **Unit tests:** `./gradlew testDebugUnitTest` — PASSED (53 total tests: `AiIntentSchemaTest`, `SensitiveScreenGuardTest`, `SafetyValidatorTest`, `ActionVerifierTest`). Verified invalid intents/JSON rejection, AI risk override prevention, eSewa/Khalti/OTP/password blocking, 0.65 confidence gate, and zero false success announcements.

### Phase 6 — Gemini fallback & contact aliases
- **Build:** `./gradlew assembleDebug` — PASSED (Room schema exported cleanly, zero warnings).
- **Unit tests:** `./gradlew testDebugUnitTest` — PASSED (59 total tests: `GeminiFallbackClientTest` with `MockWebServer` verifying valid JSON, invalid JSON rejection, 429 quota exhaustion, and sensitive screen blocking with 0 requests; `ContactRepositoryTest` verifying Devanagari/Roman aliases, duplicate prevention, and ambiguity detection).

### Phase 7 — End-to-end workflows (Scenarios A–F)
- **Build:** `./gradlew assembleDebug` — PASSED.
- **Unit tests:** `./gradlew testDebugUnitTest` — PASSED (65 total tests: `EndToEndScenariosTest` covering Scenarios A–F).
- **Emulator live test:** Installed APK on `SahayogiPixel (API 37)`, enabled AccessibilityService, injected `"YouTube kholnu"` via `DebugCommandReceiver`, verified `IntentParser` matched `OPEN_APP` and `SysLauncher` launched `com.google.android.youtube`.

### Phase 8 & Phase 9 — Final verification & delivery
- **JVM Unit Tests (`./gradlew testDebugUnitTest`):** PASSED — 65 tests, 0 failures, 0 errors across:
  - `AppLogTest`
  - `VoiceCommandManagerTest`
  - `InitialCommandDispatcherTest`
  - `FuzzyMatcherTest`, `NepaliNormalizerTest`, `RuleEngineTest`
  - `TargetMatcherTest`, `ScreenReaderTest`
  - `TeachingOrchestratorTest`
  - `AiIntentSchemaTest`, `SensitiveScreenGuardTest`, `SafetyValidatorTest`, `ActionVerifierTest`
  - `GeminiFallbackClientTest` (OkHttp `MockWebServer`), `ContactRepositoryTest`
  - `EndToEndScenariosTest` (Scenarios A–F)
- **Instrumentation Tests (`./gradlew connectedDebugAndroidTest` on `SahayogiPixel (AVD) - API 37`):** PASSED — `AppDatabaseTest` (Room SQLite CRUD + unique normalized alias constraint) and `AppLaunchTest` (MainScreen elderly controls + full Setup → Permission → ContactAlias → Main navigation flow).
- **Debug APK (`./gradlew assembleDebug`):** PASSED (`app/build/outputs/apk/debug/app-debug.apk`).
- **Release APK (`./gradlew assembleRelease`):** PASSED (`lintVitalRelease` + R8 minification + resource shrinking -> `app/build/outputs/apk/release/app-release-unsigned.apk`).
- **Remaining physical-device verification (explicitly noted):** Multi-device OEM testing, live Nepali microphone STT (`ne-NP`), physical speaker Nepali TTS playback, live WhatsApp chat/call UI traversal, and elderly user usability testing require physical Android phones with WhatsApp and Google Speech/TTS packs installed.
