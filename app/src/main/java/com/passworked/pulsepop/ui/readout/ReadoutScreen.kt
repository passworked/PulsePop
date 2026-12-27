package com.passworked.pulsepop.ui.readout

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.*
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.passworked.pulsepop.domain.model.RoundStats
import com.passworked.pulsepop.ui.readout.components.ReadoutPanel

// The attachment belongs to a single Stage session. Clear its store when the panel leaves.
@Composable
private fun viewModel(factory: ViewModelProvider.Factory): ReadoutViewModel {
    val store = remember { ViewModelStore() }
    DisposableEffect(store) { onDispose { store.clear() } }
    return remember(store) { ViewModelProvider.create(store, factory)[ReadoutViewModel::class] }
}

@Composable
internal fun ReadoutScreen(round: RoundStats, gaze: Boolean, hint: String) {
    val vm = viewModel(factory = remember {
        viewModelFactory { initializer { ReadoutViewModel(ReadoutUiState(round, gaze, hint)) } }
    })
    SideEffect {
        val last = vm.uiState.value
        if (round != last.round) vm.onEvent(ReadoutEvent.RoundChanged(round))
        if (gaze != last.gaze || hint != last.hint) vm.onEvent(ReadoutEvent.GuidanceChanged(gaze, hint))
    }
    val owner = LocalActivity.current as? LifecycleOwner
    val state = if (owner != null) vm.uiState.collectAsStateWithLifecycle(lifecycleOwner = owner)
                else vm.uiState.collectAsState()
    ReadoutPanel(state.value)
}
