package com.passworked.pulsepop

import android.app.Activity
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.sense.base.TrackingState
import com.pico.spatial.sense.mesh.MeshAnchor
import com.pico.spatial.sense.mesh.MeshTrackingManager
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.controller.ControllerAction
import com.pico.spatial.tracking.controller.ControllerTrackingData
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import com.pico.spatial.tracking.eye.EyeTrackingProvider
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.tracking.hmd.HMDTrackingData
import kotlinx.coroutines.*
import java.util.concurrent.ArrayBlockingQueue

internal const val TAG = "PulsePop"
internal const val SPACE = "com.picovr.permission.SPATIAL_DATA"
internal const val EYES = "com.picovr.permission.EYE_TRACKING"
internal fun Activity?.allows(name: String) = this?.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
internal fun V.vec() = Vector3(x,y,z)
internal fun Vector3.v() = V(x,y,z)
internal fun nowMs() = SystemClock.elapsedRealtime()

internal data class View(val ray: Ray, val rotation: Quat)
internal data class Frame(val view: View, val gaze: Ray?, val left: Ray?, val right: Ray?) {
    fun hand(index: Int) = if (index == 0) left else right
}
internal enum class Action { FIRE, MARK, MODE, ACCESS }
internal data class Press(val side: Int, val action: Action, val time: Long)

/** Public poses are in Stage space. Keep a single coordinate system through hit testing. */
private fun pose(p: Vector3, q: Quat): Ray? {
    if (!p.v().finite() || !q.isFinite() || q.length() !in .9f..1.1f) return null
    return Ray(p.v(),q.rotateVector(Vector3(0f,0f,-1f)).v().unit())
}

private class Fresh {
    private var stamp = -1L
    private var changed = 0L
    fun valid(sample: Long, now: Long): Boolean {
        if (sample <= 0L) return false
        if (stamp != sample) { stamp = sample; changed = now }
        return now - changed < 140
    }
}

internal class Sensors {
    private val head = HMDTrackingProvider()
    val history = History()
    private val headFeed = DataProvider.DataListener<HMDTrackingData> {
        val h = it.hmdPose
        pose(h.position,h.rotation)?.let { ray -> history.add(View(ray,Quat(h.rotation))) }
    }
    private val eyes = EyeTrackingProvider()
    private val hands = ControllerTrackingProvider()
    private val eyeClock = Fresh()
    @Volatile private var lastHandFrame = 0L
    private val trackingListener = DataProvider.DataListener<ControllerTrackingData> {
        lastHandFrame = nowMs()
    }
    private val events = ArrayBlockingQueue<Press>(16)
    private var eyeStarted = false
    private var listener: ControllerTrackingProvider.ControllerActionListener? = null

    private inner class Buttons(private val side: Int) {
        private val trigger = Trigger()
        private var mark = false
        private var mode = false
        private var grip = false
        fun update(a: ControllerAction) {
            val key = if (side == 0) a.xButtonPressed else a.aButtonPressed
            fun send(action: Action) { events.offer(Press(side,action,nowMs())) }
            if (trigger.update(a.triggerPressed,a.triggerValue)) send(Action.FIRE)
            if (key && !mark) send(Action.MARK)
            if (a.thumbstickPressed && !mode) send(Action.MODE)
            if (a.gripPressed && !grip) send(Action.ACCESS)
            mark = key
            mode = a.thumbstickPressed
            grip = a.gripPressed
        }
    }
    fun poll() = events.poll()
    fun start() {
        val left = Buttons(0)
        val right = Buttons(1)
        events.clear()
        runCatching { head.addListener(headFeed); head.start() }.onFailure { Log.w(TAG,"head unavailable",it) }
        runCatching {
            lastHandFrame = 0
            hands.addListener(trackingListener)
            hands.start()
            val callback = ControllerTrackingProvider.ControllerActionListener {
                left.update(it.left)
                right.update(it.right)
            }
            hands.addControllerActionListener(callback)
            listener = callback
        }.onFailure { Log.w(TAG,"controller unavailable",it) }
    }
    fun enableEyes() {
        if (eyeStarted) return
        runCatching { eyes.start(); eyeStarted = true }
            .onFailure { Log.w(TAG,"eye tracking unavailable",it) }
    }
    fun frame(now: Long): Frame? {
        if (head.state != DataProvider.State.STARTED) return null
        val h = head.latestData.hmdPose
        val view = View(pose(h.position,h.rotation) ?: return null,h.rotation)
        val gaze = if (eyeStarted && eyes.state == DataProvider.State.STARTED) {
            val data = eyes.latestData
            val eye = data.eyePose
            pose(eye.position,eye.rotation)?.takeIf {
                eyeClock.valid(data.timestamp,now) && (it.origin - view.ray.origin).length() < .18f &&
                    it.dir.dot(view.ray.dir) > .50f
            }
        } else null
        val controllers = if (hands.state == DataProvider.State.STARTED)
            hands.latestData.takeIf { now - lastHandFrame < 180 } else null
        return Frame(view,gaze,
            controllers?.left?.let { pose(it.position,it.rotation) },
            controllers?.right?.let { pose(it.position,it.rotation) })
    }
    fun stop() {
        listener?.let { runCatching { hands.removeControllerActionListener(it) } }
        listener = null
        if (eyeStarted) runCatching { eyes.stop() }
        eyeStarted = false
        runCatching { hands.removeListener(trackingListener) }
        runCatching { hands.stop() }
        runCatching { head.removeListener(headFeed); head.stop() }
        history.clear()
        events.clear()
    }
}

internal data class Scan(val faces: List<Face>, val candidates: List<Candidate>, val time: Long)

private fun sample(anchors: Array<MeshAnchor>, view: Ray): Scan {
    val faces = ArrayList<Face>()
    for (anchor in anchors.sortedBy { (it.transform.position.v()-view.origin).length() }) {
        val origin = anchor.transform.position.v()
        val bounds = anchor.boundingBoxSize.v().length()
        if ((origin-view.origin).length() > 4.2f + bounds) continue
        val rot = anchor.transform.rotation.toQuat()
        val pts = anchor.vertices.map { origin + rot.rotateVector(it).v() }
        val blocked = BooleanArray(pts.size) { anchor.semantics.getOrNull(it)?.name == "HUMAN" }
        val indices = anchor.indices
        for (i in 0 until indices.size - 2 step 3) {
            val a = indices[i]; val b = indices[i+1]; val c = indices[i+2]
            if (a !in pts.indices || b !in pts.indices || c !in pts.indices) continue
            if (blocked[a] || blocked[b] || blocked[c]) continue
            faces.add(Face(pts[a],pts[b],pts[c]))
        }
        if (faces.size >= 95000) break
    }
    val primary = Detector.detect(faces,view.origin,view.dir)
    val nearby = if (primary.size < SLOTS) Relief.detect(faces,view.origin,view.dir) else emptyList()
    return Scan(faces,primary + nearby.filter { b -> primary.none { a -> (a.center-b.center).length()<.10f } },nowMs())
}

/** Only one worker at a time. The SDK owns SLAM; only the last local mesh is retained. */
internal class Room(private val scope: CoroutineScope) {
    var latest: Scan? = null
        private set
    private var job: Job? = null
    private var started = false
    var fault = false
        private set

    fun start(view: () -> Ray?, receive: (Scan) -> Unit) {
        if (job != null) return
        job = scope.launch {
            var lastCounts = ""
            while (isActive) {
                try {
                    if (!started) {
                        MeshTrackingManager.start()
                        started = true
                        delay(350)
                    }
                    val eye = view()
                    if (MeshTrackingManager.state == TrackingState.RUNNING && eye != null) {
                        val anchors = withTimeoutOrNull(2200) { MeshTrackingManager.loadAllAnchors() }
                        if (anchors != null) {
                            val result = withContext(Dispatchers.Default) { sample(anchors,eye) }
                            latest = result
                            fault = false
                            receive(result)
                            val counts = "anchors=${anchors.size} faces=${result.faces.size} candidates=${result.candidates.size}"
                            if (counts != lastCounts) { Log.i(TAG,counts); lastCounts = counts }
                        } else fault = true
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    if (!fault) Log.w(TAG,"room mesh unavailable",error)
                    fault = true
                    if (started) runCatching { MeshTrackingManager.stop() }
                    started = false
                    delay(1500)
                }
                delay(340)
            }
        }
    }
    fun stop() {
        job?.cancel()
        job = null
        if (started) runCatching { MeshTrackingManager.stop() }
        started = false
        fault = false
        latest = null
    }
}
