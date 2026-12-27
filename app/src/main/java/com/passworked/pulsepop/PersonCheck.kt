package com.passworked.pulsepop

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter

/** A separate body-pose check rejects chair backs, coats and other person-shaped objects.
 * Only compare evidence within the proposed mask. No pose coordinates leave this worker.
 */
internal class PersonCheck(context: Context) : AutoCloseable {
    private val model = context.assets.open("movenet-lightning.tflite").use {
        val data = it.readBytes()
        ByteBuffer.allocateDirect(data.size).order(ByteOrder.nativeOrder()).apply { put(data); rewind() }
    }
    private val net = Interpreter(model, Interpreter.Options().setNumThreads(2).setUseXNNPACK(true))
    private val input = ByteBuffer.allocateDirect(192*192*3).order(ByteOrder.nativeOrder())
    private val output = ByteBuffer.allocateDirect(17*3*4).order(ByteOrder.nativeOrder())
    private val pose = FloatArray(51)
    private val maskBits = BooleanArray(65536)
    private val confidence = FloatArray(17)
    private val history = PersonHistory()
    private val partial = PersonHistory(required = 3)

    init {
        require(net.getInputTensor(0).shape().contentEquals(intArrayOf(1,192,192,3)))
        require(net.getInputTensor(0).dataType() == DataType.UINT8)
        require(net.getOutputTensor(0).shape().contentEquals(intArrayOf(1,1,17,3)))
        require(net.getOutputTensor(0).dataType() == DataType.FLOAT32)
    }
    fun filter(rgb: IntArray, lens: Lens, proposals: List<Mask>): List<Mask> {
        val passed = ArrayList<Mask>()
        val sustained = ArrayList<Mask>()
        for (item in proposals) {
            if (item.label != PERSON || item.pixels.size < 144) continue
            var x0=255; var y0=255; var x1=0; var y1=0
            maskBits.fill(false)
            for (p in item.pixels) {
                val x=p and 255; val y=p shr 8
                maskBits[p]=true
                x0=min(x0,x); y0=min(y0,y); x1=max(x1,x); y1=max(y1,y)
            }
            val ratio = lens.fy/lens.fx
            val width = max((x1-x0+1).toFloat(),(y1-y0+1)/ratio)*1.18f
            val height = width*ratio
            val left = (x1+x0+1-width)*.5f
            val top = (y1+y0+1-height)*.5f
            input.clear()
            for (v in 0 until 192) {
                val y = floor(top+(v+.5f)*height/192).toInt()
                for (u in 0 until 192) {
                    val x = floor(left+(u+.5f)*width/192).toInt()
                    val pixel = if (x in 0..255 && y in 0..255) rgb[256*y+x] else 0
                    input.put((pixel ushr 16).toByte())
                    input.put((pixel ushr 8).toByte())
                    input.put(pixel.toByte())
                }
            }
            input.rewind()
            output.clear()
            net.run(input,output)
            output.rewind()
            output.asFloatBuffer().get(pose)
            val pad = (width*.035f).roundToInt().coerceIn(2,8)
            // A neighbour visible outside a chair proposal cannot validate the chair.
            for (i in confidence.indices) {
                val x = (left + width*pose[3*i+1]).toInt()
                val y = (top + height*pose[3*i]).toInt()
                var inside = false
                loop@for (yy in max(0,y-pad)..min(255,y+pad)) for (xx in max(0,x-pad)..min(255,x+pad)) {
                    if (maskBits[yy*256+xx]) { inside = true; break@loop }
                }
                confidence[i] = if (inside) pose[3*i+2] else 0f
            }
            val strongPose = poseEvidence(confidence)
            if (strongPose) passed.add(item)
            // A side view may show only one shoulder and part of the head.
            // Require more frames, overlapping masks and stronger segmentation.
            if (strongPose || partialEvidence(item.confidence,confidence)) sustained.add(item)
            if (passed.size == SLOTS) break
        }
        val full = history.confirm(passed)
        val side = partial.confirm(sustained)
        return full + side.filterNot { other -> full.any { it === other } }
    }
    override fun close() = net.close()
}

internal fun poseEvidence(confidence: FloatArray): Boolean {
    if (confidence.size != 17 || confidence.any { !it.isFinite() }) return false
    val face = (0..4).count { confidence[it] >= .36f }
    val shoulders = (5..6).count { confidence[it] >= .32f }
    val limbs = (7..16).count { confidence[it] >= .32f }
    return (face >= 2 && shoulders > 0 && confidence.take(7).max() >= .48f) ||
        (shoulders == 2 && limbs >= 2 && confidence.count { it >= .43f } >= 3) ||
        (face >= 3 && (0..4).count { confidence[it] >= .60f } >= 2)
}

internal fun partialEvidence(score: Float, confidence: FloatArray): Boolean {
    if (confidence.size != 17 || confidence.any { !it.isFinite() }) return false
    val decent = confidence.count { it >= .20f }
    return (score >= .64f && decent >= 2 && confidence.max() >= .30f) ||
        (score >= .80f && decent >= 1)
}

/** Track evidence across independently inferred frames, without retaining camera images. */
internal class PersonHistory(private val required: Int = 2) {
    private val runs = IntArray(SLOTS)
    private val previous = ByteArray(65536)
    private val sizes = IntArray(SLOTS)
    fun confirm(items: List<Mask>): List<Mask> {
        val lengths = IntArray(SLOTS)
        val taken = BooleanArray(SLOTS)
        val accepted = items.take(SLOTS).filterIndexed { index,mask ->
            val matches = IntArray(SLOTS)
            for (p in mask.pixels) {
                val slot = previous[p].toInt()-1
                if (slot >= 0) matches[slot]++
            }
            val best = matches.indices.filterNot { taken[it] }.maxByOrNull { matches[it] }
            val hit = best != null && matches[best] > max(mask.pixels.size,sizes[best]) * .25f
            lengths[index] = if (hit) {
                taken[best] = true
                min(runs[best]+1,required)
            } else 1
            lengths[index] >= required
        }
        lengths.copyInto(runs)
        previous.fill(0)
        items.take(SLOTS).forEachIndexed { i,item ->
            sizes[i]=item.pixels.size
            for (p in item.pixels) previous[p]=(i+1).toByte()
        }
        return accepted
    }
}
