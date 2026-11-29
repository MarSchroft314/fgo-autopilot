package com.chaldea.autopilot.viewport

import com.chaldea.autopilot.domain.AppleType
import com.chaldea.autopilot.domain.BattlePhase
import kotlin.math.roundToInt

/**
 * Pure-Kotlin bounding rectangle so viewport geometry and Gaussian jitter bounds
 * can be verified directly in fast JVM unit tests as well as on Android.
 */
data class RegionBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun contains(x: Float, y: Float): Boolean =
        x >= left && x <= right && y >= top && y <= bottom
}

/**
 * Dynamically maps FGO's active 16:9 play area inside ANY Android screen aspect ratio
 * (16:9, 19.5:9, 20:9, 21:9, tablets) for both NA and JP servers.
 */
class GameViewport(
    val screenWidthPx: Int,
    val screenHeightPx: Int
) {
    /** Exact bounding rectangle of FGO's centered 16:9 canvas in physical screen pixels. */
    val gameBounds: RegionBounds = compute16By9Bounds(screenWidthPx, screenHeightPx)

    val gameWidth: Float get() = gameBounds.width
    val gameHeight: Float get() = gameBounds.height

    private fun compute16By9Bounds(w: Int, h: Int): RegionBounds {
        val landscapeW = maxOf(w, h).toFloat()
        val landscapeH = minOf(w, h).toFloat()
        if (landscapeW <= 0f || landscapeH <= 0f) return RegionBounds(0f, 0f, 1920f, 1080f)

        val targetRatio = 16f / 9f
        val currentRatio = landscapeW / landscapeH

        return if (currentRatio > targetRatio) {
            // Ultra-wide screen (e.g., 20:9): FGO draws decorative blue sidebars left/right
            val activeW = landscapeH * targetRatio
            val leftOffset = (landscapeW - activeW) / 2f
            RegionBounds(leftOffset, 0f, leftOffset + activeW, landscapeH)
        } else {
            // Taller screen / tablet (e.g., 4:3 or 16:10): FGO letterboxes top/bottom
            val activeH = landscapeW / targetRatio
            val topOffset = (landscapeH - activeH) / 2f
            RegionBounds(0f, topOffset, landscapeW, topOffset + activeH)
        }
    }

    /** Converts normalized [0..1] coordinates inside the 16:9 canvas to physical screen pixels. */
    fun rect(nx1: Float, ny1: Float, nx2: Float, ny2: Float): RegionBounds {
        return RegionBounds(
            gameBounds.left + nx1 * gameWidth,
            gameBounds.top + ny1 * gameHeight,
            gameBounds.left + nx2 * gameWidth,
            gameBounds.top + ny2 * gameHeight
        )
    }

    // --- Battle Regions (Normalized 16:9 coordinates) ---

    /** Attack button (bottom-right) used to enter Command Card phase & detect SKILL_PHASE */
    val attackButton: RegionBounds = rect(0.840f, 0.740f, 0.960f, 0.945f)

    /** Wave counter region (top-right, e.g., "WAVE 2/3") */
    val waveCounterRegion: RegionBounds = rect(0.650f, 0.015f, 0.730f, 0.068f)

    /** Frontline Servant Skill Buttons (9 slots: Servant 0..2 x Skill 0..2) */
    fun skillButton(servantSlot: Int, skillIndex: Int): RegionBounds {
        val baseX = when (servantSlot) {
            0 -> 0.032f
            1 -> 0.281f
            else -> 0.531f
        }
        val stepX = 0.072f
        val x1 = baseX + skillIndex * stepX
        return rect(x1, 0.755f, x1 + 0.056f, 0.855f)
    }

    /** Frontline Servant NP Gauge bar region */
    fun servantNpBar(servantSlot: Int): RegionBounds {
        val x1 = when (servantSlot) {
            0 -> 0.068f
            1 -> 0.317f
            else -> 0.567f
        }
        return rect(x1, 0.930f, x1 + 0.145f, 0.968f)
    }

    /** Popup Skill Target Selection (Target Servant 1, 2, 3) */
    fun skillTargetServant(targetSlot: Int): RegionBounds {
        val x1 = when (targetSlot) {
            0 -> 0.195f
            1 -> 0.440f
            else -> 0.685f
        }
        return rect(x1, 0.450f, x1 + 0.125f, 0.730f)
    }

    /** Enemy Target Selection (0 = Left, 1 = Middle, 2 = Right) */
    fun enemyTarget(enemySlot: Int): RegionBounds {
        val x1 = when (enemySlot) {
            0 -> 0.045f
            1 -> 0.220f
            else -> 0.395f
        }
        return rect(x1, 0.065f, x1 + 0.145f, 0.145f)
    }

    /** Enemy HP Bar & Numeric Region */
    fun enemyHpRegion(enemySlot: Int): RegionBounds {
        val x1 = when (enemySlot) {
            0 -> 0.040f
            1 -> 0.215f
            else -> 0.390f
        }
        return rect(x1, 0.072f, x1 + 0.155f, 0.118f)
    }

    /** Enemy NP Charge Diamonds Region */
    fun enemyChargeRegion(enemySlot: Int): RegionBounds {
        val x1 = when (enemySlot) {
            0 -> 0.045f
            1 -> 0.220f
            else -> 0.395f
        }
        return rect(x1, 0.118f, x1 + 0.140f, 0.145f)
    }

    /** Master Skill Toggle Button (Right edge) */
    val masterSkillMenuButton: RegionBounds = rect(0.915f, 0.405f, 0.975f, 0.505f)

    /** Master Skills 0..2 when menu is expanded */
    fun masterSkillButton(skillIndex: Int): RegionBounds {
        val x1 = 0.685f + skillIndex * 0.072f
        return rect(x1, 0.405f, x1 + 0.056f, 0.505f)
    }

    /** Plugsuit Order Change Servant slots 0..5 */
    fun orderChangeSlot(slot: Int): RegionBounds {
        val x1 = 0.098f + slot * 0.136f
        return rect(x1, 0.360f, x1 + 0.112f, 0.635f)
    }

    /** Plugsuit Order Change "Replace" confirmation button */
    val orderChangeConfirmButton: RegionBounds = rect(0.415f, 0.785f, 0.585f, 0.875f)

    /** Noble Phantasm Card Slots (NP 0, 1, 2 -> IDs 5, 6, 7) */
    fun npCardSlot(servantSlot: Int): RegionBounds {
        val x1 = 0.215f + servantSlot * 0.200f
        return rect(x1, 0.145f, x1 + 0.155f, 0.425f)
    }

    /** Command Face Card Slots (0..4) */
    fun faceCardSlot(cardIndex: Int): RegionBounds {
        val x1 = 0.032f + cardIndex * 0.200f
        return rect(x1, 0.545f, x1 + 0.145f, 0.875f)
    }

    /** Critical Star percentage region on a Face Card */
    fun faceCardCritRegion(cardIndex: Int): RegionBounds {
        val x1 = 0.050f + cardIndex * 0.200f
        return rect(x1, 0.545f, x1 + 0.105f, 0.615f)
    }

    /** Affinity badge ("WEAK" / "RESIST") region on a Face Card */
    fun faceCardAffinityRegion(cardIndex: Int): RegionBounds {
        val x1 = 0.100f + cardIndex * 0.200f
        return rect(x1, 0.625f, x1 + 0.075f, 0.690f)
    }

    /** Result / Loot screen "Next" button (bottom-right) */
    val resultNextButton: RegionBounds = rect(0.770f, 0.835f, 0.945f, 0.935f)

    /** Quest Clear "Repeat" button (bottom-right of modal) */
    val repeatQuestButton: RegionBounds = rect(0.575f, 0.745f, 0.785f, 0.840f)

    /** Support List Top Recommended Friend Slot */
    val firstSupportSlot: RegionBounds = rect(0.150f, 0.300f, 0.850f, 0.460f)

    /** Visible Friend Support rows 0..2 */
    fun supportServantSlot(slotIndex: Int): RegionBounds {
        val y1 = 0.295f + slotIndex * 0.215f
        return rect(0.140f, y1, 0.880f, y1 + 0.175f)
    }

    /** Craft Essence thumbnail inside a Friend Support row */
    fun supportCeRegion(slotIndex: Int): RegionBounds {
        val y1 = 0.375f + slotIndex * 0.215f
        return rect(0.145f, y1, 0.250f, y1 + 0.075f)
    }

    /** MLB golden star badge region at bottom-right of Support CE */
    fun supportMlbStarRegion(slotIndex: Int): RegionBounds {
        val y1 = 0.425f + slotIndex * 0.215f
        return rect(0.220f, y1, 0.252f, y1 + 0.032f)
    }

    val supportRefreshButton: RegionBounds = rect(0.640f, 0.165f, 0.770f, 0.235f)
    val supportRefreshConfirmButton: RegionBounds = rect(0.555f, 0.735f, 0.745f, 0.830f)

    /** Lottery Box / FP Gacha 10x spin & reset controls */
    val lottoSpinButton: RegionBounds = rect(0.180f, 0.560f, 0.425f, 0.730f)
    val lottoResetButton: RegionBounds = rect(0.750f, 0.275f, 0.935f, 0.365f)
    val lottoResetConfirmButton: RegionBounds = rect(0.555f, 0.735f, 0.745f, 0.830f)

    /** Apple Refill Dialog Option Buttons */
    fun appleOptionButton(appleType: AppleType): RegionBounds = when (appleType) {
        AppleType.GOLDEN -> rect(0.320f, 0.320f, 0.680f, 0.435f)
        AppleType.SILVER -> rect(0.320f, 0.455f, 0.680f, 0.565f)
        AppleType.BRONZE -> rect(0.320f, 0.585f, 0.680f, 0.695f)
        AppleType.COBALT -> rect(0.320f, 0.710f, 0.680f, 0.810f)
        AppleType.NONE -> rect(0.260f, 0.835f, 0.460f, 0.915f)
    }

    val appleConfirmButton: RegionBounds = rect(0.550f, 0.750f, 0.740f, 0.845f)

    /**
     * Reverse-maps a raw user screen tap (x, y) to its semantic UI target name
     * for Watch & Learn mode.
     */
    fun reverseMapRegion(phase: BattlePhase, x: Float, y: Float): String? {
        if (attackButton.contains(x, y)) return "ATTACK"
        if (masterSkillMenuButton.contains(x, y)) return "MASTER_MENU"
        for (s in 0..2) {
            for (k in 0..2) {
                if (skillButton(s, k).contains(x, y)) return "SKILL_${s}_${k}"
            }
            if (enemyTarget(s).contains(x, y)) return "ENEMY_$s"
            if (npCardSlot(s).contains(x, y)) return "NP_$s"
            if (phase == BattlePhase.TARGET_SELECT_PHASE &&
                skillTargetServant(s).contains(x, y)
            ) {
                return "TARGET_SERVANT_$s"
            }
        }
        for (c in 0..4) {
            if (faceCardSlot(c).contains(x, y)) return "CARD_$c"
        }
        for (m in 0..2) {
            if (masterSkillButton(m).contains(x, y)) return "MASTER_SKILL_$m"
        }
        return null
    }

    /** Integer pixel convenience bounds for Bitmap cropping */
    fun toPixelBounds(r: RegionBounds, bitmapWidth: Int, bitmapHeight: Int): IntArray {
        val left = r.left.roundToInt().coerceIn(0, maxOf(0, bitmapWidth - 1))
        val top = r.top.roundToInt().coerceIn(0, maxOf(0, bitmapHeight - 1))
        val right = r.right.roundToInt().coerceIn(left + 1, maxOf(left + 1, bitmapWidth))
        val bottom = r.bottom.roundToInt().coerceIn(top + 1, maxOf(top + 1, bitmapHeight))
        return intArrayOf(left, top, right, bottom)
    }
}
