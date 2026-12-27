package com.passworked.pulsepop

import android.app.Activity
import android.util.Log
import kotlinx.coroutines.*

internal class Vision(private val scope: CoroutineScope, private val sensors: Sensors) {
    private var job: Job? = null
    private var prior: Job? = null
    var last = 0L
        private set
    var error = false
        private set
    fun start(host: Activity, receive: (List<Candidate>) -> Unit) {
        if (job != null) return
        job = scope.launch {
            prior?.join()
            val camera = Camera(host,sensors.history)
            var retries = 0
            while (isActive && retries < 3) {
                var model: Instances? = null
                try {
                    model = withContext(Dispatchers.Default) {
                        runCatching { Instances(host.applicationContext) }
                            .onFailure { Log.w(TAG,"instance model unavailable",it) }.getOrNull()
                    }
                    val flow = MaskFlow()
                    var frameCount = 0
                    var lastLog = 0L
                    camera.run { frame ->
                        val start = nowMs()
                        val (rgb,depth,lens,view,optics) = frame
                        val headUp = view.rotation.conjugate().rotateVector(UP.vec()).v()
                        val up = optics?.directionFromHead(headUp) ?: headUp
                        val instances = try { model?.find(rgb,lens).orEmpty() }
                        catch (e: RuntimeException) {
                            Log.w(TAG,"instance inference failed",e)
                            model?.close()
                            model = null
                            emptyList()
                        }
                        val relief = DepthMasks.find(rgb,depth,lens.fx,lens.fy,lens.cx,lens.cy,up)
                        val contours = Contours.find(rgb,depth)
                        val list = ArrayList<Candidate>()
                        val tracked = flow.update(rgb,depth,instances + relief + contours)
                        for (mask in tracked) {
                            val b = Cutout.build(mask,rgb,depth,lens) { p ->
                                view.ray.origin + view.rotation.rotateVector((optics?.toHead(p) ?: p).vec()).v()
                            } ?: continue
                            if (list.none { (it.center-b.center).length() < maxOf(.055f,it.size.maxAxis()*.48f,b.size.maxAxis()*.48f) })
                                list.add(b)
                            if (list.size == SLOTS) break
                        }
                        val now = nowMs()
                        if (now - lastLog >= 3000) {
                            Log.i(TAG,"vision frames=$frameCount model=${model!=null} instances=${instances.size} depthMasks=${relief.size} contours=${contours.size} tracked=${tracked.size} objects=${list.size} ms=${now-start}")
                            lastLog = now
                        }
                        frameCount++
                        if (now-start < 900) withContext(Dispatchers.Main.immediate) {
                            last = now
                            error = false
                            receive(list)
                        }
                    }
                } catch (e: Throwable) {
                    if (e is CancellationException && e !is TimeoutCancellationException) throw e
                    error = true
                    Log.w(TAG,"VST capture failed",e)
                    retries++
                } finally {
                    model?.close()
                }
                delay(1800)
            }
        }
    }
    fun stop() {
        val old = job ?: return
        old.cancel()
        prior = old
        job = null
        last = 0
        error = false
    }
}
