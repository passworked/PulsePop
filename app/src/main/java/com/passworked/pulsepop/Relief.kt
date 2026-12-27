package com.passworked.pulsepop

import kotlin.math.*

/** Fallback for a fused mesh where objects and support share vertices.
 * Split peaks above local saddles instead of requiring a room-wide support plane.
 * All samples are world-registered and discarded after this scan.
 */
internal object Relief {
    private const val CELL = .025f
    private const val N = 320
    private const val BORDER = 14
    private const val CAP = .036f
    private val neighbours = intArrayOf(1, N+1, N, N-1, -1, -N-1, -N, 1-N)

    fun detect(faces: List<Face>, eye: V, forward: V): List<Candidate> {
        if (faces.isEmpty() || !eye.finite() || !forward.finite() || forward.length() < .01f)
            return emptyList()
        val grid = Grid(eye, forward.unit())
        for (f in faces) grid.project(f)
        return grid.peaks().sortedByDescending { (it.center - eye).unit().dot(grid.view) }
            .take(18).filter { Detector.visible(it, eye, faces) }.take(12)
    }

    private class Grid(val eye: V, val view: V) {
        private val ox = floor(eye.x / CELL) - N / 2
        private val oz = floor(eye.z / CELL) - N / 2
        private val height = FloatArray(N * N) { Float.NEGATIVE_INFINITY }
        private val sideBase = FloatArray(N * N) { Float.POSITIVE_INFINITY }
        private val visited = BooleanArray(N * N)
        private val queue = IntArray(N * N)
        private val drops = FloatArray(8)

        private fun vertex(p: V, foot: Float, top: Boolean) {
            val x = (p.x / CELL - ox).roundToInt()
            val z = (p.z / CELL - oz).roundToInt()
            if (x !in 1 until N - 1 || z !in 1 until N - 1) return
            val i = x + z * N
            if (top) height[i] = max(height[i], p.y)
            if (p.y - foot in .035f.. .425f) sideBase[i] = min(sideBase[i], foot)
        }

        // A vertical screen or wall has no meaningful plan area. Its edges can
        // establish the base of a real object but cannot create a peak alone.
        fun project(f: Face) {
            val (a, b, c) = f
            if (!a.finite() || !b.finite() || !c.finite()) return
            val low = minOf(a.y, b.y, c.y)
            if (low > eye.y + .32f || maxOf(a.y,b.y,c.y) < eye.y - 2.4f) return
            val normal = (b - a).cross(c - a)
            val length = normal.length()
            if (length < 1e-7f || !length.isFinite()) return
            val top = abs(normal.y) > .12f * length
            vertex(a, low, top)
            vertex(b, low, top)
            vertex(c, low, top)
            if (!top) return

            // Rasterize sparse triangles into the upper envelope, including
            // slopes. Empty cells stay unknown, never interpreted as a drop.
            val ax = a.x / CELL - ox
            val az = a.z / CELL - oz
            val bx = b.x / CELL - ox
            val bz = b.z / CELL - oz
            val cx = c.x / CELL - ox
            val cz = c.z / CELL - oz
            val x0 = max(1, ceil(minOf(ax,bx,cx)).toInt())
            val x1 = min(N-2, floor(maxOf(ax,bx,cx)).toInt())
            val z0 = max(1, ceil(minOf(az,bz,cz)).toInt())
            val z1 = min(N-2, floor(maxOf(az,bz,cz)).toInt())
            if (x1 < x0 || z1 < z0) return
            val det = (bx-ax)*(cz-az) - (bz-az)*(cx-ax)
            if (abs(det) < 1e-5f) return
            for (z in z0..z1) for (x in x0..x1) {
                val u = ((x-ax)*(cz-az) - (z-az)*(cx-ax)) / det
                val v = ((z-az)*(bx-ax) - (x-ax)*(bz-az)) / det
                if (u < -.001f || v < -.001f || u + v > 1.001f) continue
                val i = z * N + x
                height[i] = max(height[i], a.y + u*(b.y-a.y) + v*(c.y-a.y))
            }
        }

        fun peaks(): List<Candidate> {
            val out = ArrayList<Candidate>()
            for (z in BORDER until N-BORDER) for (x in BORDER until N-BORDER) {
                val i = z * N + x
                if (visited[i] || !height[i].isFinite() || height[i] > eye.y + .32f) continue
                if (neighbours.any { height[i + it] > height[i] }) continue
                peak(i)?.let { out.add(it) }
            }
            return out
        }

        private fun peak(seed: Int): Candidate? {
            val top = height[seed]
            var left = seed % N
            var right = left
            var front = seed / N
            var back = front
            var read = 0
            var size = 1
            var higher = false
            var feet = 0
            var depth = 0f
            visited[seed] = true
            queue[0] = seed
            while (read < size) {
                val i = queue[read++]
                left = min(left, i % N)
                right = max(right, i % N)
                front = min(front, i / N)
                back = max(back, i / N)
                val side = top - sideBase[i]
                if (side in .038f.. .425f) { depth += side; feet++ }
                for (step in neighbours) {
                    val j = i + step
                    if (height[j] > top + .012f) { higher = true; continue }
                    if (visited[j] || height[j] < top - CAP) continue
                    visited[j] = true
                    queue[size++] = j
                }
            }
            val w = right - left + 1
            val d = back - front + 1
            if (higher || size < 3 || min(w,d) < 2 || max(w,d) > 17 ||
                max(w,d) > 5 * min(w,d) || size < w * d * .28f) return null
            val x = (left + right) / 2
            val z = (front + back) / 2
            if (x !in BORDER until N-BORDER || z !in BORDER until N-BORDER) return null

            // Estimate prominence from several directions. An opposite pair
            // rules out isolated desk edges and ramps. If no surrounding plane
            // survived the scan, require several independently sampled sides.
            var count = 0
            var mask = 0
            for (k in neighbours.indices) {
                var fall = 0f
                var i = z * N + x
                for (r in 1..11) {
                    i += neighbours[k]
                    val v = top - height[i]
                    if (v in .038f.. .425f) fall = max(fall, v)
                }
                if (fall > 0f) {
                    mask = mask or (1 shl k)
                    drops[count++] = fall
                }
            }
            val h = when {
                count >= 4 && mask and (mask shr 4) != 0 -> {
                    drops.sort(0, count)
                    drops[(count - 1) / 2]
                }
                feet >= 3 -> depth / feet
                else -> return null
            }
            val center = V((ox + (left + right)*.5f)*CELL, top - h*.5f, (oz + (front + back)*.5f)*CELL)
            val delta = center - eye
            val distance = delta.length()
            if (distance !in .35f..3.5f || delta.dot(view) < .58f * distance) return null
            return Candidate(center, V(w * CELL, h, d * CELL))
        }
    }
}
