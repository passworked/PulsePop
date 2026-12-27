package com.passworked.pulsepop.content

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.passworked.pulsepop.Readout
import com.passworked.pulsepop.Session
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.core.ecs.AccessibilityComponent
import com.pico.spatial.ui.foundation.content.setAccessibilityActions
import kotlinx.coroutines.isActive

@Composable
fun HomeStage() {
    val host = LocalActivity.current
    val scope = rememberCoroutineScope()
    val session = remember(host) { Session(host, scope) }
    SpatialView(modifier = Modifier.size(1.dp), attachments = {
        AttachmentPanel("readout") {
            Readout(session.score,session.streak,session.gaze,session.practice,session.hint)
        }
    }) { content, attachments ->
        val readout = attachments.entity("readout")
        session.display.attach(content,readout)
        if (readout != null) {
            readout.components.set(AccessibilityComponent(label = "脉冲爆破战况", value = "等待扫描").apply {
                isAccessibilityElement = true
            })
            content.setAccessibilityActions(readout, "game.readout") {
                onClick(label = "切换练习或实景") { session.switchMode() }
            }
        }
    }
    DisposableEffect(session) {
        val lifecycle = (host as? LifecycleOwner)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> session.resume()
                Lifecycle.Event.ON_PAUSE -> session.pause()
                else -> Unit
            }
        }
        lifecycle?.addObserver(observer)
        if (lifecycle == null || lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) session.resume()
        onDispose {
            lifecycle?.removeObserver(observer)
            session.close()
        }
    }
    LaunchedEffect(session) {
        while (isActive) withFrameNanos { session.frame() }
    }
}
