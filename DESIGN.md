# DESIGN.md — FGO Autopilot Design System

## Platform & Aesthetic Direction
- **Platform:** Native Android (Material Design 3 Dark Scheme) + Interactive Web Simulator Companion (`docs/index.html`).
- **Surface Mode:** `Operate` — dark tactical instrumentation designed to stay high-contrast over bright game menus without causing glare or visual noise.

## Color Tokens (`values/colors.xml`)
| Token | Hex | Role |
| :--- | :--- | :--- |
| `bg_chaldea_dark` | `#0D1117` | Primary canvas background |
| `surface_card` | `#161B22` | MaterialCardView tonal surface |
| `surface_elevated` | `#21262D` | Outlines, dividers, elevated chips |
| `accent_saint_cyan` | `#38BDF8` | Primary interactive CTA & AI active indicator |
| `accent_command_gold` | `#F0B90B` | Warning / Watch & Learn / Pending permission state |
| `accent_quick_green` | `#10B981` | Ready / Mop-Up Mode / Positive confirmation |
| `accent_buster_red` | `#EF4444` | Emergency Stop / Destructive / Error state |
| `text_primary` | `#F0F6FC` | Primary copy (>= 14:1 contrast on `#0D1117`) |
| `text_secondary` | `#9CA3AF` | Helper labels (>= 6.5:1 contrast on `#161B22`) |

## Typography & Numeric Stability
- **System Face:** Roboto / system sans-serif using `sp` scale so Android Dynamic Font Scaling (`font_scale 1.3+`) scales cleanly without clipping.
- **Tabular Numerals (`tnum`):** Applied to all live telemetry counters, HP thresholds, wave indicators, and permission statuses (`android:fontFeatureSettings="tnum"` / `font-variant-numeric: tabular-nums`) so numbers never jitter when updating.

## Ergonomics, Touch Targets & Motion
- **Touch Targets:** Minimum `48dp × 48dp` on every button, switch, spinner, and HUD action, separated by at least `8dp`.
- **Edge-to-Edge WindowInsets:** Applies system bar, display cutout, and IME keyboard insets via `ViewCompat.setOnApplyWindowInsetsListener`.
- **Tactile Press Feedback:** `scale(0.97)` on active press with `120ms` ease-out release, strictly honoring Android's `ANIMATOR_DURATION_SCALE` (Reduce Motion) and CSS `prefers-reduced-motion`.
- **Floating HUD Drag Safety:** Enforces `ViewConfiguration.scaledTouchSlop` before drag engagement and clamps overlay coordinates inside visible display bounds.
