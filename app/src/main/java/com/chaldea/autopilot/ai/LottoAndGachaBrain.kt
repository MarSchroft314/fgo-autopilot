package com.chaldea.autopilot.ai

import com.chaldea.autopilot.domain.AutomationMode
import com.chaldea.autopilot.domain.BattleAction
import com.chaldea.autopilot.domain.DecisionResult
import com.chaldea.autopilot.domain.LottoScreenState

/**
 * Smart Lottery Box & FP Gacha Auto-Spinner.
 * Stops cleanly when Present Box or Inventory is full instead of clicking blindly in an error loop.
 */
object LottoAndGachaBrain {

    fun decideLottoAction(
        state: LottoScreenState,
        mode: AutomationMode = AutomationMode.LOTTO_SPINNER
    ): DecisionResult {
        if (state.isInventoryFull) {
            return DecisionResult(
                BattleAction.Wait("Inventory/Present Box Full"),
                "PAUSED: Present Box or Inventory Full!"
            )
        }
        if (mode == AutomationMode.LOTTO_SPINNER && state.canResetBox && !state.canSpinTen) {
            return DecisionResult(
                BattleAction.TapLottoReset,
                "Box cleared -> Resetting Lottery Box"
            )
        }
        val thought = if (mode == AutomationMode.FP_SUMMONER) {
            "Summoning 10x FP Gacha"
        } else {
            "Spinning 10x Lottery Box"
        }
        return DecisionResult(BattleAction.TapLottoSpin, thought)
    }
}
