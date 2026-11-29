# PRODUCT.md — FGO Autopilot

## Overview
**FGO Autopilot** is a 100% offline, zero-script autonomous battle automation app for *Fate/Grand Order* (NA & JP) on Android. Unlike macro recorders such as FGA that replay fixed tap scripts, FGO Autopilot observes the live screen via on-device computer vision and computes tactical actions dynamically.

## Surface Mode
- **Primary Mode:** `Operate` (Utility / Tactical Control Center & In-Game Floating HUD).
- **Priority:** Scanability, precision state feedback, `48dp` minimum touch targets, zero distraction over the active game canvas, and an instant physical kill-switch (`Volume-Down`).

## Core Capabilities
1. **Carry vs. Support Role Routing & Danger Skill Guardrails** (`RoleClassifier`)
2. **Mop-Up Mode Overkill & Straggler Protection** (`AutonomousBattleBrain`)
3. **Auto-Boss Target Lock** (`AutonomousBattleBrain`)
4. **336-Permutation Command Card Optimizer** (`CommandCardScorer`)
5. **Watch & Learn 1-Run Hybrid Profile Recorder** (`WatchAndLearnEngine`)
6. **Tactical Thought-Bubble Floating HUD & Built-in Screen Snipper** (`FloatingHudOverlay`, `TemplateSnipper`)

## Privacy & Safety Guarantees
- Explicitly declares **no** `INTERNET` or `ACCESS_NETWORK_STATE` permission in `AndroidManifest.xml`.
- Uses standard Android `AccessibilityService` (`dispatchGesture`) and `MediaProjection` without modifying game memory or APKs.
- Applies Gaussian spatial jitter and randomized tap durations (`HumanGestureDispatcher`).
