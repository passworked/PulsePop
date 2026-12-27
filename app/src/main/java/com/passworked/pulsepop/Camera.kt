package com.passworked.pulsepop

import android.content.Context
import android.graphics.Point
import android.util.Log
import com.pico.spatial.core.math.Quat
import com.pico.spatial.ml.readback.readbackContentSuspend
import com.pico.spatial.ml.securemr.GlobalTensor
import com.pico.spatial.ml.securemr.SpatialMLInstance
import com.pico.spatial.ml.securemr.SpatialMLSession
import com.pico.spatial.ml.securemr.Tensor
import kotlinx.coroutines.*
import java.nio.ByteOrder
import kotlin.math.*

internal const val CAMERA = "android.permission.CAMERA"
internal data class Exposure(val rgb: IntArray, val depth: FloatArray, val lens: Lens, val view: View, val optics: Optics?)
internal data class Mask(val pixels: IntArray, val label: Int, val confidence: Float)

/** Callback arrival time is an approximation of the sensor time. Never use a late render pose. */
internal class History {
    private data class Sample(val ns: Long, val view: View)
    private val poses = ArrayDeque<Sample>()
    @Synchronized fun add(view: View) {
        poses.addLast(Sample(System.nanoTime(),view))
        if (poses.size > 180) poses.removeFirst()
    }
    @Synchronized fun clear() = poses.clear()
    @Synchronized fun at(ns: Long): View? {
        val next = poses.indexOfFirst { it.ns >= ns }
        if (next < 0) return poses.lastOrNull()?.takeIf { ns-it.ns < 50_000_000L }?.view
        if (next == 0) return null
        val a = poses[next-1]
        val b = poses[next]
        if (b.ns-a.ns !in 1..100_000_000L) return null
        val t = (ns-a.ns).toFloat()/(b.ns-a.ns)
        val q = Quat.slerp(a.view.rotation,b.view.rotation,t)
        val p = a.view.ray.origin*(1-t) + b.view.ray.origin*t
        return View(Ray(p,q.rotateVector(V(0f,0f,-1f).vec()).v()),q)
    }
}

/** Reuse one stereo graph for one contiguous, permissioned Stage session. */
internal class Camera(private val context: Context, private val history: History) {
    private suspend fun GlobalTensor.bytes(expected: Int) = readbackContentSuspend().use { snap ->
        val src = snap.buffer.duplicate().order(ByteOrder.nativeOrder()).apply { rewind() }
        check(src.remaining() == expected) { "Unexpected camera packet ${src.remaining()}/$expected" }
        java.nio.ByteBuffer.allocate(expected).order(ByteOrder.nativeOrder()).apply { put(src); rewind() }
    }
    suspend fun run(consume: suspend (Exposure) -> Unit) = withContext(Dispatchers.Default) {
        val service = SpatialMLInstance.create(context.applicationContext)
        withTimeout(7500) { while (!service.ready) delay(70) }
        val optics = runCatching { OpticalCalibration.load() }.getOrElse {
            currentCoroutineContext().ensureActive()
            Log.w(TAG,"optical calibration unavailable, using approximate head origin",it)
            null
        }
        Log.i(TAG,"camera calibrated=${optics!=null}")
        val owner = checkNotNull(service.createSession(
            SpatialMLSession.InitInfo(512,512,0,0,0,SpatialMLSession.ContainerType.DISABLED)))
        val rgbLayout = Tensor.MultiDimensionalInitInfo(Tensor.DataType.Image.R8G8B8_U,intArrayOf(512,512))
        val xyzLayout = Tensor.MultiDimensionalInitInfo(Tensor.DataType.FLOAT32,intArrayOf(256,3))
        val kLayout = Tensor.MultiDimensionalInitInfo(Tensor.DataType.FLOAT32,intArrayOf(3,3))
        val image = owner.newGlobalTensor(rgbLayout)
        val rightImage = owner.newGlobalTensor(rgbLayout)
        val xyz = owner.newGlobalTensor(xyzLayout)
        val cal = owner.newGlobalTensor(kLayout)
        val stamp = owner.newGlobalTensor(Tensor.TimeStampInitInfo())
        val pipe = owner.newPipeline()
        val out = pipe.newPlaceholderLike(image)
        val rightOut = pipe.newPlaceholderLike(rightImage)
        val points = pipe.newPlaceholderLike(xyz)
        val intrinsics = pipe.newPlaceholderLike(cal)
        val time = pipe.newPlaceholderLike(stamp)
        val grid = Array(256) { Point(32*(it%16)+16,32*(it/16)+16) }
        pipe.apply {
            val left = newLocalTensor(rgbLayout)
            val right = newLocalTensor(rgbLayout)
            val timestamp = newLocalTensor(Tensor.TimeStampInitInfo())
            val matrix = newLocalTensor(kLayout)
            val coords = newLocalTensor(xyzLayout)
            rectifiedVSTAccess(right,left,timestamp,matrix)
            uvTo3DInCameraSpace(newLocalTensor(grid),timestamp,matrix,left,right,coords)
            copy(coords,points)
            copy(matrix,intrinsics)
            copy(left,out)
            copy(right,rightOut)
            copy(timestamp,time)
        }
        val bindings = mapOf(rightOut to rightImage, out to image, points to xyz, intrinsics to cal, time to stamp)
        var prevA = 0L
        var prevB = 0L
        var lastGood = nowMs()
        var total = 0
        while (isActive) {
            check(nowMs()-lastGood < 6000) { "VST stream stopped advancing" }
            val submit = System.nanoTime()
            pipe.submit(bindings,null,null)
            // The final copy publishes the capture identity. Do not overwrite a slot until it changes.
            var a: Long
            var b: Long
            withTimeout(2000) {
                do {
                    delay(18)
                    val capture = stamp.bytes(16)
                    a = capture.long
                    b = capture.long
                } while (a == prevA && b == prevB)
                prevA = a
                prevB = b
            }
            lastGood = nowMs()
            val coords = xyz.bytes(256*12)
            val k = cal.bytes(36)
            val pixels = image.bytes(512*512*3).array()
            val rightPixels = rightImage.bytes(512*512*3).array()
            val depth = FloatArray(256) { i ->
                val z = -coords.getFloat(i*12+8)
                if (z in .15f..5f) z else 0f
            }
            val lens = Lens(k.getFloat(0)*.5f,k.getFloat(16)*.5f,k.getFloat(8)*.5f,k.getFloat(20)*.5f)
            // B3110 VST stamps are four 32-bit lanes, [secHi, secLo, nsHi, nsLo].
            // Reject unsupported encodings, duplicate exposures and clock discontinuities.
            val sec = prevA ushr 32
            val nanos = prevB ushr 32
            if (nanos >= 1_000_000_000 || !lens.valid()) continue
            val captureTime = sec*1_000_000_000L + nanos
            val age = System.nanoTime() - captureTime
            if (total++%55 == 0) {
                Log.i(TAG,"VST frame=$total validDepth=${depth.count{it>0}} ageMs=${age/1000000}")
            }
            if (age !in 0..650_000_000L) continue
            val pose = history.at(captureTime) ?: continue
            fun downsample(pixels: ByteArray) = IntArray(256*256) {
                val i = ((it/256)*1024 + (it%256)*2)*3
                ((pixels[i].toInt() and 255) shl 16) or ((pixels[i+1].toInt() and 255) shl 8) or (pixels[i+2].toInt() and 255)
            }
            val rgb = downsample(pixels)
            val dense = Stereo.densify(rgb,downsample(rightPixels),depth)
            consume(Exposure(rgb,dense,lens,pose,optics))
            val elapsed = (System.nanoTime()-submit)/1_000_000L
            delay(max(8L,105L-elapsed))
        }
    }
}
