package com.passworked.pulsepop

import android.os.SharedMemory
import com.bytedance.pico.openmr.spatial.pack.SSMRJNIWrapper as Runtime
import com.bytedance.pico.openmr.spatial.pack.SSMRJNIWrapper.PipelineJNIWrapper as Graph
import com.bytedance.pico.openmr.spatial.pack.utils.PipelineTensorMap as Bindings
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import java.nio.ByteOrder

/**
 * One short-lived graph per SpatialML start. The Spatial-mode CameraSpaceToWorld
 * output is fixed relative to the head, not a Stage pose. Only consume the result
 * after the trailing assignment has published completion.
 * ABI and operator contracts verified against PICO-Spatial-SDK-Sample-SpatialML
 * (perception, FaceLandmarkerGraph camera initialization, Spatial BOM 6.3.4).
 */
internal object OpticalCalibration {
    private const val MATRIX = 0x44801
    private const val RGB = 0x11803
    private const val STAMP = 0x24404

    private fun floatMemory(n: Int, fill: Float, submit: (SharedMemory) -> Unit) {
        SharedMemory.create("PulsePop-calibration", n*4).use { memory ->
            val data = memory.mapReadWrite()
            try {
                val out = data.order(ByteOrder.nativeOrder()).asFloatBuffer()
                repeat(n) { out.put(fill) }
            } finally { SharedMemory.unmap(data) }
            submit(memory)
        }
    }

    private fun read(id: Long, n: Int) = Runtime.readbackSharedMemory(id).use { memory ->
        val data = memory.mapReadOnly()
        try {
            check(data.remaining() == n*4)
            FloatArray(n).also { data.order(ByteOrder.nativeOrder()).asFloatBuffer().get(it) }
        } finally { SharedMemory.unmap(data) }
    }

    suspend fun load(): Optics {
        val release = ArrayDeque<() -> Unit>()
        fun own(id: Long, cleanup: (Long) -> Unit): Long {
            check(id != 0L)
            release.addFirst { cleanup(id) }
            return id
        }
        try {
            val session = own(Runtime.createSessionHandle(0,512,512,0,0,0), Runtime::destroySessionHandle)
            fun global(side: Int): Long {
                val id = own(Runtime.createTensor(session,MATRIX,intArrayOf(side,side)), Runtime::destroyTensor)
                floatMemory(side*side,0f) { Runtime.resetTensor(id,it) }
                return id
            }
            val optical = global(4)
            val done = global(1)
            val mapping = own(Bindings.create(),Bindings::destroy)
            val pipeline = own(Graph.create(session),Graph::destroy)
            fun tensor(format: Int, vararg dims: Int, output: Long = 0L): Long {
                val id = Graph.createTensor(pipeline,format,dims,output == 0L)
                check(id != 0L)
                if (output != 0L) Bindings.add(mapping,id,output)
                return id
            }
            fun op(code: Int) = Graph.addOperator(pipeline,code,null).also { check(it != 0L) }
            val time = tensor(STAMP,1)
            val image = tensor(RGB,128,128)
            val left = tensor(MATRIX,4,4,output=optical)
            val complete = tensor(MATRIX,1,1,output=done)
            val one = tensor(MATRIX,1,1)
            floatMemory(1,1f) { Graph.resetTensor(pipeline,one,it) }
            val capture = op(23)
            Graph.setResult(capture,image,"left image")
            Graph.setResult(capture,time,"timestamp")
            val extrinsic = op(22)
            Graph.setOperand(extrinsic,time,"timestamp")
            Graph.setResult(extrinsic,left,"left")
            val assign = op(18)
            Graph.setOperand(assign,one,0)
            Graph.setResult(assign,complete,0)
            check(Graph.submit(pipeline,0,0,mapping) != 0L)
            withTimeout(2200) {
                do { delay(24) } while (read(done,1)[0] != 1f)
            }
            return Optics(read(optical,16))
        } finally {
            release.forEach { runCatching(it) }
        }
    }
}
