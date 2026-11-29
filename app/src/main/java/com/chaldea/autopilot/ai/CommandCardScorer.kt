package com.chaldea.autopilot.ai

import com.chaldea.autopilot.domain.*

data class CardChainEvaluation(
    val cardIds: List<Int>,
    val score: Double,
    val description: String
)

/**
 * Evaluates all legal 3-card permutations (P(8,3) = 336 max) using exact FGO mechanics:
 * - Slot multipliers: Card 1 (1.0x), Card 2 (1.2x), Card 3 (1.4x)
 * - First-card lead bonuses: Buster (+50% dmg), Arts (+NP gain), Quick (+Crit/Stars)
 * - Chain bonuses: Brave Chain (+Extra Attack), Buster Chain (+20% ATK), Arts Chain (+20% NP), Quick Chain (+10 Stars)
 * - Class affinity (WEAK 2.0x vs RESIST 0.5x) & Critical Star probability
 * - Mop-Up Mode: strictly forbids NPs and maximizes Arts/Quick NP/Star refund
 */
object CommandCardScorer {

    private val slotMultipliers = doubleArrayOf(1.0, 1.2, 1.4)

    fun selectBestChain(
        snapshot: BattleSnapshot,
        roles: Map<Int, ServantRole>,
        isMopUpMode: Boolean,
        config: AutopilotConfig
    ): CardChainEvaluation {
        val readyNps = if (isMopUpMode) {
            emptyList()
        } else {
            snapshot.npCards.filter { npCard ->
                snapshot.servants.any { it.slotIndex == npCard.ownerSlot && it.canFireNp }
            }
        }

        val pool = readyNps + snapshot.faceCards
        if (pool.size < 3) {
            val fallbackIds = pool.map { it.id }
            return CardChainEvaluation(fallbackIds, 0.0, "Fallback (${fallbackIds.size} cards)")
        }

        var bestEval: CardChainEvaluation? = null

        val n = pool.size
        for (i in 0 until n) {
            for (j in 0 until n) {
                if (j == i) continue
                for (k in 0 until n) {
                    if (k == i || k == j) continue
                    val chain = listOf(pool[i], pool[j], pool[k])
                    val eval = scoreChain(chain, roles, isMopUpMode, config)
                    if (bestEval == null || eval.score > bestEval.score) {
                        bestEval = eval
                    }
                }
            }
        }

        return bestEval ?: CardChainEvaluation(
            snapshot.faceCards.take(3).map { it.id },
            0.0,
            "Default Face Chain"
        )
    }

    private fun scoreChain(
        chain: List<CommandCard>,
        roles: Map<Int, ServantRole>,
        isMopUpMode: Boolean,
        config: AutopilotConfig
    ): CardChainEvaluation {
        val c1 = chain[0]
        val c2 = chain[1]
        val c3 = chain[2]

        var totalScore = 0.0
        val preferNpGain = isMopUpMode && config.preferArtsNpGainOnMopUp

        // 1. Base & Slot-Weighted Card Values
        for (pos in 0..2) {
            val card = chain[pos]
            val slotMult = slotMultipliers[pos]
            val roleBonus = when (roles[card.ownerSlot]) {
                ServantRole.PRIMARY_CARRY -> 1.35
                ServantRole.SECONDARY_DPS -> 1.15
                else -> 0.85
            }

            if (card.isNp) {
                // Firing a ready NP is top priority outside Mop-Up mode
                val npOrderBonus = if (config.allowOverchargeNpChaining) {
                    // Support / debuff NPs prefer earlier slots so Carry gets Overcharge!
                    if (card.isSupportOrDebuffNp) (3 - pos) * 180.0 else pos * 45.0
                } else {
                    0.0
                }
                val carryPriority = if (roles[card.ownerSlot] == ServantRole.PRIMARY_CARRY) 260.0 else 0.0
                totalScore += 1800.0 + carryPriority + npOrderBonus
                continue
            }

            val affinityMult = card.affinity.damageMultiplier
            val critMult = 1.0 + (card.critPercent.coerceIn(0, 100) / 100.0)

            val cardTypeValue = if (preferNpGain) {
                when (card.color) {
                    CardColor.ARTS -> 140.0
                    CardColor.QUICK -> 105.0
                    CardColor.BUSTER -> 55.0
                }
            } else {
                when (card.color) {
                    CardColor.BUSTER -> 135.0
                    CardColor.ARTS -> 105.0
                    CardColor.QUICK -> 85.0
                }
            }

            // Place the strongest WEAK Crit card in Slot 3 (1.4x multiplier)
            totalScore += cardTypeValue * slotMult * affinityMult * critMult * roleBonus
        }

        // 2. First-Card Lead Bonus
        when (c1.color) {
            CardColor.BUSTER -> totalScore += if (preferNpGain) 20.0 else 115.0
            CardColor.ARTS -> totalScore += if (preferNpGain) 140.0 else 75.0
            CardColor.QUICK -> totalScore += if (preferNpGain) 85.0 else 45.0
        }

        // 3. Chain Bonuses (Color Chains & Brave Chain)
        val allSameColor = (c1.color == c2.color && c2.color == c3.color)
        if (allSameColor) {
            when (c1.color) {
                CardColor.BUSTER -> totalScore += if (preferNpGain) 30.0 else 210.0 // Buster Chain (+20% ATK)
                CardColor.ARTS -> totalScore += if (preferNpGain) 320.0 else 190.0  // Arts Chain (+20% NP)
                CardColor.QUICK -> totalScore += if (preferNpGain) 140.0 else 95.0  // Quick Chain (+10 Stars)
            }
        }

        // Brave Chain: All 3 cards belong to the exact same Servant -> free 4th Extra Attack
        val isBraveChain = (c1.ownerSlot == c2.ownerSlot && c2.ownerSlot == c3.ownerSlot)
        if (isBraveChain) {
            val ownerMult = if (roles[c1.ownerSlot] == ServantRole.PRIMARY_CARRY) 1.3 else 1.0
            totalScore += 240.0 * ownerMult
        }

        val summary = buildSummary(chain, isBraveChain, allSameColor)
        return CardChainEvaluation(chain.map { it.id }, totalScore, summary)
    }

    private fun buildSummary(
        chain: List<CommandCard>,
        isBrave: Boolean,
        isColorChain: Boolean
    ): String {
        val labels = chain.joinToString("+") { card ->
            val tag = if (card.isNp) "NP" else when (card.color) {
                CardColor.BUSTER -> "B"
                CardColor.ARTS -> "A"
                CardColor.QUICK -> "Q"
            }
            val aff = if (!card.isNp && card.affinity == CardAffinity.WEAK) "*" else ""
            val crit = if (!card.isNp && card.critPercent >= 70) "(${card.critPercent}%)" else ""
            "$tag$aff$crit"
        }
        val bonuses = buildList {
            if (isColorChain) add("${chain[0].color.name.lowercase().replaceFirstChar { it.uppercase() }} Chain")
            if (isBrave) add("Brave")
        }
        return if (bonuses.isEmpty()) labels else "$labels [${bonuses.joinToString(", ")}]"
    }
}
