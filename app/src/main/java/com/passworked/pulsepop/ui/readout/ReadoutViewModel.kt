package com.passworked.pulsepop.ui.readout

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class ReadoutViewModel(initial: ReadoutUiState) : ViewModel() {
    private val state = MutableStateFlow(initial)
    val uiState = state.asStateFlow()

    // Events arrive on the main thread. A change to the hint never resets the combo.
    fun onEvent(event: ReadoutEvent) {
        val last = state.value
        state.value = when (event) {
            is ReadoutEvent.RoundChanged -> last.copy(round = event.round)
            is ReadoutEvent.GuidanceChanged -> last.copy(gaze = event.gaze, hint = event.hint)
        }
    }
}
