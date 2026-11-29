package com.chaldea.autopilot.ai

import com.chaldea.autopilot.domain.AutopilotConfig
import com.chaldea.autopilot.domain.BattleAction
import com.chaldea.autopilot.domain.DecisionResult
import com.chaldea.autopilot.domain.SupportCandidate

/**
 * Smart Friend Support Scanner.
 * Rejects unleveled 4/4/4 bait supports when 10/10/10 skills are required, enforces optional MLB CE
 * matching, scrolls smoothly across rows, and obeys FGO's 10.5s server refresh cooldown.
 */
class SupportScreenNavigator {

    companion object {
        const val REFRESH_COOLDOWN_MS = 10_500L
        private const val MIN_SERVANT_SIMILARITY = 0.82
        private const val MIN_CE_SIMILARITY = 0.80
    }

    private var scrollsPerformed = 0
    private var lastRefreshTimeMs = 0L

    fun reset() {
        scrollsPerformed = 0
    }

    fun decideSupportAction(
        candidates: List<SupportCandidate>,
        config: AutopilotConfig,
        nowMs: Long = System.currentTimeMillis()
    ): DecisionResult {
        val match = candidates
            .filter { c ->
                c.servantSimilarity >= MIN_SERVANT_SIMILARITY &&
                    c.ceSimilarity >= MIN_CE_SIMILARITY &&
                    (!config.requireMlbSupportCe || c.isMlbCe) &&
                    (!config.requireMaxSupportSkills || c.hasMaxSkills)
            }
            .maxByOrNull { it.servantSimilarity + it.ceSimilarity }

        if (match != null) {
            scrollsPerformed = 0
            return DecisionResult(
                BattleAction.SelectSupportSlot(match.slotIndex),
                "Support matched (#${match.slotIndex + 1} • 10/10/10=${match.hasMaxSkills}, MLB=${match.isMlbCe})"
            )
        }

        if (scrollsPerformed < config.maxSupportScrolls) {
            scrollsPerformed++
            return DecisionResult(
                BattleAction.ScrollSupportList,
                "Support not found -> Scrolling list ($scrollsPerformed/${config.maxSupportScrolls})"
            )
        }

        val elapsed = nowMs - lastRefreshTimeMs
        if (lastRefreshTimeMs > 0L && elapsed < REFRESH_COOLDOWN_MS) {
            val remainingSec = ((REFRESH_COOLDOWN_MS - elapsed) + 999L) / 1000L
            return DecisionResult(
                BattleAction.Wait("Support refresh cooldown"),
                "Waiting ${remainingSec}s for FGO refresh cooldown"
            )
        }

        scrollsPerformed = 0
        lastRefreshTimeMs = nowMs
        return DecisionResult(
            BattleAction.RefreshSupportList,
            "Refreshing Friend Support list"
        )
    }
}
