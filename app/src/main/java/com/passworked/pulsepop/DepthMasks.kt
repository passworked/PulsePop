package com.passworked.pulsepop

import kotlin.math.*

/** A geometric complement to semantic segmentation. Depth is camera Z magnitude,
 * not distance along a unit ray. All buffers are local to one aligned RGB-D frame.
 */
internal object DepthMasks {
    private const val W = 64
    private const val COUNT = W * W
    private const val STEP = .012f
    private const val LEVELS = 200
    private val links = intArrayOf(-1, 1, -W, W, -W-1, -W+1, W-1, W+1)

    fun find(rgb: IntArray, depth: FloatArray, fx: Float, fy: Float, cx: Float, cy: Float, up: V): List<Mask> {
        if (rgb.size != 256*256 || depth.size != COUNT || !fx.isFinite() || !fy.isFinite() ||
            fx <= 0f || fy <= 0f || !cx.isFinite() || !cy.isFinite() ||
            !up.finite() || up.length() < .1f) return emptyList()
        val frame = Frame(rgb, depth, fx, fy)
        frame.segment(cx, cy, up.unit())
        return frame.masks()
    }

    private fun colorDistance(a: Int, b: Int): Int =
        abs((a shr 16 and 255) - (b shr 16 and 255)) +
        abs((a shr 8 and 255) - (b shr 8 and 255)) + abs((a and 255) - (b and 255))

    private class Frame(val rgb: IntArray, val z: FloatArray, val fx: Float, val fy: Float) {
        private val h = FloatArray(COUNT) { Float.NaN }
        private val color = IntArray(COUNT)
        private val owner = IntArray(COUNT)
        private val queue = IntArray(COUNT)
        private val open = BooleanArray(COUNT)
        private val confidence = FloatArray(17)
        private var objects = 0

        fun segment(cx: Float, cy: Float, up: V) {
            for (i in 0 until COUNT) {
                val u = (i % W) * 4 + 2
                val v = (i / W) * 4 + 2
                color[i] = rgb[v * 256 + u]
                if (z[i] in .2f..4f)
                    h[i] = z[i] * ((u-cx)/fx * up.x + (cy-v)/fy * up.y - up.z)
            }

            // Count height modes only on locally level patches. A vertical wall
            // viewed head on also has many samples of identical height in one row.
            val bins = IntArray(LEVELS)
            val levels = FloatArray(LEVELS)
            for (i in W+1 until COUNT-W-1) {
                if (i % W == 0 || i % W == W-1 || !h[i].isFinite()) continue
                val bin = (-h[i] / STEP).roundToInt()
                if (bin !in 4 until LEVELS-1) continue
                val tolerance = .009f + z[i] * .007f
                // Invalid neighbours are NaN. They cannot confirm a support patch.
                val horizontal = abs(h[i-1]-h[i]) <= tolerance || abs(h[i+1]-h[i]) <= tolerance
                val vertical = abs(h[i-W]-h[i]) <= tolerance || abs(h[i+W]-h[i]) <= tolerance
                if (!horizontal || !vertical) continue
                bins[bin]++
                levels[bin] += h[i]
            }
            for (layer in 1..4) {
                var mode = 1
                var count = 0
                for (j in 1 until LEVELS-1) {
                    val n = bins[j-1] + bins[j] + bins[j+1]
                    if (n > count || n == count && bins[j] > bins[mode]) {
                        count = n
                        mode = j
                    }
                }
                if (count < 24 || objects == confidence.lastIndex) break
                val base = (levels[mode-1] + levels[mode] + levels[mode+1]) / count
                for (j in max(0,mode-4)..min(LEVELS-1,mode+4)) {
                    bins[j] = 0
                    levels[j] = 0f
                }
                for (i in 0 until COUNT) {
                    open[i] = owner[i] == 0 && h[i] - base in (.011f + .004f * z[i]).. .42f
                }
                for (i in 0 until COUNT) {
                    if (open[i]) component(i, base)
                    if (objects == confidence.lastIndex) break
                }
            }
        }

        private fun component(seed: Int, base: Float) {
            queue[0] = seed
            open[seed] = false
            var n = 1
            var head = 0
            var x0 = W
            var x1 = 0
            var y0 = W
            var y1 = 0
            var near = 4f
            var far = 0f
            var peak = 0f
            var contacts = 0
            var sides = 0
            var contrast = 0
            while (head < n) {
                val i = queue[head++]
                val x = i % W
                val y = i / W
                x0 = min(x0,x)
                x1 = max(x1,x)
                y0 = min(y0,y)
                y1 = max(y1,y)
                near = min(near,z[i])
                far = max(far,z[i])
                peak = max(peak,h[i]-base)
                for (k in links.indices) {
                    val j = i + links[k]
                    if (j !in 0 until COUNT || abs(j%W-x) > 1) continue
                    if (open[j]) {
                        val dz = abs(z[i]-z[j])
                        if (dz > .042f + .047f*near ||
                            (colorDistance(color[i],color[j]) > 160 && dz > .015f)) continue
                        open[j] = false
                        queue[n++] = j
                    } else if (k < 4) {
                        // Allow one missing stereo sample at an occluding edge.
                        val p = if (h[j].isFinite()) j else j + links[k]
                        if (p !in 0 until COUNT || abs(p%W-x) > 2) continue
                        if (abs(h[p]-base) < .017f && abs(z[i]-z[p]) < .35f) {
                            contacts++
                            sides = sides or (1 shl k)
                            contrast += colorDistance(color[i],color[p])
                        }
                    }
                }
            }
            if (n < 2 || contacts < 2 || Integer.bitCount(sides) < 2 ||
                peak < .016f + near*.004f || far-near > .42f ||
                x0 == 0 || x1 == W-1 || y0 == 0 || y1 == W-1) return
            val w = x1-x0+1
            val d = y1-y0+1
            val span = max(w*4f/fx,d*4f/fy) * near
            val edge = contrast.toFloat() / contacts
            if (span !in .024f.. .46f || n < w*d*.18f ||
                max(w,d) > 6*min(w,d) || n < 5 && edge < 48f ||
                peak < .033f && edge < 28f) return
            val id = ++objects
            confidence[id] = .48f + min(.16f,n*.012f) + min(.16f,edge*.001f) + min(.1f,peak*.9f)
            for (k in 0 until n) owner[queue[k]] = id
        }

        // Joint bilateral upsampling on the four enclosing depth samples.
        // Unknown and background samples compete with foreground. Assign each
        // full-resolution pixel only once, preserving holes and curved contours.
        fun masks(): List<Mask> {
            if (objects == 0) return emptyList()
            val labels = IntArray(rgb.size)
            val counts = IntArray(objects+1)
            for (y in 0 until W-1) for (x in 0 until W-1) {
                val i = y*W+x
                val a = owner[i]
                val b = owner[i+1]
                val c = owner[i+W]
                val d = owner[i+W+1]
                if (a+b+c+d == 0) continue
                val mixed = a != b || a != c || a != d
                for (v in 0..3) for (u in 0..3) {
                    val p = (4*y+2+v)*256 + 4*x+2+u
                    var id = a
                    if (mixed) {
                        var best = Int.MAX_VALUE
                        for (k in 0..3) {
                            val dx = u - (k and 1)*4
                            val dy = v - (k shr 1)*4
                            val j = i + (k and 1) + (k shr 1)*W
                            val cost = (dx*dx+dy*dy)*5 + min(110,colorDistance(rgb[p],color[j]))
                            if (cost < best) { best = cost; id = owner[j] }
                        }
                    }
                    labels[p] = id
                    counts[id]++
                }
            }
            val arrays = Array(objects+1) { IntArray(if (it == 0) 0 else counts[it]) }
            counts.fill(0)
            for (p in labels.indices) {
                val id = labels[p]
                if (id > 0) arrays[id][counts[id]++] = p
            }
            return (1..objects).filter { counts[it] >= 18 }
                .map { Mask(arrays[it], -1, confidence[it]) }.sortedByDescending { it.confidence }
        }
    }
}
