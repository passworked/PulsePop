package com.passworked.pulsepop.domain.model

/** A mode switch resets both counters, so the mode and its counters travel together. */
internal data class RoundStats(val destroyed: Int, val streak: Int, val practice: Boolean) {
    val hasCombo: Boolean get() = streak > 0
}
