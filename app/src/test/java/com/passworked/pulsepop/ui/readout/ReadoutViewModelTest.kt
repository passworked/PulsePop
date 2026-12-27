package com.passworked.pulsepop.ui.readout

import com.passworked.pulsepop.domain.model.RoundStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadoutViewModelTest {
    private val round = RoundStats(destroyed = 7, streak = 12, practice = false)
    private val vm = ReadoutViewModel(ReadoutUiState(round, true, "已锁定"))

    @Test fun losingGazeKeepsScoreAndCombo() {
        vm.onEvent(ReadoutEvent.GuidanceChanged(false, "手柄瞄准"))
        val state = vm.uiState.value
        assertEquals(round, state.round)
        assertEquals("007", state.scoreText)
        assertEquals("12", state.streakText)
        assertFalse(state.gaze)
        assertTrue(state.description.contains("手柄瞄准"))
        vm.onEvent(ReadoutEvent.GuidanceChanged(false, "手柄瞄准"))
        assertSame(state, vm.uiState.value)
    }

    @Test fun practiceResetChangesBothCountersAndPreservesGaze() {
        vm.onEvent(ReadoutEvent.RoundChanged(RoundStats(0, 0, true)))
        val state = vm.uiState.value
        assertFalse(state.round.hasCombo)
        assertEquals("000", state.scoreText)
        assertTrue(state.gaze)
        assertTrue(state.description.contains("练习模式"))
        vm.onEvent(ReadoutEvent.RoundChanged(RoundStats(1050, 1, true)))
        assertEquals("1050", vm.uiState.value.scoreText)
    }
}
