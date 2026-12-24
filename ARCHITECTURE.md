# Sahayogi Sathi — Architecture

> Living document. Updated at the end of every phase.

## 1. Goals that drive the architecture

1. **Teach first, execute only with permission, verify every action.**
2. **Offline first.** Basic commands are understood by a local rule engine; the cloud model is a
   fallback that is never needed for core flows.
3. **AI never controls the phone.** The cloud model can only return a strictly-validated intent
   object. Every Android action is produced by local code after local safety validation.
4. **Privacy by construction.** Screen content is processed on-device. Sensitive screens are never
   sent to the cloud, never read aloud in detail and never logged.
5. **Robust against third-party UI changes.** Targets are located by text / content-description /
   synonym matching against the live accessibility tree, with OCR as a supplement. No hard-coded
   coordinates or WhatsApp view IDs.

## 2. Runtime components (one Android process)

```mermaid
flowchart TD
    subgraph UI["UI layer (Compose + Views)"]
        MA["MainActivity / MainScreen"]
        SET["Setup / Permission / ContactAlias screens"]
        BUB["FloatingBubbleService (foreground, microphone)"]
        OVL["HighlightOverlay + ControlPanel (accessibility overlay windows)"]
    end
    subgraph Engine["Engine (process singletons)"]
        ORC["TeachingOrchestrator (state machine)"]
        TASKS["Guided tasks: OpenApp, Call, WhatsAppCall, ReadScreen, Navigate, Find/Tap/Type"]
        EXE["ActionExecutor"]
        VER["ActionVerifier"]
        NAV["NavigationManager"]
    end
    subgraph Voice
        STT["NepaliSpeechRecognizer"]
        TTS["NepaliTextToSpeech"]
        VCM["VoiceCommandManager"]
    end
    subgraph NLU
        NORM["NepaliNormalizer"]
        RULE["RuleEngine"]
        GEM["GeminiFallbackClient → backend proxy"]
        PARSE["IntentParser"]
    end
    subgraph Safety
        SV["SafetyValidator"]
        RC["RiskClassifier"]
        SSG["SensitiveScreenGuard"]
        CM["ConfirmationManager"]
    end
    subgraph Screen["Screen understanding"]
        A11Y["SahayogiAccessibilityService"]
        EXT["ScreenTreeExtractor → ScreenNode"]
        OCR["OcrFallbackEngine (ML Kit, on-device)"]
        SUM["ScreenUnderstandingManager + TargetMatcher + ScreenReader"]
    end
    subgraph Data
        DB["Room: AppDatabase (aliases, history)"]
        PREF["PreferencesRepository (DataStore)"]
        CON["ContactRepository (alias + ContactsContract)"]
    end

    MA --> ORC
    BUB --> ORC
    ORC --> VCM --> STT
    ORC --> TTS
    ORC --> PARSE --> NORM --> RULE
    PARSE -. low confidence + online + safe .-> GEM
    ORC --> SV --> RC
    SV --> SSG
    ORC --> CM
    ORC --> TASKS --> SUM --> EXT
    SUM --> OCR
    A11Y --> EXT
    TASKS --> OVL
    TASKS --> EXE --> A11Y
    TASKS --> VER --> SUM
    TASKS --> CON --> DB
    ORC --> PREF
```

## 3. Processing pipeline

```
User voice
 → NepaliSpeechRecognizer (ne-NP, partial results)        voice/
 → NepaliNormalizer (Devanagari + Roman + STT fixes)       nlu/
 → RuleEngine (keywords, phrases, Levenshtein, scoring)   nlu/
 → GeminiFallbackClient   (only if: rules unsure ∧ online ∧ cloud enabled ∧ screen not sensitive)
 → SafetyValidator (allowlist, schema, confidence ≥ 0.65, local risk, target checks, sensitive screen)
 → ScreenUnderstandingManager (accessibility tree → OCR) + TargetMatcher (ambiguity detection)
 → TeachingOrchestrator: highlight + Nepali instruction → wait for user tap / screen transition
 → (stuck / Do Mode) ConfirmationManager: "मैले थिचिदिऊँ?" → explicit yes → HIGH-risk target re-confirm
 → ActionExecutor (only accepts SafetyValidator-issued `ValidatedAction`s)
 → ActionVerifier (re-reads the screen; success only with evidence)
 → next step or completion announcement
```

## 4. Package layout

```
com.sahayogisathi.app
├── SahayogiApp.kt                 Hilt application
├── core/                          AppLog (privacy-aware), DispatcherProvider, NepaliPhrase, utils
├── di/                            Hilt modules
├── ui/
│   ├── MainActivity.kt
│   ├── navigation/                AppNavHost
│   ├── theme/                     High-contrast elderly theme
│   ├── main/                      MainScreen, MainViewModel
│   ├── setup/                     SetupScreen, PermissionScreen, ContactAliasScreen (+ VMs)
│   └── overlay/                   FloatingBubbleService, HighlightOverlayView, OverlayController
├── voice/                         NepaliSpeechRecognizer, NepaliTextToSpeech, VoiceCommandManager
├── nlu/                           NepaliNormalizer, RuleEngine, IntentModels, IntentParser,
│                                  GeminiFallbackClient, AiIntentSchema, Fuzzy (Levenshtein)
├── safety/                        SafetyValidator, RiskClassifier, SensitiveScreenGuard,
│                                  ConfirmationManager, ConfirmationParser
├── screen/                        SahayogiAccessibilityService, ScreenNode, ScreenTreeExtractor,
│                                  OcrFallbackEngine, ScreenUnderstandingManager, TargetMatcher,
│                                  ScreenReader, UiSynonyms
├── engine/                        TeachingOrchestrator, TeachingStep, guided tasks,
│                                  ActionExecutor, ActionVerifier, NavigationManager, AppCatalog
└── data/                          AppDatabase, ContactAliasDao, ContactRepository,
                                   PreferencesRepository, CommandHistoryRepository
```

Pure-Kotlin logic (normaliser, rule engine, risk/safety, target matching, screen reading order,
schema validation, state machine) has **no Android dependencies** so it is covered by fast JVM
unit tests. Android-bound code sits behind small interfaces (`ScreenProvider`, `SpeechInput`,
`SpeechOutput`, `OverlayPort`, `ActionPort`) so the orchestrator can be tested with fakes.

## 5. Key design decisions

| Decision | Rationale |
|---|---|
| Single `:app` module, strict packages | Small team / MVP; pure-Kotlin packages keep tests fast. Can be split into Gradle modules later. |
| Hilt DI | Accessibility service, foreground service, activity and ViewModels share singletons (orchestrator, TTS, repositories). |
| Highlight overlay drawn as `TYPE_ACCESSIBILITY_OVERLAY` from the accessibility service | Needs no extra permission, sits above apps, and accessibility bounds are in the same screen coordinate space. View offsets are corrected via `getLocationOnScreen`, so status bars, cutouts and nav bars are handled. |
| Floating bubble as `TYPE_APPLICATION_OVERLAY` in a foreground service of type `microphone` | Required by spec; FGS started while the app is visible keeps "while-in-use" microphone access so the user can speak from inside WhatsApp/YouTube. |
| Teaching driven by *screen state recognition* rather than a fixed script | If the user taps something unexpected, the task re-plans from what is actually on screen. |
| `ValidatedAction` can only be constructed by `SafetyValidator` | Makes "AI output never executes directly" a compile-time property, not a convention. |
| Gemini through a backend proxy (`backend/gemini-proxy`) | API key never ships in the APK. App only knows the proxy URL. |
| Prompts stored as `NepaliPhrase(devanagari, roman)` | Devanagari for the `ne-NP` / `hi-IN` voice and on-screen text; Roman as fallback when no Devanagari-capable voice exists. |
| ML Kit bundled Latin + Devanagari recognisers | OCR must work offline. |

## 6. Threading

* UI, SpeechRecognizer, TextToSpeech callbacks and WindowManager work: **main thread**.
* Accessibility tree traversal: main thread (AccessibilityNodeInfo is not thread-safe), bounded by
  node/depth limits. Matching/scoring on snapshots: `Dispatchers.Default`.
* Database / network: `Dispatchers.IO`.
* One teaching session at a time: the orchestrator owns a single session `Job`; starting a new one
  or cancelling tears down overlays, speech and listening deterministically.

(Sections below are expanded as phases are completed.)
