package com.chaldea.autopilot.ai

import com.chaldea.autopilot.domain.*

/**
 * Automatically classifies frontline Servants into PRIMARY_CARRY, SECONDARY_DPS, or SUPPORT
 * so targeted buffs and NP batteries never get wasted on support casters.
 */
object RoleClassifier {

    fun classifyParty(
        servants: List<ServantState>,
        config: AutopilotConfig
    ): Map<Int, ServantRole> {
        if (servants.isEmpty()) return emptyMap()

        val preferredSlot = config.preferredCarrySlot.slotIndex
        if (preferredSlot != null && servants.any { it.slotIndex == preferredSlot }) {
            return servants.associate { servant ->
                val role = when {
                    servant.slotIndex == preferredSlot -> ServantRole.PRIMARY_CARRY
                    isLikelySupport(servant) -> ServantRole.SUPPORT
                    else -> ServantRole.SECONDARY_DPS
                }
                servant.slotIndex to role
            }
        }

        // Score each Servant for Primary Carry likelihood
        val scores = servants.associate { s ->
            var score = 0.0
            if (s.hasClassAdvantage) score += 50.0
            if (s.npGaugePercent > 0) score += 20.0 + (s.npGaugePercent * 0.1)
            if (s.isAoeNp) score += 10.0

            // Targeted batteries strongly indicate a Support unit (Castoria, Koyanskaya, Skadi, Oberon, Waver)
            val targetedSupportSkills = s.skills.count { it.isTargeted && it.category == SkillCategory.NP_BATTERY }
            score -= targetedSupportSkills * 35.0

            // Self-only offensive buffs strongly indicate a DPS unit
            val selfOffensiveBuffs = s.skills.count { !it.isTargeted && it.category == SkillCategory.OFFENSIVE_BUFF }
            score += selfOffensiveBuffs * 18.0

            // Slight tie-breaker preference for Slot 1 / Slot 2 (standard farming placement)
            score += (3 - s.slotIndex) * 2.0
            s.slotIndex to score
        }

        val carrySlot = scores.maxByOrNull { it.value }?.key ?: servants.first().slotIndex

        return servants.associate { servant ->
            val role = when {
                servant.slotIndex == carrySlot -> ServantRole.PRIMARY_CARRY
                isLikelySupport(servant) -> ServantRole.SUPPORT
                else -> ServantRole.SECONDARY_DPS
            }
            servant.slotIndex to role
        }
    }

    private fun isLikelySupport(servant: ServantState): Boolean {
        val targetedBatteries = servant.skills.count { it.isTargeted && it.category == SkillCategory.NP_BATTERY }
        val dangerSkills = servant.skills.count { it.category == SkillCategory.DANGER_FINAL_WAVE_ONLY }
        return (targetedBatteries >= 1 || dangerSkills >= 1) && !servant.hasClassAdvantage
    }

    /**
     * Checks whether a skill is allowed in the current wave.
     * Enforces the Danger Skill guardrail (e.g., Oberon S3 or sacrifice skills only on Final Wave).
     */
    fun isSkillAllowedInWave(
        skill: SkillState,
        currentWave: Int,
        totalWaves: Int,
        config: AutopilotConfig
    ): Boolean {
        if (!skill.isAvailable) return false
        if (skill.category == SkillCategory.DANGER_FINAL_WAVE_ONLY && config.holdDangerSkillsUntilFinalWave) {
            return currentWave >= totalWaves
        }
        return true
    }
}
