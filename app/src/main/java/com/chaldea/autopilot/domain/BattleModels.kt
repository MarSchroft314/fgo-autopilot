package com.chaldea.autopilot.domain

/**
 * High-level screen state recognized by the live vision engine.
 */
enum class BattlePhase {
    SKILL_PHASE,
    TARGET_SELECT_PHASE,
    ORDER_CHANGE_PHASE,
    CARD_PHASE,
    RESULT_SCREEN,
    APPLE_REFILL_DIALOG,
    SUPPORT_SELECT_SCREEN,
    TRANSITION_LOADING
}

enum class CardColor {
    BUSTER,
    ARTS,
    QUICK
}

enum class CardAffinity(val damageMultiplier: Double) {
    WEAK(2.0),
    NEUTRAL(1.0),
    RESIST(0.5)
}

/**
 * Semantic classification of an active Servant or Master skill recognized by its icon or template.
 */
enum class SkillCategory {
    NP_BATTERY,
    OFFENSIVE_BUFF,
    DEFENSIVE_SURVIVAL,
    DANGER_FINAL_WAVE_ONLY, // e.g., Oberon S3 eternal sleep or Arash/Chen Gong sacrifice
    STAR_GEN_OR_UTILITY
}

enum class ServantRole {
    PRIMARY_CARRY,
    SECONDARY_DPS,
    SUPPORT
}

enum class AppleType(val label: String) {
    COBALT("Cobalt / Blue"),
    BRONZE("Bronze"),
    SILVER("Silver"),
    GOLDEN("Golden"),
    NONE("Do Not Refill")
}

enum class CarrySlotPreference(val slotIndex: Int?) {
    AUTO_DETECT(null),
    SLOT_1(0),
    SLOT_2(1),
    SLOT_3(2)
}

enum class AutomationMode(val label: String) {
    BATTLE_AUTOPILOT("Autonomous Battle AI"),
    LOTTO_SPINNER("Lotto Box Auto-Spinner"),
    FP_SUMMONER("FP Gacha Auto-Summoner")
}

data class SupportCandidate(
    val slotIndex: Int,
    val servantSimilarity: Double,
    val ceSimilarity: Double,
    val isMlbCe: Boolean,
    val hasMaxSkills: Boolean
)

data class LottoScreenState(
    val canSpinTen: Boolean,
    val canResetBox: Boolean,
    val isInventoryFull: Boolean
)

data class SkillState(
    val servantSlot: Int,          // 0, 1, 2
    val skillIndex: Int,           // 0, 1, 2 (within the Servant)
    val isAvailable: Boolean,
    val category: SkillCategory,
    val isTargeted: Boolean = false,
    val estimatedBatteryPercent: Int = 0
) {
    /** Global skill slot index 0..8 matching FGO's 9 frontline skill buttons. */
    val globalIndex: Int get() = servantSlot * 3 + skillIndex
}

data class MasterSkillState(
    val skillIndex: Int,           // 0, 1, 2
    val isAvailable: Boolean,
    val category: SkillCategory,
    val isOrderChange: Boolean = false,
    val isTargeted: Boolean = false
)

data class ServantState(
    val slotIndex: Int,            // 0, 1, 2
    val npGaugePercent: Int,       // 0..300
    val hasClassAdvantage: Boolean = false,
    val isAoeNp: Boolean = true,
    val skills: List<SkillState> = emptyList(),
    val hpRatio: Double = 1.0,
    val isStunnedOrDisabled: Boolean = false
) {
    val canFireNp: Boolean get() = npGaugePercent >= 100 && !isStunnedOrDisabled
}

data class EnemyState(
    val slotIndex: Int,            // 0 (left), 1 (middle), 2 (right)
    val isAlive: Boolean,
    val estimatedHp: Long,
    val isNpChargeFull: Boolean = false,
    val isTargeted: Boolean = false
)

data class CommandCard(
    val id: Int,                   // 0..4 for face cards, 5..7 for NP cards (servant slot + 5)
    val ownerSlot: Int,            // 0, 1, 2
    val color: CardColor,
    val isNp: Boolean = false,
    val affinity: CardAffinity = CardAffinity.NEUTRAL,
    val critPercent: Int = 0,      // 0..100
    val isSupportOrDebuffNp: Boolean = false
)

data class BattleSnapshot(
    val phase: BattlePhase,
    val currentWave: Int = 1,
    val totalWaves: Int = 3,
    val turnNumber: Int = 1,
    val servants: List<ServantState> = emptyList(),
    val enemies: List<EnemyState> = emptyList(),
    val masterSkills: List<MasterSkillState> = emptyList(),
    val faceCards: List<CommandCard> = emptyList(),
    val npCards: List<CommandCard> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis()
) {
    val totalAliveEnemyHp: Long
        get() = enemies.filter { it.isAlive }.sumOf { it.estimatedHp }

    val highestHpEnemy: EnemyState?
        get() = enemies.filter { it.isAlive }.maxByOrNull { it.estimatedHp }

    val anyEnemyHasFullCharge: Boolean
        get() = enemies.any { it.isAlive && it.isNpChargeFull }
}

/**
 * Configurable parameters for the Autonomous AI Brain.
 */
data class AutopilotConfig(
    val mode: AutomationMode = AutomationMode.BATTLE_AUTOPILOT,
    val mopUpHpThreshold: Long = 25_000L,
    val preferArtsNpGainOnMopUp: Boolean = true,
    val autoBossTargetLock: Boolean = true,
    val holdDangerSkillsUntilFinalWave: Boolean = true,
    val allowOverchargeNpChaining: Boolean = true,
    val preferredCarrySlot: CarrySlotPreference = CarrySlotPreference.AUTO_DETECT,
    val preferredApple: AppleType = AppleType.COBALT,
    val requireMlbSupportCe: Boolean = false,
    val requireMaxSupportSkills: Boolean = true,
    val maxSupportScrolls: Int = 3,
    val maxAutoRuns: Int = 50,
    val humanizerJitterRadiusRatio: Float = 0.28f
)

/**
 * High-level semantic actions produced by AutonomousBattleBrain or recorded by WatchAndLearnEngine.
 */
sealed class BattleAction {
    data class TapEnemyTarget(val enemySlot: Int) : BattleAction()
    data class UseServantSkill(val servantSlot: Int, val skillIndex: Int, val targetServantSlot: Int? = null) : BattleAction()
    data class SelectSkillTarget(val targetServantSlot: Int) : BattleAction()
    data class UseMasterSkill(val skillIndex: Int, val targetServantSlot: Int? = null) : BattleAction()
    data class OrderChangeSwap(val frontSlot: Int, val backSlot: Int) : BattleAction()
    data object OpenAttackMenu : BattleAction()
    data class ExecuteCardChain(val cardIds: List<Int>, val summary: String) : BattleAction()
    data object TapResultNext : BattleAction()
    data object TapRepeatQuest : BattleAction()
    data class RefillApple(val appleType: AppleType) : BattleAction()
    data object PickBestSupport : BattleAction()
    data class SelectSupportSlot(val slotIndex: Int) : BattleAction()
    data object ScrollSupportList : BattleAction()
    data object RefreshSupportList : BattleAction()
    data object TapLottoSpin : BattleAction()
    data object TapLottoReset : BattleAction()
    data class Wait(val reason: String) : BattleAction()
}

data class DecisionResult(
    val action: BattleAction,
    val thoughtBubble: String,
    val isMopUpMode: Boolean = false
)
