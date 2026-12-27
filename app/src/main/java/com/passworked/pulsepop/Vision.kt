package com.passworked.pulsepop

import android.app.Activity
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal class Vision(private val scope: CoroutineScope, private val sensors: Sensors) {
    private var job: Job? = null
    private var prior: Job? = null
    var last = 0L
        private set
    var error = false
        private set
    var count = 0
        private set

    fun start(host: Activity, receive: (List<Candidate>) -> Unit) {
        if (job != null) return
        job = scope.launch {
            prior?.join()
            var retries = 0
            while (isActive && retries < 3) {
                try {
                    withContext(Dispatchers.Default) {
                        val camera = Camera(host,sensors.history)
                        val flow = MaskFlow()
                        var frameCount = 0
                        var lastLog = 0L
                        var previous = -1
                        // One capture can run in parallel with the prior inference. Never queue old poses.
                        val incoming = Channel<Exposure>(Channel.CONFLATED)
                        Instances(host.applicationContext).use { model ->
                            PersonCheck(host.applicationContext).use { check ->
                                val producer = launch {
                                    try { camera.run { incoming.send(it) } } finally { incoming.close() }
                                }
                                try {
                                    for (frame in incoming) {
                                        val start = nowMs()
                                        val (rgb,depth,lens,view,optics) = frame
                                        val instances = model.find(rgb,lens).filter { it.label == PERSON }
                                        val accepted = check.filter(rgb,lens,instances)
                                        val tracked = flow.update(rgb,depth,accepted)
                                        val people = tracked.mapNotNull { mask ->
                                            Cutout.build(mask,rgb,depth,lens) { p ->
                                                view.ray.origin + view.rotation.rotateVector((optics?.toHead(p) ?: p).vec()).v()
                                            }
                                        }
                                        val now = nowMs()
                                        if (now-lastLog >= 3000 || people.size != previous) {
                                            val edges = people.sumOf { it.cutout?.edges?.size ?: 0 }
                                            Log.i(TAG,"people frame=$frameCount detected=${instances.size} confidence=${instances.firstOrNull()?.confidence ?: 0f} confirmed=${accepted.size} tracked=${tracked.size} projected=${people.size} edgeVertices=$edges ms=${now-start}")
                                            lastLog = now
                                            previous = people.size
                                        }
                                        frameCount++
                                        if (now - start < 650) withContext(Dispatchers.Main.immediate) {
                                            last = now
                                            error = false
                                            count = accepted.size
                                            receive(people)
                                        }
                                    }
                                } finally {
                                    producer.cancel()
                                    incoming.cancel()
                                }
                            }
                        }
                    }
                } catch (e: Throwable) {
                    currentCoroutineContext().ensureActive()
                    error = true
                    Log.w(TAG,"Person segmentation unavailable",e)
                    retries++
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
        count = 0
        error = false
    }
}
