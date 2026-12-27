package com.passworked.pulsepop

import androidx.compose.runtime.Composable
import com.passworked.pulsepop.domain.model.RoundStats
import com.passworked.pulsepop.ui.readout.ReadoutScreen

@Composable
internal fun Readout(score: Int, streak: Int, gaze: Boolean, practice: Boolean, hint: String) {
    ReadoutScreen(RoundStats(score, streak, practice), gaze, hint)
}
