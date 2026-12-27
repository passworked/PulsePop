package com.passworked.pulsepop

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.tensorflow.lite.Interpreter

private const val FRAME = 256
private const val SIDE = 320
private const val PROTO = 80
private const val ANCHORS = 2100
private const val CLASSES = 80
private const val CHANNELS = 32

// Each destination pixel samples the corresponding source pixel center.
private class Axis(src: Int, dst: Int, span: Float = src.toFloat(), start: Float = 0f) {
    val low = IntArray(dst)
    val high = IntArray(dst)
    val part = FloatArray(dst)
    init {
        for (i in 0 until dst) {
            val coord = (start + (i + 0.5f) * span / dst - 0.5f).coerceIn(0f, src - 1f)
            low[i] = coord.toInt()
            high[i] = min(low[i] + 1, src - 1)
            part[i] = coord - low[i]
        }
    }
}

/** One instance per camera worker. Do not enqueue old frames while inference is busy. */
internal class Instances(context: Context) : AutoCloseable {
    private var sequence = 0
    private val model = context.assets.open("yolo11n-seg.tflite").use { stream ->
        val bytes = stream.readBytes()
        ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply {
            put(bytes)
            rewind()
        }
    }
    private val runner = Interpreter(model, Interpreter.Options().setNumThreads(2).setUseXNNPACK(true))
    private val decoder = MaskDecoder()
    private val input = FloatBuffer.allocate(3 * SIDE * SIDE)
    private val args = arrayOf<Any>(input)
    private val boxes = FloatBuffer.wrap(decoder.head)
    private val masks = FloatBuffer.wrap(decoder.proto)
    private val outputs = mapOf<Int, Any>(
        runner.getOutputIndex("Identity") to boxes,
        runner.getOutputIndex("Identity_1") to masks
    )
    private var resize = Axis(FRAME, SIDE)
    private var crop = FRAME
    private var height = SIDE
    private var vertical = resize
    private var closed = false

    @Synchronized
    fun find(rgb: IntArray, lens: Lens): List<Mask> {
        check(!closed)
        require(rgb.size == FRAME * FRAME)
        // The 320-pixel YOLO11n export expects RGB / 255 in NHWC order.
        val data = input.array()
        // Rectified VST is resampled to a square by the SDK. Restore optical aspect
        // ratio before inference, and undo the padding for BOTH boxes and mask logits.
        val rows = (SIDE * lens.fx / lens.fy).roundToInt().coerceIn(SIDE/2,SIDE)
        val scan = if (sequence++ % 3 == 1) 160 else FRAME
        if (rows != height || crop != scan) {
            crop = scan
            resize = Axis(FRAME, SIDE, crop.toFloat(), (FRAME-crop)*.5f)
            height = rows
            vertical = Axis(FRAME, height, crop.toFloat(), (FRAME-crop)*.5f)
            data.fill(114f/255f)
        }
        val pad = (SIDE-height)/2
        for (channel in 0..2) {
            val shift = 16 - channel * 8
            var cursor = pad*SIDE*3+channel
            for (y in 0 until height) {
                val y0 = vertical.low[y] * FRAME
                val y1 = vertical.high[y] * FRAME
                val fy = vertical.part[y]
                for (x in 0 until SIDE) {
                    val x0 = resize.low[x]
                    val x1 = resize.high[x]
                    val fx = resize.part[x]
                    val a = (rgb[y0 + x0] ushr shift) and 255
                    val b = (rgb[y0 + x1] ushr shift) and 255
                    val c = (rgb[y1 + x0] ushr shift) and 255
                    val d = (rgb[y1 + x1] ushr shift) and 255
                    val top = a + (b - a) * fx
                    val bottom = c + (d - c) * fx
                    data[cursor] = (top + (bottom - top) * fy) / 255f
                    cursor += 3
                }
            }
        }
        input.rewind()
        boxes.rewind()
        masks.rewind()
        runner.runForMultipleInputsOutputs(args, outputs)
        return decoder.decode(height).mapNotNull { it.fromCrop(crop) }
    }

    @Synchronized
    override fun close() {
        if (!closed) {
            closed = true
            runner.close()
        }
    }
}

/** COCO labels are zero based. Only explicitly allowed handheld and tabletop classes survive. */
internal class MaskDecoder {
    val head = FloatArray((4 + CLASSES + CHANNELS) * ANCHORS)
    val proto = FloatArray(CHANNELS * PROTO * PROTO)
    private val logits = FloatArray(PROTO * PROTO)
    private val weights = FloatArray(CHANNELS)
    private val score = FloatArray(ANCHORS)
    private val label = IntArray(ANCHORS)
    private val sample = Axis(PROTO, FRAME)
    private var ySample = sample
    private var activeRows = SIDE
    private val pixels = IntArray(FRAME * FRAME)

    private data class Box(
        val anchor: Int, val label: Int, val score: Float,
        val x0: Int, val y0: Int, val x1: Int, val y1: Int
    ) {
        val area = (x1 - x0) * (y1 - y0)
        fun overlaps(other: Box): Boolean {
            val w = min(x1, other.x1) - max(x0, other.x0)
            val h = min(y1, other.y1) - max(y0, other.y0)
            if (w <= 0 || h <= 0) return false
            return w * h > 0.5f * (area + other.area - w * h)
        }
    }

    private fun allowed(id: Int) = when (id) {
        32, in 39..55, 58, in 63..67, in 73..79 -> true
        else -> false
    }

    fun decode(rows: Int = SIDE): List<Mask> {
        val topPad = (SIDE-rows)/2
        if (rows != activeRows) {
            activeRows = rows
            ySample = Axis(PROTO, FRAME, PROTO*rows.toFloat()/SIDE, PROTO*topPad.toFloat()/SIDE)
        }
        fun unpad(y: Float) = (y*SIDE - topPad*FRAME)/rows
        // Find each anchor's highest score across *all* classes before applying the allowlist.
        score.fill(0.19f)
        label.fill(-1)
        for (c in 0 until CLASSES) {
            val offset = (4 + c) * ANCHORS
            for (i in 0 until ANCHORS) {
                val s = head[offset + i]
                if (s > score[i]) {
                    score[i] = s
                    label[i] = c
                }
            }
        }
        val candidates = ArrayList<Box>()
        for (i in 0 until ANCHORS) {
            if (!allowed(label[i])) continue
            val cx = head[i]
            val cy = head[ANCHORS + i]
            val width = head[2 * ANCHORS + i]
            val height = head[3 * ANCHORS + i]
            if (!(width > 0 && height > 0 && cx.isFinite() && cy.isFinite())) continue
            // Torch LiteRT exports use model pixels. Older Ultralytics exports use unit coordinates.
            val scale = if (max(max(cx, cy), max(width, height)) <= 1.5f) FRAME.toFloat() else FRAME.toFloat() / SIDE
            val x0 = ((cx - width * 0.5f) * scale).toInt().coerceIn(0, FRAME)
            val y0 = unpad((cy - height * 0.5f) * scale).toInt().coerceIn(0, FRAME)
            val x1 = ceil((cx + width * 0.5f) * scale).toInt().coerceIn(0, FRAME)
            val y1 = ceil(unpad((cy + height * 0.5f) * scale)).toInt().coerceIn(0, FRAME)
            if (x1 - x0 < 4 || y1 - y0 < 4) continue
            val box = Box(i, label[i], score[i], x0, y0, x1, y1)
            if (box.area in 28..24576) candidates.add(box)
        }
        candidates.sortByDescending { it.score }
        val picked = ArrayList<Box>(12)
        val result = ArrayList<Mask>(8)
        for (box in candidates) {
            if (picked.any { it.overlaps(box) }) continue
            picked.add(box)
            mask(box)?.let(result::add)
            if (picked.size >= 12 || result.size >= 8) break
        }
        return result
    }

    private fun mask(box: Box): Mask? {
        // Dot product over 32 planes, limited to the crop and its bilinear sampling margin.
        val first = sample.low[box.x0]
        val last = sample.high[box.x1 - 1]
        val rows = ySample.low[box.y0]..ySample.high[box.y1 - 1]
        for (k in 0 until CHANNELS) {
            weights[k] = head[(4 + CLASSES + k) * ANCHORS + box.anchor]
        }
        for (y in rows) {
            val row = y * PROTO
            for (i in row + first..row + last) {
                var logit = 0f
                val base = i * CHANNELS
                for (k in 0 until CHANNELS) logit += weights[k] * proto[base + k]
                logits[i] = logit
            }
        }
        var n = 0
        for (y in box.y0 until box.y1) {
            val y0 = ySample.low[y] * PROTO
            val y1 = ySample.high[y] * PROTO
            val fy = ySample.part[y]
            for (x in box.x0 until box.x1) {
                val x0 = sample.low[x]
                val x1 = sample.high[x]
                val fx = sample.part[x]
                val top = logits[y0 + x0] * (1f - fx) + logits[y0 + x1] * fx
                val bottom = logits[y1 + x0] * (1f - fx) + logits[y1 + x1] * fx
                if (top + (bottom - top) * fy > 0f) pixels[n++] = y * FRAME + x
            }
        }
        if (n < 20 || n < box.area * 0.08f) return null
        return Mask(pixels.copyOf(n), box.label, box.score)
    }
}

/** Return enlarged detections to the original depth grid. Ignore clipped detections. */
internal fun Mask.fromCrop(side: Int): Mask? {
    if (side == FRAME) return this
    val start = (FRAME-side)/2
    val seen = BooleanArray(side*side)
    val out = IntArray(pixels.size)
    var n = 0
    for (p in pixels) {
        val x = (p%FRAME)*side/FRAME
        val y = (p/FRAME)*side/FRAME
        if (x == 0 || y == 0 || x == side-1 || y == side-1) return null
        val i = y*side+x
        if (seen[i]) continue
        seen[i] = true
        out[n++] = (start+y)*FRAME+start+x
    }
    return if (n < 26) null else Mask(out.copyOf(n),label,confidence)
}
