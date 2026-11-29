# FGO Autopilot — Next-Gen Autonomous Android AI for Fate/Grand Order

**FGO Autopilot** is a 100% offline, zero-script Android automation project built in Kotlin. Unlike traditional **Fate/Grand Automata (FGA)**—which requires users to manually pre-record taps or script exact wave-by-wave skill sequences (`a1, b3, NP4`)—FGO Autopilot reads the live screen with on-device computer vision and makes **tactical decisions automatically**.

---

## How FGO Autopilot Beats Traditional FGA

| Capability | Traditional FGA | FGO Autopilot |
| :--- | :--- | :--- |
| **Setup per Quest** | Requires writing/recording a fixed battle script | **Zero-Script Autonomous AI** (or 1-run *Watch & Learn*) |
| **Carry vs. Support Routing** | Blindly taps fixed coordinates | Auto-detects **Primary Carry vs. Supports** so buffs & batteries go to your DPS |
| **Wave 1/2 Straggler Recovery** | Desyncs & wastes NPs on a 3k HP mob | **Mop-Up Mode**: holds skills/NPs on low-HP stragglers and refills NP with Arts/Quick |
| **Boss Focusing (90+/90++)** | Hits default left enemy unless scripted | **Auto-Boss Target Lock**: automatically locks crosshair on the highest-HP enemy |
| **Command Card Selection** | Fixed color order (e.g., `BAQ`) | **336-Permutation Optimizer**: calculates Slot 3 (`1.4x`), `WEAK` 2x, Crit %, Overcharge & Brave/Arts/Buster chains |
| **Anti-Bot Tap Safety** | Uniform box randomization | **Gaussian Bell-Curve Jitter** + randomized hold durations & micro-drift strokes |
| **Friend Support Selection** | Static template matching | **10/10/10 Skill Guard + MLB CE Match + 10.5s Server Cooldown** awareness |
| **Lotto / FP Auto-Spinner** | Clicks indefinitely on full box | **Smart Lotto & FP Mode** with automatic box reset & Inventory Full safety halt |
| **Privacy & Safety** | Requires screen capture + accessibility | **Zero `INTERNET` Permission** in Manifest + physical **Volume-Down Kill Switch** |
| **Transparency** | Minimal icon overlay | **Tactical Thought-Bubble HUD** showing live reasoning (`W2/3 [Mop-Up] 14k HP -> Arts Chain`) |

---

## Core Architecture

- **`GameViewport.kt`**: Automatically calibrates FGO's active `16:9` play canvas inside any aspect ratio (`16:9`, `19.5:9`, `20:9`, `21:9`, tablets) for both **NA** and **JP**.
- **`RoleClassifier.kt`**: Distinguishes Primary Carry vs. Supports and enforces guardrails on dangerous skills (e.g., holding Oberon's Skill 3 or sacrifice skills strictly for the final wave).
- **`AutonomousBattleBrain.kt`**: Master state machine combining Boss Target Lock, Mop-Up straggler protection, smart NP battery routing, per-turn double-tap/mid-animation guards, and Watch & Learn hybrid execution.
- **`SupportScreenNavigator.kt` & `LottoAndGachaBrain.kt`**: Rejects `4/4/4` skill bait supports, validates MLB CEs, obeys FGO's 10.5s Support refresh cooldown, auto-resets cleared Lotto boxes, and halts cleanly when your Present Box is full.
- **`BattleTextParser.kt`**: Pure-Kotlin OCR text parser for exact Enemy HP, Wave counters (`2/3`), NP `%`, and `10/10/10` support skill verification.
- **`CommandCardScorer.kt`**: Evaluates all $P(8,3) = 336$ 3-card combinations using FGO's exact Slot 1 lead bonus, Slot 3 (`1.4x`) multiplier, class affinity, crit probability, Overcharge order, and Brave/Color chain bonuses.
- **`WatchAndLearnEngine.kt`**: Play a complex 90++ Plugsuit quest manually **once**; the engine translates taps into a portable JSON wave profile while retaining autonomous straggler recovery.
- **`TemplateSnipper.kt` & `BattleScreenAnalyzer.kt`**: Works out-of-the-box with procedural color/bar/quadrant wave recognition, plus a built-in **Screen Snipper** to capture custom UI elements directly from your device.
- **`HumanGestureDispatcher.kt` & `AutopilotAccessibilityService.kt`**: Dispatches Gaussian-distributed taps and intercepts physical `KEYCODE_VOLUME_DOWN` presses as an instant emergency stop.
- **`docs/index.html`**: Zero-dependency interactive Tactical Simulator & `break-ui` stress-test workbench.

---

## Design & Ergonomics
Built following **Material Design 3** (`PRODUCT.md`, `DESIGN.md`) with `48dp` minimum touch targets, edge-to-edge WindowInsets, tabular numerals (`tnum`), inline validation, and tactile `scale(0.97)` press physics respecting Reduce Motion.

---

## Building the APK & Running Tests

1. Open the repository in **Android Studio**.
2. Let Android Studio sync Gradle (`compileSdk 34`, `minSdk 26`, Kotlin `1.9.25`) and generate the Gradle wrapper (`gradle/wrapper`).
3. Run the unit test suite (`AutonomousBattleBrainTest`):
   ```bash
   ./gradlew testDebugUnitTest
   ```
4. Build & install the debug APK to your Android phone:
   ```bash
   ./gradlew installDebug
   ```
