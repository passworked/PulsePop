package com.passworked.pulsepop.ui.readout

import com.passworked.pulsepop.domain.model.RoundStats

internal data class ReadoutUiState(val round: RoundStats, val gaze: Boolean, val hint: String) {
    val scoreText = round.destroyed.toString().padStart(3, '0')
    val streakText = round.streak.toString()
    val mode = if (gaze) "眼追辅助" else "手柄瞄准"
    val description = "击破 ${round.destroyed}，连击 ${round.streak}，" +
        (if (round.practice) "练习模式，" else "") + mode
}

internal sealed interface ReadoutEvent {
    data class RoundChanged(val round: RoundStats) : ReadoutEvent
    data class GuidanceChanged(val gaze: Boolean, val hint: String) : ReadoutEvent
}
