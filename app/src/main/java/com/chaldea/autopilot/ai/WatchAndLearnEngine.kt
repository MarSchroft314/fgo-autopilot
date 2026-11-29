package com.chaldea.autopilot.ai

import com.chaldea.autopilot.domain.*
import com.chaldea.autopilot.viewport.GameViewport

data class LearnedStep(
    val wave: Int,
    val turnInWave: Int,
    val action: BattleAction
)

data class LearnedWaveProfile(
    val profileName: String,
    val steps: List<LearnedStep>
)

/**
 * Improvement #5: "Watch & Learn" Hybrid Engine.
 * Lets the user manually play 1 run while observing taps, converts raw coordinates
 * into semantic wave-aware actions, and serializes/deserializes cleanly in pure Kotlin
 * (no Android org.json stubs required) for full portability and unit testing.
 */
class WatchAndLearnEngine(
    private val viewport: GameViewport
) {
    private var isRecording = false
    private val recordedSteps = mutableListOf<LearnedStep>()
    private var currentWave = 1
    private var currentTurnInWave = 1
    private var pendingSkillAction: Pair<Int, Int>? = null
    private var pendingMasterSkill: Int? = null
    private var pendingOrderFrontSlot: Int? = null
    private val selectedCardIds = mutableListOf<Int>()

    var activeProfile: LearnedWaveProfile? = null
        private set

    fun startRecording() {
        isRecording = true
        recordedSteps.clear()
        currentWave = 1
        currentTurnInWave = 1
        pendingSkillAction = null
        pendingMasterSkill = null
        pendingOrderFrontSlot = null
        selectedCardIds.clear()
    }

    fun stopAndFinalize(profileName: String = "Learned Quest Rotation"): LearnedWaveProfile {
        isRecording = false
        val profile = LearnedWaveProfile(profileName, recordedSteps.toList())
        activeProfile = profile
        return profile
    }

    fun loadProfile(profile: LearnedWaveProfile) {
        activeProfile = profile
    }

    fun clearProfile() {
        activeProfile = null
        recordedSteps.clear()
    }

    fun isCurrentlyRecording(): Boolean = isRecording

    /**
     * Observes a user tap during Watch & Learn mode and maps it to a semantic BattleAction.
     */
    fun onUserTap(
        phase: BattlePhase,
        wave: Int,
        x: Float,
        y: Float
    ): BattleAction? {
        if (!isRecording) return null
        if (wave != currentWave) {
            currentWave = wave
            currentTurnInWave = 1
        }

        if (phase == BattlePhase.ORDER_CHANGE_PHASE) {
            for (slot in 0..5) {
                if (viewport.orderChangeSlot(slot).contains(x, y)) {
                    if (slot <= 2 && pendingOrderFrontSlot == null) {
                        pendingOrderFrontSlot = slot
                    } else if (slot >= 3 && pendingOrderFrontSlot != null) {
                        val front = pendingOrderFrontSlot!!
                        pendingOrderFrontSlot = null
                        val swap = BattleAction.OrderChangeSwap(front, slot)
                        recordedSteps.add(LearnedStep(currentWave, currentTurnInWave, swap))
                        return swap
                    }
                    return null
                }
            }
            return null
        }

        val token = viewport.reverseMapRegion(phase, x, y) ?: return null

        val action: BattleAction? = when {
            token.startsWith("ENEMY_") -> {
                val enemySlot = token.removePrefix("ENEMY_").toInt()
                BattleAction.TapEnemyTarget(enemySlot)
            }
            token.startsWith("SKILL_") -> {
                val parts = token.split("_")
                val s = parts[1].toInt()
                val k = parts[2].toInt()
                pendingSkillAction = s to k
                BattleAction.UseServantSkill(s, k, null)
            }
            token.startsWith("TARGET_SERVANT_") -> {
                val target = token.removePrefix("TARGET_SERVANT_").toInt()
                val pending = pendingSkillAction
                val mPending = pendingMasterSkill
                pendingSkillAction = null
                pendingMasterSkill = null
                when {
                    pending != null -> {
                        if (recordedSteps.lastOrNull()?.action is BattleAction.UseServantSkill) {
                            recordedSteps.removeAt(recordedSteps.lastIndex)
                        }
                        BattleAction.UseServantSkill(pending.first, pending.second, target)
                    }
                    mPending != null -> {
                        if (recordedSteps.lastOrNull()?.action is BattleAction.UseMasterSkill) {
                            recordedSteps.removeAt(recordedSteps.lastIndex)
                        }
                        BattleAction.UseMasterSkill(mPending, target)
                    }
                    else -> BattleAction.SelectSkillTarget(target)
                }
            }
            token.startsWith("MASTER_SKILL_") -> {
                val m = token.removePrefix("MASTER_SKILL_").toInt()
                pendingMasterSkill = m
                BattleAction.UseMasterSkill(m, null)
            }
            token == "ATTACK" -> {
                selectedCardIds.clear()
                BattleAction.OpenAttackMenu
            }
            token.startsWith("NP_") -> {
                val s = token.removePrefix("NP_").toInt()
                selectedCardIds.add(5 + s)
                maybeFinishCardSelection()
            }
            token.startsWith("CARD_") -> {
                val c = token.removePrefix("CARD_").toInt()
                selectedCardIds.add(c)
                maybeFinishCardSelection()
            }
            else -> null
        }

        if (action != null) {
            recordedSteps.add(LearnedStep(currentWave, currentTurnInWave, action))
            if (action is BattleAction.ExecuteCardChain) {
                currentTurnInWave++
            }
        }
        return action
    }

    private fun maybeFinishCardSelection(): BattleAction? {
        if (selectedCardIds.size < 3) return null
        val chain = selectedCardIds.take(3).toList()
        selectedCardIds.clear()
        return BattleAction.ExecuteCardChain(chain, "Learned Chain ${chain.joinToString("+")}")
    }

    fun toJson(profile: LearnedWaveProfile): String {
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"profileName\": \"").append(escapeJson(profile.profileName)).append("\",\n")
        sb.append("  \"steps\": [\n")
        profile.steps.forEachIndexed { idx, step ->
            val fields = mutableListOf(
                "\"wave\": ${step.wave}",
                "\"turn\": ${step.turnInWave}"
            )
            when (val a = step.action) {
                is BattleAction.TapEnemyTarget -> {
                    fields.add("\"type\": \"ENEMY\"")
                    fields.add("\"slot\": ${a.enemySlot}")
                }
                is BattleAction.UseServantSkill -> {
                    fields.add("\"type\": \"SKILL\"")
                    fields.add("\"servant\": ${a.servantSlot}")
                    fields.add("\"skill\": ${a.skillIndex}")
                    fields.add("\"target\": ${a.targetServantSlot ?: -1}")
                }
                is BattleAction.SelectSkillTarget -> {
                    fields.add("\"type\": \"TARGET\"")
                    fields.add("\"target\": ${a.targetServantSlot}")
                }
                is BattleAction.UseMasterSkill -> {
                    fields.add("\"type\": \"MASTER\"")
                    fields.add("\"skill\": ${a.skillIndex}")
                    fields.add("\"target\": ${a.targetServantSlot ?: -1}")
                }
                is BattleAction.OrderChangeSwap -> {
                    fields.add("\"type\": \"ORDER_CHANGE\"")
                    fields.add("\"front\": ${a.frontSlot}")
                    fields.add("\"back\": ${a.backSlot}")
                }
                is BattleAction.OpenAttackMenu -> fields.add("\"type\": \"ATTACK\"")
                is BattleAction.ExecuteCardChain -> {
                    fields.add("\"type\": \"CHAIN\"")
                    fields.add("\"cards\": [${a.cardIds.joinToString(",")}]")
                }
                is BattleAction.TapResultNext -> fields.add("\"type\": \"RESULT_NEXT\"")
                is BattleAction.TapRepeatQuest -> fields.add("\"type\": \"REPEAT_QUEST\"")
                is BattleAction.RefillApple -> {
                    fields.add("\"type\": \"REFILL_APPLE\"")
                    fields.add("\"apple\": \"${a.appleType.name}\"")
                }
                is BattleAction.PickBestSupport -> fields.add("\"type\": \"PICK_SUPPORT\"")
                is BattleAction.SelectSupportSlot -> {
                    fields.add("\"type\": \"SELECT_SUPPORT\"")
                    fields.add("\"slot\": ${a.slotIndex}")
                }
                is BattleAction.ScrollSupportList -> fields.add("\"type\": \"SCROLL_SUPPORT\"")
                is BattleAction.RefreshSupportList -> fields.add("\"type\": \"REFRESH_SUPPORT\"")
                is BattleAction.TapLottoSpin -> fields.add("\"type\": \"LOTTO_SPIN\"")
                is BattleAction.TapLottoReset -> fields.add("\"type\": \"LOTTO_RESET\"")
                is BattleAction.Wait -> {
                    fields.add("\"type\": \"WAIT\"")
                    fields.add("\"reason\": \"${escapeJson(a.reason)}\"")
                }
            }
            sb.append("    { ").append(fields.joinToString(", ")).append(" }")
            if (idx < profile.steps.lastIndex) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ]\n}")
        return sb.toString()
    }

    fun fromJson(json: String): LearnedWaveProfile {
        val nameMatch = Regex("\"profileName\"\\s*:\\s*\"((?:\\\\.|[^\"])*)\"").find(json)
        val profileName = nameMatch?.groupValues?.get(1)?.let(::unescapeJson) ?: "Learned Quest Rotation"

        val steps = mutableListOf<LearnedStep>()
        val stepsBlock = Regex("\"steps\"\\s*:\\s*\\[(.*)]", RegexOption.DOT_MATCHES_ALL).find(json)?.groupValues?.get(1)
            ?: return LearnedWaveProfile(profileName, emptyList())

        val objRegex = Regex("\\{([^}]*)}")
        for (match in objRegex.findAll(stepsBlock)) {
            val body = match.groupValues[1]
            val wave = extractInt(body, "wave") ?: 1
            val turn = extractInt(body, "turn") ?: 1
            val type = extractString(body, "type") ?: continue

            val action: BattleAction? = when (type) {
                "ENEMY" -> BattleAction.TapEnemyTarget(extractInt(body, "slot") ?: 0)
                "SKILL" -> {
                    val t = extractInt(body, "target") ?: -1
                    BattleAction.UseServantSkill(
                        extractInt(body, "servant") ?: 0,
                        extractInt(body, "skill") ?: 0,
                        if (t >= 0) t else null
                    )
                }
                "TARGET" -> BattleAction.SelectSkillTarget(extractInt(body, "target") ?: 0)
                "MASTER" -> {
                    val t = extractInt(body, "target") ?: -1
                    BattleAction.UseMasterSkill(extractInt(body, "skill") ?: 0, if (t >= 0) t else null)
                }
                "ORDER_CHANGE" -> BattleAction.OrderChangeSwap(
                    extractInt(body, "front") ?: 0,
                    extractInt(body, "back") ?: 3
                )
                "ATTACK" -> BattleAction.OpenAttackMenu
                "CHAIN" -> {
                    val cardsStr = Regex("\"cards\"\\s*:\\s*\\[([^\\]]*)]").find(body)?.groupValues?.get(1) ?: ""
                    val ids = cardsStr.split(",").mapNotNull { it.trim().toIntOrNull() }
                    BattleAction.ExecuteCardChain(ids, "Learned Chain ${ids.joinToString("+")}")
                }
                "RESULT_NEXT" -> BattleAction.TapResultNext
                "REPEAT_QUEST" -> BattleAction.TapRepeatQuest
                "REFILL_APPLE" -> {
                    val appleName = extractString(body, "apple") ?: AppleType.COBALT.name
                    val apple = AppleType.entries.firstOrNull { it.name == appleName } ?: AppleType.COBALT
                    BattleAction.RefillApple(apple)
                }
                "PICK_SUPPORT" -> BattleAction.PickBestSupport
                "SELECT_SUPPORT" -> BattleAction.SelectSupportSlot(extractInt(body, "slot") ?: 0)
                "SCROLL_SUPPORT" -> BattleAction.ScrollSupportList
                "REFRESH_SUPPORT" -> BattleAction.RefreshSupportList
                "LOTTO_SPIN" -> BattleAction.TapLottoSpin
                "LOTTO_RESET" -> BattleAction.TapLottoReset
                "WAIT" -> BattleAction.Wait(extractString(body, "reason") ?: "Waiting")
                else -> null
            }
            if (action != null) {
                steps.add(LearnedStep(wave, turn, action))
            }
        }
        return LearnedWaveProfile(profileName, steps)
    }

    private fun extractInt(body: String, key: String): Int? =
        Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull()

    private fun extractString(body: String, key: String): String? =
        Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"])*)\"").find(body)?.groupValues?.get(1)?.let(::unescapeJson)

    private fun escapeJson(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")

    private fun unescapeJson(s: String): String =
        s.replace("\\n", "\n").replace("\\\"", "\"").replace("\\\\", "\\")
}
