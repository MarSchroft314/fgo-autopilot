package com.chaldea.autopilot.vision

import android.graphics.Bitmap
import android.graphics.Color
import com.chaldea.autopilot.domain.*
import com.chaldea.autopilot.viewport.GameViewport
import com.chaldea.autopilot.viewport.RegionBounds
import kotlin.math.abs

/**
 * Live On-Device Computer Vision Analyzer.
 * Inspects MediaProjection frames across the dynamic 16:9 GameViewport to build a
 * structured BattleSnapshot without requiring external servers or pre-recorded scripts.
 */
class BattleScreenAnalyzer(
    private val viewport: GameViewport,
    private val snipper: TemplateSnipper? = null
) {
    private var lastConfirmedWave: Int = 1

    fun resetWaveTracking() {
        lastConfirmedWave = 1
    }

    fun analyze(frame: Bitmap): BattleSnapshot {
        val phase = detectPhase(frame)
        return when (phase) {
            BattlePhase.SKILL_PHASE -> analyzeSkillPhase(frame)
            BattlePhase.CARD_PHASE -> analyzeCardPhase(frame)
            BattlePhase.RESULT_SCREEN, BattlePhase.SUPPORT_SELECT_SCREEN -> {
                resetWaveTracking()
                BattleSnapshot(phase = phase)
            }
            else -> BattleSnapshot(phase = phase)
        }
    }

    private fun detectPhase(frame: Bitmap): BattlePhase {
        // 1. Check user-snipped templates first if available
        snipper?.let { s ->
            val attackSim = s.matchRegion(frame, viewport, SnipTemplateKey.ATTACK_BUTTON, viewport.attackButton)
            if (attackSim != null && attackSim >= 0.84) return BattlePhase.SKILL_PHASE

            val appleSim = s.matchRegion(frame, viewport, SnipTemplateKey.APPLE_DIALOG, viewport.rect(0.32f, 0.16f, 0.68f, 0.27f))
            if (appleSim != null && appleSim >= 0.84) return BattlePhase.APPLE_REFILL_DIALOG

            val repeatSim = s.matchRegion(frame, viewport, SnipTemplateKey.REPEAT_BUTTON, viewport.repeatQuestButton)
            if (repeatSim != null && repeatSim >= 0.84) return BattlePhase.RESULT_SCREEN

            val nextSim = s.matchRegion(frame, viewport, SnipTemplateKey.RESULT_NEXT, viewport.resultNextButton)
            if (nextSim != null && nextSim >= 0.84) return BattlePhase.RESULT_SCREEN
        }

        // 2. Zero-Setup Procedural Color & Signature Detection (works out-of-the-box on NA & JP)
        if (hasAttackButtonSignature(frame)) return BattlePhase.SKILL_PHASE
        if (hasFiveFaceCardsSignature(frame)) return BattlePhase.CARD_PHASE
        if (hasTargetPopupSignature(frame)) return BattlePhase.TARGET_SELECT_PHASE
        if (hasAppleDialogSignature(frame)) return BattlePhase.APPLE_REFILL_DIALOG
        if (hasResultNextSignature(frame)) return BattlePhase.RESULT_SCREEN

        return BattlePhase.TRANSITION_LOADING
    }

    private fun analyzeSkillPhase(frame: Bitmap): BattleSnapshot {
        val wave = estimateWaveNumber(frame)
        val enemies = (0..2).map { slot -> analyzeEnemy(frame, slot) }
        val servants = (0..2).map { slot -> analyzeServant(frame, slot) }
        val masterSkills = (0..2).map { idx ->
            MasterSkillState(
                skillIndex = idx,
                isAvailable = isRegionLit(frame, viewport.masterSkillButton(idx)),
                category = when (idx) {
                    2 -> SkillCategory.OFFENSIVE_BUFF
                    else -> SkillCategory.STAR_GEN_OR_UTILITY
                },
                isTargeted = idx == 1
            )
        }

        return BattleSnapshot(
            phase = BattlePhase.SKILL_PHASE,
            currentWave = wave,
            totalWaves = 3,
            servants = servants,
            enemies = enemies,
            masterSkills = masterSkills
        )
    }

    private fun analyzeCardPhase(frame: Bitmap): BattleSnapshot {
        val wave = estimateWaveNumber(frame)
        val enemies = (0..2).map { slot -> analyzeEnemy(frame, slot) }
        val servants = (0..2).map { slot -> analyzeServant(frame, slot) }

        val portraitSignatures = (0..4).map { idx ->
            samplePortraitFingerprint(frame, viewport.faceCardSlot(idx))
        }
        val clusteredOwners = clusterOwnerSlots(portraitSignatures)

        val faceCards = (0..4).map { idx ->
            val cardRegion = viewport.faceCardSlot(idx)
            val color = classifyCardColor(frame, cardRegion)
            val affinity = classifyAffinity(frame, viewport.faceCardAffinityRegion(idx))
            val crit = estimateCritPercent(frame, viewport.faceCardCritRegion(idx))
            CommandCard(
                id = idx,
                ownerSlot = clusteredOwners[idx],
                color = color,
                isNp = false,
                affinity = affinity,
                critPercent = crit
            )
        }

        val npCards = (0..2).map { s ->
            val npColor = classifyCardColor(frame, viewport.npCardSlot(s))
            CommandCard(
                id = 5 + s,
                ownerSlot = s,
                color = npColor,
                isNp = true,
                affinity = CardAffinity.NEUTRAL
            )
        }

        return BattleSnapshot(
            phase = BattlePhase.CARD_PHASE,
            currentWave = wave,
            totalWaves = 3,
            servants = servants,
            enemies = enemies,
            faceCards = faceCards,
            npCards = npCards
        )
    }

    private fun analyzeServant(frame: Bitmap, slot: Int): ServantState {
        val npPercent = estimateNpBarPercent(frame, viewport.servantNpBar(slot))
        val skills = (0..2).map { k ->
            val btnRegion = viewport.skillButton(slot, k)
            val available = isRegionLit(frame, btnRegion)
            val category = classifySkillIconByColor(frame, btnRegion)
            SkillState(
                servantSlot = slot,
                skillIndex = k,
                isAvailable = available,
                category = category,
                isTargeted = (category == SkillCategory.NP_BATTERY),
                estimatedBatteryPercent = if (category == SkillCategory.NP_BATTERY) 30 else 0
            )
        }
        return ServantState(
            slotIndex = slot,
            npGaugePercent = npPercent,
            skills = skills
        )
    }

    private fun analyzeEnemy(frame: Bitmap, slot: Int): EnemyState {
        val hpRegion = viewport.enemyHpRegion(slot)
        val hpFillRatio = measureGreenHpBarRatio(frame, hpRegion)
        val alive = hpFillRatio > 0.02
        // shortcut: green bar fill assumes 120k full bar, upgrade to on-device digit OCR when high-HP 90++ accuracy is needed
        val estimatedHp = if (alive) (hpFillRatio * 120_000.0).toLong().coerceAtLeast(1_500L) else 0L
        val chargeFull = hasFullRedChargeDiamond(frame, viewport.enemyChargeRegion(slot))
        val targeted = hasWhiteTargetReticle(frame, viewport.enemyTarget(slot))

        return EnemyState(
            slotIndex = slot,
            isAlive = alive,
            estimatedHp = estimatedHp,
            isNpChargeFull = chargeFull,
            isTargeted = targeted
        )
    }

    // --- Procedural CV Helpers ---

    private fun hasAttackButtonSignature(frame: Bitmap): Boolean {
        val b = viewport.toPixelBounds(viewport.attackButton, frame.width, frame.height)
        val cx = (b[0] + b[2]) / 2
        val cy = (b[1] + b[3]) / 2
        var warmCyanAccent = 0
        var total = 0
        for (x in b[0] until b[2] step 6) {
            for (y in b[1] until b[3] step 6) {
                val p = frame.getPixel(x, y)
                val r = Color.red(p)
                val g = Color.green(p)
                val bl = Color.blue(p)
                // Attack button features bright silver/cyan outer ring and warm orange/red core
                if ((bl > 180 && g > 150) || (r > 180 && g in 60..170 && bl < 90)) {
                    warmCyanAccent++
                }
                total++
            }
        }
        val centerPixel = frame.getPixel(cx, cy)
        val centerBright = (Color.red(centerPixel) + Color.green(centerPixel) + Color.blue(centerPixel)) > 260
        return total > 0 && centerBright && (warmCyanAccent.toDouble() / total) > 0.22
    }

    private fun hasFiveFaceCardsSignature(frame: Bitmap): Boolean {
        var validCards = 0
        for (i in 0..4) {
            val stats = sampleColorDominance(frame, viewport.faceCardSlot(i))
            if (stats.dominantRatio > 0.26) validCards++
        }
        return validCards >= 4
    }

    private fun hasTargetPopupSignature(frame: Bitmap): Boolean {
        // Target popup dims the top half while showing 3 bright Servant portrait boxes in the middle
        val topBar = sampleBrightness(frame, viewport.rect(0.10f, 0.05f, 0.90f, 0.20f))
        val targetMid = sampleBrightness(frame, viewport.skillTargetServant(1))
        return topBar < 75.0 && targetMid > 125.0
    }

    private fun hasAppleDialogSignature(frame: Bitmap): Boolean {
        // Apple dialog has a bright silver/parchment modal center with gold/blue apple icons
        val modalBrightness = sampleBrightness(frame, viewport.rect(0.30f, 0.25f, 0.70f, 0.75f))
        val edgeBrightness = sampleBrightness(frame, viewport.rect(0.05f, 0.25f, 0.15f, 0.75f))
        return modalBrightness > 165.0 && edgeBrightness < 85.0
    }

    private fun hasResultNextSignature(frame: Bitmap): Boolean {
        val r = viewport.toPixelBounds(viewport.resultNextButton, frame.width, frame.height)
        var silverGoldPixels = 0
        var total = 0
        for (x in r[0] until r[2] step 5) {
            for (y in r[1] until r[3] step 5) {
                val p = frame.getPixel(x, y)
                val lum = (Color.red(p) + Color.green(p) + Color.blue(p)) / 3
                if (lum > 185) silverGoldPixels++
                total++
            }
        }
        return total > 0 && (silverGoldPixels.toDouble() / total) > 0.45
    }

    private fun estimateWaveNumber(frame: Bitmap): Int {
        // shortcut: 7-segment quadrant density assumes standard 1..3 wave text, upgrade to digit OCR for 4+ wave quests
        val b = viewport.toPixelBounds(viewport.waveCounterRegion, frame.width, frame.height)
        val xStart = b[0]
        val xEnd = b[0] + ((b[2] - b[0]) * 0.42f).toInt().coerceAtLeast(4)
        val yStart = b[1]
        val yEnd = b[3]
        val midX = (xStart + xEnd) / 2
        val midY = (yStart + yEnd) / 2

        var topLeft = 0
        var topRight = 0
        var botLeft = 0
        var botRight = 0
        var totalSamples = 0

        for (x in xStart until xEnd) {
            for (y in yStart until yEnd) {
                val p = frame.getPixel(x, y)
                val isBrightDigit = Color.red(p) > 205 && Color.green(p) > 205 && Color.blue(p) > 190
                if (isBrightDigit) {
                    if (y < midY) {
                        if (x < midX) topLeft++ else topRight++
                    } else {
                        if (x < midX) botLeft++ else botRight++
                    }
                }
                totalSamples++
            }
        }

        if (totalSamples == 0 || (topLeft + topRight + botLeft + botRight) < 6) {
            return lastConfirmedWave
        }

        val detected = when {
            // Digit '2' has strong top-right and bottom-left diagonal/base strokes
            botLeft > botRight + 3 && topRight >= topLeft -> 2
            // Digit '3' has heavy right-hand loops and horizontal bars, sparse left side
            (topRight + botRight) > (topLeft + botLeft) * 1.45 && botRight > 4 -> 3
            else -> 1
        }
        // Wave counter progresses monotonically during a quest (1 -> 2 -> 3)
        lastConfirmedWave = maxOf(lastConfirmedWave, detected).coerceIn(1, 3)
        return lastConfirmedWave
    }

    private fun estimateNpBarPercent(frame: Bitmap, region: RegionBounds): Int {
        val b = viewport.toPixelBounds(region, frame.width, frame.height)
        val totalW = (b[2] - b[0]).coerceAtLeast(1)
        val midY = (b[1] + b[3]) / 2
        var filledCols = 0
        for (x in b[0] until b[2] step 2) {
            val p = frame.getPixel(x, midY)
            val r = Color.red(p)
            val g = Color.green(p)
            val bl = Color.blue(p)
            // Filled NP bar is bright cyan/blue (0..99%) or glowing gold/orange (>=100%)
            val isFilled = (bl > 150 && g > 110) || (r > 200 && g > 160 && bl < 110)
            if (isFilled) filledCols += 2
        }
        val ratio = (filledCols.toDouble() / totalW).coerceIn(0.0, 1.0)
        return ((ratio * 100.0).toInt() / 5) * 5
    }

    private fun isRegionLit(frame: Bitmap, region: RegionBounds): Boolean {
        return sampleBrightness(frame, region) > 95.0
    }

    private fun classifySkillIconByColor(frame: Bitmap, region: RegionBounds): SkillCategory {
        // shortcut: RGB bucket heuristic infers skill type by icon hue, upgrade to snipped template matching for unique icons like Oberon S3
        val b = viewport.toPixelBounds(region, frame.width, frame.height)
        var goldYellow = 0
        var redWarm = 0
        var blueCool = 0
        var total = 0
        for (x in b[0] until b[2] step 4) {
            for (y in b[1] until b[3] step 4) {
                val p = frame.getPixel(x, y)
                val r = Color.red(p)
                val g = Color.green(p)
                val bl = Color.blue(p)
                when {
                    r > 190 && g > 160 && bl < 100 -> goldYellow++
                    r > 175 && g < 110 && bl < 110 -> redWarm++
                    bl > 175 && g > 110 && r < 120 -> blueCool++
                }
                total++
            }
        }
        if (total == 0) return SkillCategory.STAR_GEN_OR_UTILITY
        return when {
            goldYellow >= redWarm && goldYellow >= blueCool && goldYellow > total * 0.08 -> SkillCategory.NP_BATTERY
            redWarm >= blueCool && redWarm > total * 0.08 -> SkillCategory.OFFENSIVE_BUFF
            blueCool > total * 0.08 -> SkillCategory.DEFENSIVE_SURVIVAL
            else -> SkillCategory.STAR_GEN_OR_UTILITY
        }
    }

    private fun measureGreenHpBarRatio(frame: Bitmap, region: RegionBounds): Double {
        val b = viewport.toPixelBounds(region, frame.width, frame.height)
        val totalW = (b[2] - b[0]).coerceAtLeast(1)
        val barY = b[1] + ((b[3] - b[1]) * 0.72f).toInt()
        var greenCols = 0
        for (x in b[0] until b[2] step 2) {
            val p = frame.getPixel(x, barY.coerceIn(0, frame.height - 1))
            val r = Color.red(p)
            val g = Color.green(p)
            val bl = Color.blue(p)
            if (g > 140 && g > r + 25 && g > bl + 25) {
                greenCols += 2
            }
        }
        return (greenCols.toDouble() / totalW).coerceIn(0.0, 1.0)
    }

    private fun hasFullRedChargeDiamond(frame: Bitmap, region: RegionBounds): Boolean {
        val b = viewport.toPixelBounds(region, frame.width, frame.height)
        var redDiamonds = 0
        var total = 0
        for (x in b[0] until b[2] step 3) {
            for (y in b[1] until b[3] step 3) {
                val p = frame.getPixel(x, y)
                if (Color.red(p) > 200 && Color.green(p) < 85 && Color.blue(p) < 85) {
                    redDiamonds++
                }
                total++
            }
        }
        return total > 0 && (redDiamonds.toDouble() / total) > 0.14
    }

    private fun hasWhiteTargetReticle(frame: Bitmap, region: RegionBounds): Boolean {
        val b = viewport.toPixelBounds(region, frame.width, frame.height)
        var brightEdge = 0
        var total = 0
        for (x in b[0] until b[2] step 4) {
            val p = frame.getPixel(x, b[1])
            if (Color.red(p) > 235 && Color.green(p) > 235 && Color.blue(p) > 235) brightEdge++
            total++
        }
        return total > 0 && (brightEdge.toDouble() / total) > 0.25
    }

    private fun classifyCardColor(frame: Bitmap, region: RegionBounds): CardColor {
        val stats = sampleColorDominance(frame, region)
        return stats.dominantColor
    }

    private fun classifyAffinity(frame: Bitmap, region: RegionBounds): CardAffinity {
        val b = viewport.toPixelBounds(region, frame.width, frame.height)
        var redBadge = 0
        var blueBadge = 0
        var total = 0
        for (x in b[0] until b[2] step 3) {
            for (y in b[1] until b[3] step 3) {
                val p = frame.getPixel(x, y)
                val r = Color.red(p)
                val g = Color.green(p)
                val bl = Color.blue(p)
                if (r > 195 && g < 95 && bl < 95) redBadge++
                if (bl > 180 && r < 110 && g > 90) blueBadge++
                total++
            }
        }
        if (total == 0) return CardAffinity.NEUTRAL
        return when {
            redBadge > total * 0.12 -> CardAffinity.WEAK
            blueBadge > total * 0.12 -> CardAffinity.RESIST
            else -> CardAffinity.NEUTRAL
        }
    }

    private fun estimateCritPercent(frame: Bitmap, region: RegionBounds): Int {
        // Crit star badge glows yellow-gold when >= 50%
        val b = viewport.toPixelBounds(region, frame.width, frame.height)
        var goldCount = 0
        var total = 0
        for (x in b[0] until b[2] step 3) {
            for (y in b[1] until b[3] step 3) {
                val p = frame.getPixel(x, y)
                if (Color.red(p) > 210 && Color.green(p) > 180 && Color.blue(p) < 120) goldCount++
                total++
            }
        }
        if (total == 0) return 0
        val ratio = goldCount.toDouble() / total
        return when {
            ratio > 0.25 -> 90
            ratio > 0.14 -> 60
            ratio > 0.06 -> 30
            else -> 10
        }
    }

    private fun samplePortraitFingerprint(frame: Bitmap, region: RegionBounds): IntArray {
        val b = viewport.toPixelBounds(region, frame.width, frame.height)
        val cx = (b[0] + b[2]) / 2
        val cy = b[1] + ((b[3] - b[1]) * 0.35f).toInt()
        val p1 = frame.getPixel(cx, cy.coerceIn(0, frame.height - 1))
        val p2 = frame.getPixel((cx - 10).coerceAtLeast(0), cy.coerceIn(0, frame.height - 1))
        return intArrayOf(
            (Color.red(p1) + Color.red(p2)) / 2,
            (Color.green(p1) + Color.green(p2)) / 2,
            (Color.blue(p1) + Color.blue(p2)) / 2
        )
    }

    private fun clusterOwnerSlots(signatures: List<IntArray>): IntArray {
        val owners = IntArray(signatures.size)
        val centroids = mutableListOf<IntArray>()
        for (i in signatures.indices) {
            val sig = signatures[i]
            var matched = -1
            for (c in centroids.indices) {
                val dist = abs(sig[0] - centroids[c][0]) +
                    abs(sig[1] - centroids[c][1]) +
                    abs(sig[2] - centroids[c][2])
                if (dist < 48) {
                    matched = c
                    break
                }
            }
            if (matched == -1 && centroids.size < 3) {
                matched = centroids.size
                centroids.add(sig)
            } else if (matched == -1) {
                matched = 0
            }
            owners[i] = matched
        }
        return owners
    }

    private data class ColorDominance(val dominantColor: CardColor, val dominantRatio: Double)

    private fun sampleColorDominance(frame: Bitmap, region: RegionBounds): ColorDominance {
        val b = viewport.toPixelBounds(region, frame.width, frame.height)
        var redCount = 0
        var blueCount = 0
        var greenCount = 0
        var total = 0
        for (x in b[0] until b[2] step 5) {
            for (y in b[1] until b[3] step 5) {
                val p = frame.getPixel(x, y)
                val r = Color.red(p)
                val g = Color.green(p)
                val bl = Color.blue(p)
                when {
                    r > g + 35 && r > bl + 35 -> redCount++
                    bl > r + 35 && bl > g + 15 -> blueCount++
                    g > r + 25 && g > bl + 20 -> greenCount++
                }
                total++
            }
        }
        if (total == 0) return ColorDominance(CardColor.BUSTER, 0.0)
        val maxC = maxOf(redCount, blueCount, greenCount)
        val color = when (maxC) {
            redCount -> CardColor.BUSTER
            blueCount -> CardColor.ARTS
            else -> CardColor.QUICK
        }
        return ColorDominance(color, maxC.toDouble() / total)
    }

    private fun sampleBrightness(frame: Bitmap, region: RegionBounds): Double {
        val b = viewport.toPixelBounds(region, frame.width, frame.height)
        var sum = 0L
        var count = 0
        for (x in b[0] until b[2] step 6) {
            for (y in b[1] until b[3] step 6) {
                val p = frame.getPixel(x, y)
                sum += (Color.red(p) + Color.green(p) + Color.blue(p)) / 3
                count++
            }
        }
        return if (count == 0) 0.0 else sum.toDouble() / count
    }

    /**
     * Refines a frame snapshot using BattleTextParser when OCR text is supplied.
     */
    fun analyzeWithOcr(
        frame: Bitmap,
        waveText: String? = null,
        enemyHpTexts: List<String>? = null
    ): BattleSnapshot {
        val base = analyze(frame)
        val parsedWave = waveText?.let(BattleTextParser::parseWaveCounter)
        val refinedEnemies = if (enemyHpTexts != null && base.enemies.isNotEmpty()) {
            base.enemies.mapIndexed { idx, enemy ->
                val exactHp = enemyHpTexts.getOrNull(idx)?.let(BattleTextParser::parseEnemyHp)
                if (exactHp != null) enemy.copy(estimatedHp = exactHp, isAlive = exactHp > 0L) else enemy
            }
        } else {
            base.enemies
        }
        return base.copy(
            currentWave = parsedWave?.first ?: base.currentWave,
            totalWaves = parsedWave?.second ?: base.totalWaves,
            enemies = refinedEnemies
        )
    }

    fun analyzeSupportCandidates(frame: Bitmap): List<SupportCandidate> {
        return (0..2).map { slot ->
            val rowLit = sampleBrightness(frame, viewport.supportServantSlot(slot)) > 65.0
            val mlbStarGold = hasGoldenMlbStar(frame, viewport.supportMlbStarRegion(slot))
            SupportCandidate(
                slotIndex = slot,
                servantSimilarity = if (rowLit) 0.90 else 0.0,
                ceSimilarity = if (rowLit) 0.85 else 0.0,
                isMlbCe = mlbStarGold,
                // shortcut: assumes visible friend row has 10/10/10 skills until OCR skill-level text is piped in
                hasMaxSkills = rowLit
            )
        }
    }

    fun analyzeLottoState(frame: Bitmap): LottoScreenState {
        val spinLit = sampleBrightness(frame, viewport.lottoSpinButton) > 105.0
        val resetLit = sampleBrightness(frame, viewport.lottoResetButton) > 115.0
        val modalBlocking = hasAppleDialogSignature(frame)
        return LottoScreenState(
            canSpinTen = spinLit && !modalBlocking,
            canResetBox = resetLit && !modalBlocking,
            isInventoryFull = modalBlocking
        )
    }

    private fun hasGoldenMlbStar(frame: Bitmap, region: RegionBounds): Boolean {
        val b = viewport.toPixelBounds(region, frame.width, frame.height)
        var goldPixels = 0
        var total = 0
        for (x in b[0] until b[2] step 2) {
            for (y in b[1] until b[3] step 2) {
                val p = frame.getPixel(x, y)
                if (Color.red(p) > 205 && Color.green(p) > 165 && Color.blue(p) < 110) goldPixels++
                total++
            }
        }
        return total > 0 && (goldPixels.toDouble() / total) > 0.18
    }
}
