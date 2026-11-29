package com.chaldea.autopilot.ai

import com.chaldea.autopilot.domain.*

/**
 * The Master Autonomous Decision Engine.
 * Unlike traditional FGA (which replays blind user-recorded macros), this engine reads
 * live battle state and automatically decides:
 *  1. Auto-Boss Target Lock (locks crosshair onto the highest-HP enemy)
 *  2. Mop-Up Mode (holds NPs & skills on low-HP Wave 1/2 stragglers, refills NP with Arts/Quick)
 *  3. Carry vs. Support Routing & Danger Skill Guardrails (e.g. Oberon S3 restricted to Wave 3)
 *  4. Smart NP Charging & Buff Stacking (only casts batteries when Carry needs charge)
 *  5. 336-Permutation Command Card Optimizer
 *  6. Watch & Learn Hybrid Replay with autonomous straggler recovery
 *  7. Double-Tap / Animation Re-Entry Guard per turn
 */
class AutonomousBattleBrain {

    private var lastWaveLockAttempted: Int = -1
    private val executedLearnedIndices = mutableSetOf<Int>()
    private val castSkillsInCurrentTurn = mutableSetOf<Int>()
    private var pendingNpGainThisTurn: Int = 0
    private var trackedWaveTurn: Pair<Int, Int> = -1 to -1
    val supportNavigator = SupportScreenNavigator()

    fun resetForNewQuest() {
        lastWaveLockAttempted = -1
        executedLearnedIndices.clear()
        castSkillsInCurrentTurn.clear()
        pendingNpGainThisTurn = 0
        trackedWaveTurn = -1 to -1
        supportNavigator.reset()
    }

    fun decideForMode(
        snapshot: BattleSnapshot,
        config: AutopilotConfig = AutopilotConfig(),
        learnedProfile: LearnedWaveProfile? = null,
        supportCandidates: List<SupportCandidate> = emptyList(),
        lottoState: LottoScreenState? = null,
        nowMs: Long = System.currentTimeMillis()
    ): DecisionResult {
        if (config.mode != AutomationMode.BATTLE_AUTOPILOT && lottoState != null) {
            return LottoAndGachaBrain.decideLottoAction(lottoState, config.mode)
        }
        if (snapshot.phase == BattlePhase.SUPPORT_SELECT_SCREEN && supportCandidates.isNotEmpty()) {
            resetForNewQuest()
            return supportNavigator.decideSupportAction(supportCandidates, config, nowMs)
        }
        return decideNextAction(snapshot, config, learnedProfile)
    }

    fun decideNextAction(
        snapshot: BattleSnapshot,
        config: AutopilotConfig = AutopilotConfig(),
        learnedProfile: LearnedWaveProfile? = null
    ): DecisionResult {
        val currentWaveTurn = snapshot.currentWave to snapshot.turnNumber
        if (currentWaveTurn != trackedWaveTurn) {
            castSkillsInCurrentTurn.clear()
            pendingNpGainThisTurn = 0
            trackedWaveTurn = currentWaveTurn
        }

        return when (snapshot.phase) {
            BattlePhase.TRANSITION_LOADING -> DecisionResult(
                BattleAction.Wait("Waiting for wave/animation transition"),
                "Transitioning..."
            )
            BattlePhase.RESULT_SCREEN -> {
                resetForNewQuest()
                DecisionResult(
                    BattleAction.TapResultNext,
                    "Battle cleared -> Advancing loot screen"
                )
            }
            BattlePhase.APPLE_REFILL_DIALOG -> DecisionResult(
                BattleAction.RefillApple(config.preferredApple),
                "AP empty -> Refilling with ${config.preferredApple.label}"
            )
            BattlePhase.SUPPORT_SELECT_SCREEN -> {
                resetForNewQuest()
                DecisionResult(
                    BattleAction.PickBestSupport,
                    "Support screen -> Picking top compatible Support"
                )
            }
            BattlePhase.TARGET_SELECT_PHASE -> decideSkillTarget(snapshot, config)
            BattlePhase.ORDER_CHANGE_PHASE -> DecisionResult(
                BattleAction.Wait("Order Change popup open"),
                "Order Change active"
            )
            BattlePhase.SKILL_PHASE -> decideSkillPhase(snapshot, config, learnedProfile)
            BattlePhase.CARD_PHASE -> {
                castSkillsInCurrentTurn.clear()
                pendingNpGainThisTurn = 0
                decideCardPhase(snapshot, config)
            }
        }
    }

    private fun decideSkillTarget(
        snapshot: BattleSnapshot,
        config: AutopilotConfig
    ): DecisionResult {
        val roles = RoleClassifier.classifyParty(snapshot.servants, config)
        val carrySlot = roles.entries.firstOrNull { it.value == ServantRole.PRIMARY_CARRY }?.key ?: 0
        return DecisionResult(
            BattleAction.SelectSkillTarget(carrySlot),
            "W${snapshot.currentWave}/${snapshot.totalWaves} | Targeting Primary Carry (Slot ${carrySlot + 1})"
        )
    }

    private fun decideSkillPhase(
        snapshot: BattleSnapshot,
        config: AutopilotConfig,
        learnedProfile: LearnedWaveProfile?
    ): DecisionResult {
        val roles = RoleClassifier.classifyParty(snapshot.servants, config)
        val isFinalWave = snapshot.currentWave >= snapshot.totalWaves
        val totalEnemyHp = snapshot.totalAliveEnemyHp

        // 1. Check Watch & Learn hybrid learned step for this wave/turn
        if (learnedProfile != null) {
            val learnedStepIndex = findNextLearnedStepIndex(learnedProfile, snapshot)
            if (learnedStepIndex != null) {
                val step = learnedProfile.steps[learnedStepIndex]
                executedLearnedIndices.add(learnedStepIndex)
                if (step.action is BattleAction.UseServantSkill) {
                    castSkillsInCurrentTurn.add(step.action.servantSlot * 3 + step.action.skillIndex)
                }
                return DecisionResult(
                    step.action,
                    "W${snapshot.currentWave}/${snapshot.totalWaves} [Learned] Executing recorded step"
                )
            }
        }

        // 2. Improvement #2: "Mop-Up Mode" Overkill & Straggler Protection
        val isMopUp = !isFinalWave &&
            totalEnemyHp > 0 &&
            totalEnemyHp <= config.mopUpHpThreshold
        if (isMopUp) {
            return DecisionResult(
                BattleAction.OpenAttackMenu,
                "W${snapshot.currentWave}/${snapshot.totalWaves} [Mop-Up] ${formatHp(totalEnemyHp)} HP left -> Holding skills/NPs",
                isMopUpMode = true
            )
        }

        // 3. Improvement #3: Auto-Boss Target Lock
        if (config.autoBossTargetLock && snapshot.currentWave != lastWaveLockAttempted) {
            val boss = snapshot.highestHpEnemy
            val currentTarget = snapshot.enemies.firstOrNull { it.isAlive && it.isTargeted }
            if (boss != null && (currentTarget == null || currentTarget.slotIndex != boss.slotIndex)) {
                val aliveCount = snapshot.enemies.count { it.isAlive }
                if (aliveCount > 1) {
                    lastWaveLockAttempted = snapshot.currentWave
                    return DecisionResult(
                        BattleAction.TapEnemyTarget(boss.slotIndex),
                        "W${snapshot.currentWave}/${snapshot.totalWaves} [Boss Lock] Locking #${boss.slotIndex + 1} (${formatHp(boss.estimatedHp)} HP)"
                    )
                }
            }
            lastWaveLockAttempted = snapshot.currentWave
        }

        val carry = snapshot.servants.firstOrNull { roles[it.slotIndex] == ServantRole.PRIMARY_CARRY }
            ?: snapshot.servants.firstOrNull()
        val effectiveCarryNp = (carry?.npGaugePercent ?: 0) + pendingNpGainThisTurn

        // 4. Survival Guard: If an enemy has full NP charge diamonds, cast Evade/Invincibility
        if (snapshot.anyEnemyHasFullCharge) {
            val defenseSkill = findAvailableSkill(snapshot, SkillCategory.DEFENSIVE_SURVIVAL, config)
            if (defenseSkill != null) {
                castSkillsInCurrentTurn.add(defenseSkill.globalIndex)
                val target = if (defenseSkill.isTargeted) carry?.slotIndex else null
                return DecisionResult(
                    BattleAction.UseServantSkill(defenseSkill.servantSlot, defenseSkill.skillIndex, target),
                    "W${snapshot.currentWave}/${snapshot.totalWaves} [Danger] Enemy NP full -> Casting survival skill"
                )
            }
        }

        // 5. Smart NP Battery Routing: Account for pending mid-animation batteries so second battery is not wasted
        if (carry != null && effectiveCarryNp < 100) {
            val batterySkill = findBestBatteryForCarry(snapshot, carry, effectiveCarryNp, config)
            if (batterySkill != null) {
                castSkillsInCurrentTurn.add(batterySkill.globalIndex)
                pendingNpGainThisTurn += batterySkill.estimatedBatteryPercent
                val target = if (batterySkill.isTargeted) carry.slotIndex else null
                return DecisionResult(
                    BattleAction.UseServantSkill(batterySkill.servantSlot, batterySkill.skillIndex, target),
                    "W${snapshot.currentWave}/${snapshot.totalWaves} | Carry NP $effectiveCarryNp% -> Casting +${batterySkill.estimatedBatteryPercent}% Battery"
                )
            }
        }

        // 6. Offensive Buffs: Pop Offensive buffs when Carry is ready to fire NP (or on Final Wave)
        val shouldUnleashOffense = (effectiveCarryNp >= 100 && carry?.isStunnedOrDisabled != true) || isFinalWave
        if (shouldUnleashOffense) {
            val offensiveSkill = findAvailableSkill(snapshot, SkillCategory.OFFENSIVE_BUFF, config)
            if (offensiveSkill != null) {
                castSkillsInCurrentTurn.add(offensiveSkill.globalIndex)
                val target = if (offensiveSkill.isTargeted) carry?.slotIndex else null
                return DecisionResult(
                    BattleAction.UseServantSkill(offensiveSkill.servantSlot, offensiveSkill.skillIndex, target),
                    "W${snapshot.currentWave}/${snapshot.totalWaves} | Carry ready -> Stacking offensive buff"
                )
            }
        }

        // 7. Danger / Final Wave Finisher Skills (e.g. Oberon Skill 3) strictly on Final Wave
        if (isFinalWave) {
            val dangerSkill = findAvailableSkill(snapshot, SkillCategory.DANGER_FINAL_WAVE_ONLY, config)
            if (dangerSkill != null) {
                castSkillsInCurrentTurn.add(dangerSkill.globalIndex)
                val target = if (dangerSkill.isTargeted) carry?.slotIndex else null
                return DecisionResult(
                    BattleAction.UseServantSkill(dangerSkill.servantSlot, dangerSkill.skillIndex, target),
                    "W${snapshot.currentWave}/${snapshot.totalWaves} [Final Wave] Unleashing finisher buff on Carry"
                )
            }

            val masterOffense = snapshot.masterSkills.firstOrNull {
                it.isAvailable &&
                    !it.isOrderChange &&
                    (100 + it.skillIndex) !in castSkillsInCurrentTurn &&
                    (it.category == SkillCategory.OFFENSIVE_BUFF || it.category == SkillCategory.NP_BATTERY)
            }
            if (masterOffense != null) {
                castSkillsInCurrentTurn.add(100 + masterOffense.skillIndex)
                val target = if (masterOffense.isTargeted) carry?.slotIndex else null
                return DecisionResult(
                    BattleAction.UseMasterSkill(masterOffense.skillIndex, target),
                    "W${snapshot.currentWave}/${snapshot.totalWaves} [Final Wave] Casting Master Buff"
                )
            }
        }

        // 8. All smart skills done -> Open Attack Menu
        val carryNp = carry?.npGaugePercent ?: 0
        return DecisionResult(
            BattleAction.OpenAttackMenu,
            "W${snapshot.currentWave}/${snapshot.totalWaves} | Carry NP $carryNp% -> Attacking"
        )
    }

    private fun decideCardPhase(
        snapshot: BattleSnapshot,
        config: AutopilotConfig
    ): DecisionResult {
        val roles = RoleClassifier.classifyParty(snapshot.servants, config)
        val isFinalWave = snapshot.currentWave >= snapshot.totalWaves
        val totalEnemyHp = snapshot.totalAliveEnemyHp
        val isMopUp = !isFinalWave &&
            totalEnemyHp > 0 &&
            totalEnemyHp <= config.mopUpHpThreshold

        val bestChain = CommandCardScorer.selectBestChain(snapshot, roles, isMopUp, config)
        val modeTag = if (isMopUp) "[Mop-Up] " else ""
        return DecisionResult(
            BattleAction.ExecuteCardChain(bestChain.cardIds, bestChain.description),
            "W${snapshot.currentWave}/${snapshot.totalWaves} ${modeTag}Cards: ${bestChain.description}",
            isMopUpMode = isMopUp
        )
    }

    private fun findNextLearnedStepIndex(
        profile: LearnedWaveProfile,
        snapshot: BattleSnapshot
    ): Int? {
        for ((index, step) in profile.steps.withIndex()) {
            if (index in executedLearnedIndices) continue
            if (step.wave != snapshot.currentWave) continue
            if (step.action is BattleAction.ExecuteCardChain) continue
            if (step.action is BattleAction.UseServantSkill) {
                val globalId = step.action.servantSlot * 3 + step.action.skillIndex
                if (globalId in castSkillsInCurrentTurn) {
                    executedLearnedIndices.add(index)
                    continue
                }
                val skill = snapshot.servants
                    .firstOrNull { it.slotIndex == step.action.servantSlot }
                    ?.skills
                    ?.firstOrNull { it.skillIndex == step.action.skillIndex }
                if (skill != null && !skill.isAvailable) {
                    executedLearnedIndices.add(index)
                    continue
                }
            }
            return index
        }
        return null
    }

    private fun findBestBatteryForCarry(
        snapshot: BattleSnapshot,
        carry: ServantState,
        effectiveCarryNp: Int,
        config: AutopilotConfig
    ): SkillState? {
        val allBatteries = snapshot.servants.flatMap { it.skills }.filter { skill ->
            skill.globalIndex !in castSkillsInCurrentTurn &&
                RoleClassifier.isSkillAllowedInWave(skill, snapshot.currentWave, snapshot.totalWaves, config) &&
                skill.category == SkillCategory.NP_BATTERY &&
                (skill.isTargeted || skill.servantSlot == carry.slotIndex)
        }
        if (allBatteries.isEmpty()) return null

        val deficit = 100 - effectiveCarryNp
        return allBatteries.minByOrNull { skill ->
            val overshoot = kotlin.math.abs(skill.estimatedBatteryPercent - deficit)
            val selfPenalty = if (skill.servantSlot == carry.slotIndex) 0 else 5
            overshoot + selfPenalty
        }
    }

    private fun findAvailableSkill(
        snapshot: BattleSnapshot,
        category: SkillCategory,
        config: AutopilotConfig
    ): SkillState? {
        return snapshot.servants
            .flatMap { it.skills }
            .firstOrNull { skill ->
                skill.globalIndex !in castSkillsInCurrentTurn &&
                    skill.category == category &&
                    RoleClassifier.isSkillAllowedInWave(skill, snapshot.currentWave, snapshot.totalWaves, config)
            }
    }

    private fun formatHp(hp: Long): String {
        return if (hp >= 1_000) "${hp / 1_000}k" else hp.toString()
    }
}
