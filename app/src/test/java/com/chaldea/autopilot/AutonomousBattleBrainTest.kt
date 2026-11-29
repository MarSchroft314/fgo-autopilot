package com.chaldea.autopilot

import com.chaldea.autopilot.ai.AutonomousBattleBrain
import com.chaldea.autopilot.ai.LottoAndGachaBrain
import com.chaldea.autopilot.ai.RoleClassifier
import com.chaldea.autopilot.ai.SupportScreenNavigator
import com.chaldea.autopilot.ai.WatchAndLearnEngine
import com.chaldea.autopilot.domain.*
import com.chaldea.autopilot.service.HumanGestureDispatcher
import com.chaldea.autopilot.viewport.GameViewport
import com.chaldea.autopilot.vision.BattleTextParser
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class AutonomousBattleBrainTest {

    @Test
    fun `test 16 by 9 viewport calibration on 20 by 9 ultrawide phone`() {
        val vp = GameViewport(2400, 1080)
        // Active 16:9 width inside 1080p height = 1920px, centered at left=240, right=2160
        assertEquals(240f, vp.gameBounds.left, 0.5f)
        assertEquals(2160f, vp.gameBounds.right, 0.5f)
        assertEquals(1920f, vp.gameWidth, 0.5f)
        assertEquals(1080f, vp.gameHeight, 0.5f)
    }

    @Test
    fun `test Carry vs Support role detection funnels battery to Carry and holds Danger skill until Wave 3`() {
        val brain = AutonomousBattleBrain()
        val config = AutopilotConfig(autoBossTargetLock = false, holdDangerSkillsUntilFinalWave = true)

        val supportSlot0 = ServantState(
            slotIndex = 0,
            npGaugePercent = 0,
            hasClassAdvantage = false,
            skills = listOf(
                SkillState(0, 0, isAvailable = true, category = SkillCategory.NP_BATTERY, isTargeted = true, estimatedBatteryPercent = 50),
                SkillState(0, 2, isAvailable = true, category = SkillCategory.DANGER_FINAL_WAVE_ONLY, isTargeted = true)
            )
        )
        val carrySlot1 = ServantState(
            slotIndex = 1,
            npGaugePercent = 50,
            hasClassAdvantage = true,
            skills = listOf(
                SkillState(1, 0, isAvailable = true, category = SkillCategory.OFFENSIVE_BUFF, isTargeted = false)
            )
        )

        val roles = RoleClassifier.classifyParty(listOf(supportSlot0, carrySlot1), config)
        assertEquals(ServantRole.SUPPORT, roles[0])
        assertEquals(ServantRole.PRIMARY_CARRY, roles[1])

        // Wave 1: Carry has 50% NP -> Should funnel Support's targeted 50% battery to Slot 1 (Carry), NOT cast Danger S3
        val wave1Snapshot = BattleSnapshot(
            phase = BattlePhase.SKILL_PHASE,
            currentWave = 1,
            totalWaves = 3,
            servants = listOf(supportSlot0, carrySlot1),
            enemies = listOf(EnemyState(0, isAlive = true, estimatedHp = 80_000L))
        )
        val wave1Decision = brain.decideNextAction(wave1Snapshot, config)
        assertEquals(BattleAction.UseServantSkill(0, 0, targetServantSlot = 1), wave1Decision.action)

        // Wave 3: Carry already at 100% NP, offensive buff used -> Now Danger skill (Oberon S3) is unlocked on Carry
        val carryReady = carrySlot1.copy(
            npGaugePercent = 100,
            skills = listOf(SkillState(1, 0, isAvailable = false, category = SkillCategory.OFFENSIVE_BUFF))
        )
        val supportOnlyDangerLeft = supportSlot0.copy(
            skills = listOf(
                SkillState(0, 0, isAvailable = false, category = SkillCategory.NP_BATTERY, isTargeted = true),
                SkillState(0, 2, isAvailable = true, category = SkillCategory.DANGER_FINAL_WAVE_ONLY, isTargeted = true)
            )
        )
        val wave3Snapshot = BattleSnapshot(
            phase = BattlePhase.SKILL_PHASE,
            currentWave = 3,
            totalWaves = 3,
            servants = listOf(supportOnlyDangerLeft, carryReady),
            enemies = listOf(EnemyState(0, isAlive = true, estimatedHp = 320_000L))
        )
        val wave3Decision = brain.decideNextAction(wave3Snapshot, config)
        assertEquals(BattleAction.UseServantSkill(0, 2, targetServantSlot = 1), wave3Decision.action)
    }

    @Test
    fun `test double-tap animation re-entry guard prevents casting same skill twice in same turn`() {
        val brain = AutonomousBattleBrain()
        val config = AutopilotConfig(autoBossTargetLock = false)

        val carry = ServantState(
            slotIndex = 0,
            npGaugePercent = 50,
            hasClassAdvantage = true,
            skills = listOf(
                SkillState(0, 0, isAvailable = true, category = SkillCategory.NP_BATTERY, isTargeted = false, estimatedBatteryPercent = 30),
                SkillState(0, 1, isAvailable = true, category = SkillCategory.OFFENSIVE_BUFF, isTargeted = false)
            )
        )
        val snap = BattleSnapshot(
            phase = BattlePhase.SKILL_PHASE,
            currentWave = 1,
            totalWaves = 3,
            turnNumber = 1,
            servants = listOf(carry),
            enemies = listOf(EnemyState(0, isAlive = true, estimatedHp = 90_000L))
        )

        // Frame 1 casts battery skill (0, 0)
        val first = brain.decideNextAction(snap, config)
        assertEquals(BattleAction.UseServantSkill(0, 0, null), first.action)

        // Frame 2 arrives 350ms later while skill icon still appears lit during animation: must NOT re-tap (0, 0)!
        val second = brain.decideNextAction(snap, config)
        assertNotEquals(BattleAction.UseServantSkill(0, 0, null), second.action)
        assertEquals(BattleAction.OpenAttackMenu, second.action)
    }

    @Test
    fun `test mid-animation battery guard prevents wasting second 50 percent battery on same turn`() {
        val brain = AutonomousBattleBrain()
        val config = AutopilotConfig(autoBossTargetLock = false)

        val supportLeft = ServantState(
            slotIndex = 0,
            npGaugePercent = 0,
            skills = listOf(SkillState(0, 0, isAvailable = true, category = SkillCategory.NP_BATTERY, isTargeted = true, estimatedBatteryPercent = 50))
        )
        val carry = ServantState(
            slotIndex = 1,
            npGaugePercent = 50,
            hasClassAdvantage = true
        )
        val supportRight = ServantState(
            slotIndex = 2,
            npGaugePercent = 0,
            skills = listOf(SkillState(2, 0, isAvailable = true, category = SkillCategory.NP_BATTERY, isTargeted = true, estimatedBatteryPercent = 50))
        )

        val snap = BattleSnapshot(
            phase = BattlePhase.SKILL_PHASE,
            currentWave = 1,
            totalWaves = 3,
            turnNumber = 1,
            servants = listOf(supportLeft, carry, supportRight),
            enemies = listOf(EnemyState(0, isAlive = true, estimatedHp = 90_000L))
        )

        // Frame 1 casts Support Left's +50% battery onto Carry
        val first = brain.decideNextAction(snap, config)
        assertEquals(BattleAction.UseServantSkill(0, 0, targetServantSlot = 1), first.action)

        // Frame 2 arrives mid-animation while Carry's bar still reads 50%: must NOT waste Support Right's +50% battery!
        val second = brain.decideNextAction(snap, config)
        assertEquals(BattleAction.OpenAttackMenu, second.action)
    }

    @Test
    fun `test Mop-Up Mode locks skills and skips ready NP on low-HP Wave 1 straggler`() {
        val brain = AutonomousBattleBrain()
        val config = AutopilotConfig(mopUpHpThreshold = 25_000L, autoBossTargetLock = false)

        val carry = ServantState(
            slotIndex = 0,
            npGaugePercent = 100,
            hasClassAdvantage = true,
            skills = listOf(SkillState(0, 0, isAvailable = true, category = SkillCategory.OFFENSIVE_BUFF))
        )
        val straggler = listOf(EnemyState(0, isAlive = true, estimatedHp = 12_500L))

        val skillPhaseSnap = BattleSnapshot(
            phase = BattlePhase.SKILL_PHASE,
            currentWave = 1,
            totalWaves = 3,
            servants = listOf(carry),
            enemies = straggler
        )
        val skillDecision = brain.decideNextAction(skillPhaseSnap, config)
        assertTrue(skillDecision.isMopUpMode)
        assertEquals(BattleAction.OpenAttackMenu, skillDecision.action)

        // In Card Phase, Mop-Up Mode must NOT select NP (id 5) and must pick Arts/Quick face cards
        val faceCards = listOf(
            CommandCard(0, 0, CardColor.BUSTER, isNp = false, critPercent = 10),
            CommandCard(1, 0, CardColor.ARTS, isNp = false, critPercent = 20),
            CommandCard(2, 0, CardColor.ARTS, isNp = false, critPercent = 30),
            CommandCard(3, 1, CardColor.QUICK, isNp = false, critPercent = 10),
            CommandCard(4, 1, CardColor.ARTS, isNp = false, critPercent = 10)
        )
        val npCards = listOf(CommandCard(5, 0, CardColor.BUSTER, isNp = true))

        val cardSnap = BattleSnapshot(
            phase = BattlePhase.CARD_PHASE,
            currentWave = 1,
            totalWaves = 3,
            servants = listOf(carry),
            enemies = straggler,
            faceCards = faceCards,
            npCards = npCards
        )
        val cardDecision = brain.decideNextAction(cardSnap, config)
        assertTrue(cardDecision.isMopUpMode)
        val action = cardDecision.action as BattleAction.ExecuteCardChain
        assertFalse("Mop-Up Mode must conserve NP!", action.cardIds.contains(5))
        assertTrue(action.cardIds.containsAll(listOf(1, 2, 4)))
    }

    @Test
    fun `test Auto-Boss Target Lock switches crosshair to highest HP enemy`() {
        val brain = AutonomousBattleBrain()
        val config = AutopilotConfig(autoBossTargetLock = true)

        val enemies = listOf(
            EnemyState(0, isAlive = true, estimatedHp = 22_000L, isTargeted = true),
            EnemyState(1, isAlive = true, estimatedHp = 285_000L, isTargeted = false),
            EnemyState(2, isAlive = true, estimatedHp = 24_000L, isTargeted = false)
        )
        val snap = BattleSnapshot(
            phase = BattlePhase.SKILL_PHASE,
            currentWave = 3,
            totalWaves = 3,
            servants = listOf(ServantState(0, 100, hasClassAdvantage = true)),
            enemies = enemies
        )
        val decision = brain.decideNextAction(snap, config)
        assertEquals(BattleAction.TapEnemyTarget(1), decision.action)
    }

    @Test
    fun `test 336-permutation Card Optimizer prioritizes NP + Buster Lead + WEAK high-crit Slot 3 Brave Chain`() {
        val brain = AutonomousBattleBrain()
        val config = AutopilotConfig()
        val carry = ServantState(0, npGaugePercent = 100, hasClassAdvantage = true)
        val support = ServantState(1, npGaugePercent = 20, hasClassAdvantage = false)

        val faceCards = listOf(
            CommandCard(0, ownerSlot = 0, color = CardColor.BUSTER, affinity = CardAffinity.WEAK, critPercent = 100),
            CommandCard(1, ownerSlot = 0, color = CardColor.BUSTER, affinity = CardAffinity.NEUTRAL, critPercent = 20),
            CommandCard(2, ownerSlot = 1, color = CardColor.QUICK, affinity = CardAffinity.RESIST, critPercent = 0),
            CommandCard(3, ownerSlot = 1, color = CardColor.ARTS, affinity = CardAffinity.NEUTRAL, critPercent = 10),
            CommandCard(4, ownerSlot = 2, color = CardColor.QUICK, affinity = CardAffinity.NEUTRAL, critPercent = 10)
        )
        val npCards = listOf(
            CommandCard(5, ownerSlot = 0, color = CardColor.BUSTER, isNp = true),
            CommandCard(6, ownerSlot = 1, color = CardColor.ARTS, isNp = true)
        )

        val snap = BattleSnapshot(
            phase = BattlePhase.CARD_PHASE,
            currentWave = 3,
            totalWaves = 3,
            servants = listOf(carry, support),
            enemies = listOf(EnemyState(0, isAlive = true, estimatedHp = 400_000L)),
            faceCards = faceCards,
            npCards = npCards
        )

        val decision = brain.decideNextAction(snap, config)
        val chain = (decision.action as BattleAction.ExecuteCardChain).cardIds

        assertTrue(chain.contains(5))
        assertEquals("Strongest WEAK 100% Crit card should land in Slot 3 (1.4x)", 0, chain[2])
        assertTrue("All 3 cards belong to Carry for Brave Chain", chain.containsAll(listOf(5, 1, 0)))
    }

    @Test
    fun `test Watch and Learn reverse-mapping and pure-Kotlin JSON round-trip serialization`() {
        val vp = GameViewport(2400, 1080)
        val engine = WatchAndLearnEngine(vp)
        engine.startRecording()

        val s0k1 = vp.skillButton(0, 1)
        val target0 = vp.skillTargetServant(0)
        val front1 = vp.orderChangeSlot(1)
        val back4 = vp.orderChangeSlot(4)
        val atk = vp.attackButton

        val skillTap = engine.onUserTap(BattlePhase.SKILL_PHASE, 1, s0k1.centerX, s0k1.centerY)
        assertEquals(BattleAction.UseServantSkill(0, 1, null), skillTap)

        val targetTap = engine.onUserTap(BattlePhase.TARGET_SELECT_PHASE, 1, target0.centerX, target0.centerY)
        assertEquals(BattleAction.UseServantSkill(0, 1, 0), targetTap)

        assertNull(engine.onUserTap(BattlePhase.ORDER_CHANGE_PHASE, 2, front1.centerX, front1.centerY))
        val swapAction = engine.onUserTap(BattlePhase.ORDER_CHANGE_PHASE, 2, back4.centerX, back4.centerY)
        assertEquals(BattleAction.OrderChangeSwap(1, 4), swapAction)

        val atkTap = engine.onUserTap(BattlePhase.SKILL_PHASE, 2, atk.centerX, atk.centerY)
        assertEquals(BattleAction.OpenAttackMenu, atkTap)

        val profile = engine.stopAndFinalize("90++ Lotto Rotation")
        assertEquals(3, profile.steps.size)

        val json = engine.toJson(profile)
        val restored = engine.fromJson(json)
        assertEquals(profile.profileName, restored.profileName)
        assertEquals(profile.steps.size, restored.steps.size)
        assertEquals(BattleAction.UseServantSkill(0, 1, 0), restored.steps[0].action)
        assertEquals(BattleAction.OrderChangeSwap(1, 4), restored.steps[1].action)
        assertEquals(BattleAction.OpenAttackMenu, restored.steps[2].action)
    }

    @Test
    fun `test Humanizer Gaussian tap generator stays strictly inside button bounds and never repeats`() {
        val vp = GameViewport(2400, 1080)
        val bounds = vp.attackButton
        val rng = Random(42)
        val distinctPoints = mutableSetOf<Pair<Int, Int>>()

        repeat(1000) {
            val tap = HumanGestureDispatcher.sampleHumanTap(bounds, jitterRadiusRatio = 0.28f, random = rng)
            assertTrue("Tap X (${tap.x}) escaped bounds $bounds", tap.x >= bounds.left && tap.x <= bounds.right)
            assertTrue("Tap Y (${tap.y}) escaped bounds $bounds", tap.y >= bounds.top && tap.y <= bounds.bottom)
            assertTrue(tap.durationMs in 48L..95L)
            distinctPoints.add(tap.x.toInt() to tap.y.toInt())
        }

        assertTrue("Expected highly varied tap coordinates, got ${distinctPoints.size}", distinctPoints.size > 200)
    }

    @Test
    fun `test BattleTextParser parses exact HP, Wave, NP percent, and 10-10-10 skills`() {
        assertEquals(285_410L, BattleTextParser.parseEnemyHp("285,410"))
        assertEquals(1_042_500L, BattleTextParser.parseEnemyHp("HP 1,042,500"))
        assertEquals(14_200L, BattleTextParser.parseEnemyHp("14 200"))
        assertNull(BattleTextParser.parseEnemyHp("N/A"))

        assertEquals(2 to 3, BattleTextParser.parseWaveCounter("WAVE 2/3"))
        assertEquals(3 to 3, BattleTextParser.parseWaveCounter("3 / 3"))
        assertNull(BattleTextParser.parseWaveCounter("4/3"))

        assertEquals(100, BattleTextParser.parseNpPercent("100%"))
        assertEquals(205, BattleTextParser.parseNpPercent("205 %"))
        assertEquals(99, BattleTextParser.parseNpPercent("99"))

        assertTrue(BattleTextParser.isMaxSkillLevels("10/10/10"))
        assertTrue(BattleTextParser.isMaxSkillLevels("10 10 10"))
        assertFalse(BattleTextParser.isMaxSkillLevels("10/4/10"))
        assertFalse(BattleTextParser.isMaxSkillLevels("10/10"))
    }

    @Test
    fun `test SupportScreenNavigator rejects 4-4-4 skill bait support and selects 10-10-10 MLB support`() {
        val nav = SupportScreenNavigator()
        val config = AutopilotConfig(requireMaxSupportSkills = true, requireMlbSupportCe = true)

        val candidates = listOf(
            // Bait support: 99% match but 4/4/4 skills (hasMaxSkills = false)
            SupportCandidate(slotIndex = 0, servantSimilarity = 0.99, ceSimilarity = 0.98, isMlbCe = true, hasMaxSkills = false),
            // Non-MLB CE support: 10/10/10 skills but CE not MLB
            SupportCandidate(slotIndex = 1, servantSimilarity = 0.95, ceSimilarity = 0.90, isMlbCe = false, hasMaxSkills = true),
            // Valid support: 10/10/10 skills + MLB CE
            SupportCandidate(slotIndex = 2, servantSimilarity = 0.91, ceSimilarity = 0.88, isMlbCe = true, hasMaxSkills = true)
        )

        val decision = nav.decideSupportAction(candidates, config, nowMs = 20_000L)
        assertEquals(BattleAction.SelectSupportSlot(2), decision.action)
    }

    @Test
    fun `test SupportScreenNavigator scrolls then respects 10_5s FGO server refresh cooldown`() {
        val nav = SupportScreenNavigator()
        val config = AutopilotConfig(maxSupportScrolls = 2, requireMaxSupportSkills = true)
        val noMatch = listOf(
            SupportCandidate(slotIndex = 0, servantSimilarity = 0.40, ceSimilarity = 0.30, isMlbCe = false, hasMaxSkills = false)
        )

        // Scrolls up to maxSupportScrolls (2)
        assertEquals(BattleAction.ScrollSupportList, nav.decideSupportAction(noMatch, config, nowMs = 1_000L).action)
        assertEquals(BattleAction.ScrollSupportList, nav.decideSupportAction(noMatch, config, nowMs = 2_000L).action)

        // Next attempt triggers initial Refresh
        assertEquals(BattleAction.RefreshSupportList, nav.decideSupportAction(noMatch, config, nowMs = 5_000L).action)

        // Exhaust scrolls again within 10.5s cooldown -> must Wait instead of spamming Refresh
        assertEquals(BattleAction.ScrollSupportList, nav.decideSupportAction(noMatch, config, nowMs = 6_000L).action)
        assertEquals(BattleAction.ScrollSupportList, nav.decideSupportAction(noMatch, config, nowMs = 7_000L).action)
        val cooldownWait = nav.decideSupportAction(noMatch, config, nowMs = 9_000L)
        assertTrue(cooldownWait.action is BattleAction.Wait)

        // Once 10.5s elapsed (5_000 + 10_500 = 15_500), Refresh is permitted again
        assertEquals(BattleAction.RefreshSupportList, nav.decideSupportAction(noMatch, config, nowMs = 15_600L).action)
    }

    @Test
    fun `test LottoAndGachaBrain resets empty box and halts when inventory is full`() {
        val spinDecision = LottoAndGachaBrain.decideLottoAction(
            LottoScreenState(canSpinTen = true, canResetBox = false, isInventoryFull = false),
            AutomationMode.LOTTO_SPINNER
        )
        assertEquals(BattleAction.TapLottoSpin, spinDecision.action)

        val resetDecision = LottoAndGachaBrain.decideLottoAction(
            LottoScreenState(canSpinTen = false, canResetBox = true, isInventoryFull = false),
            AutomationMode.LOTTO_SPINNER
        )
        assertEquals(BattleAction.TapLottoReset, resetDecision.action)

        val fullDecision = LottoAndGachaBrain.decideLottoAction(
            LottoScreenState(canSpinTen = true, canResetBox = false, isInventoryFull = true),
            AutomationMode.LOTTO_SPINNER
        )
        assertTrue(fullDecision.action is BattleAction.Wait)
        assertTrue(fullDecision.thoughtBubble.contains("Full", ignoreCase = true))
    }
}
