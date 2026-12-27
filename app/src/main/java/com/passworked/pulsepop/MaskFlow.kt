package com.passworked.pulsepop

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Per-camera, single-worker tracker. Retain only sampled foreground evidence
 * and the exact silhouette, never an entire RGB or depth frame.
 */
internal class MaskFlow {
    private companion object {
        const val LIMIT = 6
        const val SAMPLES = 80
        const val SEARCH = 12
        const val STRIDE = SEARCH * 2 + 1
        const val MAX_MISSES = 2
    }

    private class Track(val mask: Mask, val missed: Int, val x0: Int, val x1: Int,
                        val y0: Int, val y1: Int) {
        val points = IntArray(SAMPLES)
        val colors = IntArray(SAMPLES)
        val distances = FloatArray(SAMPLES)
        var count = 0
    }

    private var previous = emptyList<Track>()
    private val costs = IntArray(STRIDE * STRIDE)
    private val owner = ByteArray(256 * 256)
    private val overlap = IntArray(LIMIT)

    fun update(rgb: IntArray, depth: FloatArray, detected: List<Mask>): List<Mask> {
        if (rgb.size != 256 * 256 || depth.size != 64 * 64) {
            previous = emptyList()
            return emptyList()
        }
        owner.fill(0)
        val out = ArrayList<Mask>(LIMIT)
        val next = ArrayList<Track>(LIMIT)
        fun accept(mask: Mask, missed: Int) {
            if (mask.pixels.size !in 26..18000) return
            overlap.fill(0)
            var shared = 0
            for (p in mask.pixels) {
                if (p !in owner.indices) return
                val slot = owner[p] - 1
                if (slot < 0) continue
                shared++
                // A small boundary disagreement can be trimmed. Substantial
                // overlap with either silhouette means a duplicate detection.
                if (++overlap[slot] * 5 >= out[slot].pixels.size || shared * 5 >= mask.pixels.size) return
            }
            val item = if (shared == 0) mask else {
                val pixels = IntArray(mask.pixels.size - shared)
                if (pixels.size < 26) return
                var n = 0
                for (p in mask.pixels) if (owner[p].toInt() == 0) pixels[n++] = p
                mask.copy(pixels = pixels)
            }
            val track = sample(item, missed, rgb, depth)
            if (track == null && missed > 0) return
            out.add(item)
            for (p in item.pixels) owner[p] = out.size.toByte()
            if (track != null && missed < MAX_MISSES) next.add(track)
        }
        for (mask in detected) {
            if (out.size == LIMIT) break
            accept(mask, 0)
        }
        for (track in previous) {
            if (out.size == LIMIT) break
            val moved = match(track, rgb, depth) ?: continue
            accept(moved, track.missed + 1)
        }
        previous = next
        return out
    }

    private fun depthIndex(p: Int) = (p ushr 10) * 64 + ((p and 255) ushr 2)

    private fun difference(a: Int, b: Int) =
        abs((a shr 16 and 255) - (b shr 16 and 255)) +
        abs((a shr 8 and 255) - (b shr 8 and 255)) + abs((a and 255) - (b and 255))

    private fun sample(mask: Mask, missed: Int, rgb: IntArray, depth: FloatArray): Track? {
        var x0 = 255
        var x1 = 0
        var y0 = 255
        var y1 = 0
        for (p in mask.pixels) {
            x0 = min(x0, p and 255)
            x1 = max(x1, p and 255)
            y0 = min(y0, p ushr 8)
            y1 = max(y1, p ushr 8)
        }
        if (x1 - x0 < 3 || y1 - y0 < 3) return null
        val track = Track(mask.copy(pixels = mask.pixels.copyOf()), missed, x0, x1, y0, y1)
        val n = min(SAMPLES, mask.pixels.size)
        var red = 0
        var green = 0
        var blue = 0
        // Jitter each stratum to avoid always sampling the same column of a run.
        for (i in 0 until n) {
            val start = i * mask.pixels.size / n
            val end = (i+1) * mask.pixels.size / n
            val p = mask.pixels[start + ((i * 1103515245 + 12345) ushr 8) % (end-start)]
            val d = depth[depthIndex(p)]
            if (d !in .24f..3.65f) continue
            val color = rgb[p]
            red += color shr 16 and 255
            green += color shr 8 and 255
            blue += color and 255
            val j = track.count++
            track.points[j] = p
            track.colors[j] = color
            track.distances[j] = d
        }
        val count = track.count
        if (count < n * .6f) return null
        val mean = ((red/count) shl 16) or ((green/count) shl 8) or (blue/count)
        var contrast = 0
        for (i in 0 until count) contrast += min(150, difference(mean, track.colors[i]))
        return if (contrast >= count * 38) track else null
    }

    private fun match(t: Track, rgb: IntArray, depth: FloatArray): Mask? {
        val xs = max(-SEARCH, -t.x0)..min(SEARCH, 255-t.x1)
        val ys = max(-SEARCH, -t.y0)..min(SEARCH, 255-t.y1)
        var best = Int.MAX_VALUE
        var dx = 0
        var dy = 0
        var index = 0
        // Robust sparse template matching. Bound the influence of an occasional
        // bad colour, but never extrapolate beyond the visible frame.
        for (y in ys) for (x in xs) {
            val offset = y*256+x
            var cost = 0
            for (i in 0 until t.count) {
                cost += min(144, difference(t.colors[i], rgb[t.points[i]+offset]))
            }
            costs[index++] = cost
            if (cost < best) { best = cost; dx = x; dy = y }
        }
        if (best > t.count * 52) return null
        val ambiguous = best + max(6*t.count, best/5)
        index = 0
        for (y in ys) for (x in xs) {
            val cost = costs[index++]
            if ((abs(x-dx) > 1 || abs(y-dy) > 1) && cost <= ambiguous) return null
        }
        val shift = dy*256 + dx
        var consistent = 0
        var nearer = 0
        for (i in 0 until t.count) {
            val p = t.points[i] + shift
            val z = depth[depthIndex(p)]
            if (z !in .24f..3.65f) continue
            val previousZ = t.distances[i]
            val tolerance = .032f + previousZ * .045f
            if (z < previousZ - tolerance) nearer++
            if (abs(z-previousZ) <= tolerance && difference(t.colors[i],rgb[p]) <= 78) consistent++
        }
        if (consistent < t.count * .7f || nearer > t.count * .2f) return null
        val pixels = IntArray(t.mask.pixels.size) { t.mask.pixels[it] + shift }
        return Mask(pixels, t.mask.label, t.mask.confidence * .8f)
    }
}
