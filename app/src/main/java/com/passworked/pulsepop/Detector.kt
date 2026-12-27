package com.passworked.pulsepop

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Extracts small, supported volumes from a snapshot of the Stage mesh (metres, Y up).
 * Run on a worker. Pass the room surfaces as well as the objects, excluding human vertices.
 * All state is local to a scan. A missing or untrustworthy mesh yields no candidates.
 */
internal object Detector {
    private const val CELL = .02f
    private const val SIDE = 400
    private const val CLEARANCE = .025f
    private const val MAX_SIZE = .425f

    fun detect(faces: List<Face>, eye: V, forward: V): List<Candidate> {
        if (faces.isEmpty() || !finite(eye) || !finite(forward) || forward.length() < .001f) {
            return emptyList()
        }
        val view = forward.unit()
        val room = ArrayList<Face>()
        val flat = ArrayList<Face>()
        val areas = FloatArray(136)
        val heights = FloatArray(areas.size)
        val low = eye.y - 2.4f
        for (f in faces) {
            val (a, b, c) = f
            if (!finite(a) || !finite(b) || !finite(c)) continue
            if (minOf(a.x, b.x, c.x) > eye.x + 4f || maxOf(a.x, b.x, c.x) < eye.x - 4f ||
                minOf(a.z, b.z, c.z) > eye.z + 4f || maxOf(a.z, b.z, c.z) < eye.z - 4f) continue
            val n = (b - a).cross(c - a)
            val area2 = n.length()
            if (area2 < 1e-7f || !area2.isFinite()) continue
            room.add(f)
            if (abs(n.y) < .96f * area2 || maxOf(a.y, b.y, c.y) - minOf(a.y, b.y, c.y) > .04f) continue
            val y = (a.y + b.y + c.y) / 3f
            val bin = floor((y - low) / CELL).toInt()
            if (bin !in areas.indices) continue
            flat.add(f)
            areas[bin] += area2 * .5f
            heights[bin] += y * area2 * .5f
        }
        if (flat.isEmpty()) return emptyList()

        // Weight horizontal levels by area, not tessellation. Pool neighbouring height
        // bins so small SLAM variations do not split one tabletop into separate layers.
        val grid = Grid(eye)
        val found = ArrayList<Candidate>()
        for (layer in 1..4) {
            var peak = 1
            var weight = 0f
            for (i in 1 until areas.lastIndex) {
                val a = areas[i - 1] + areas[i] + areas[i + 1]
                if (a > weight || (a == weight && areas[i] > areas[peak])) {
                    peak = i
                    weight = a
                }
            }
            if (weight < .12f) break
            val base = (heights[peak - 1] + heights[peak] + heights[peak + 1]) / weight
            for (i in max(0, peak - 2)..min(areas.lastIndex, peak + 2)) {
                areas[i] = 0f
                heights[i] = 0f
            }
            grid.extract(room, base, eye, view, found)
        }

        // Bound the exact visibility work in clutter. A plane elsewhere in the room
        // cannot support this object. Require real mesh close to its footprint.
        val accepted = ArrayList<Candidate>()
        for (item in found.sortedByDescending { (it.center - eye).unit().dot(view) }.take(24)) {
            if (!supported(item, flat) || !visible(item, eye, room)) continue
            // The top and underside of a thick desk can both be mapped. Prefer the
            // closest supporting surface for the same elevated geometry.
            val duplicate = accepted.indexOfFirst {
                abs(it.center.x - item.center.x) < CELL && abs(it.center.z - item.center.z) < CELL &&
                    abs((it.center.y + it.size.y * .5f) - (item.center.y + item.size.y * .5f)) < CELL
            }
            if (duplicate < 0) accepted.add(item)
            else if (accepted[duplicate].size.y > item.size.y) accepted[duplicate] = item
        }
        return accepted.take(12)
    }

    private fun finite(v: V) = v.x.isFinite() && v.y.isFinite() && v.z.isFinite()

    /** Weld nearby elevated vertices in XZ. The triangle itself joins sparse corners
     * even when they are several cells apart. Vertices in the support band must never
     * join neighbours, or all items touching the same table would become one target.
     */
    private class Grid(eye: V) {
        private val ox = floor(eye.x / CELL).toInt() - SIDE / 2
        private val oz = floor(eye.z / CELL).toInt() - SIDE / 2
        private val cells = arrayOfNulls<Blob>(SIDE * SIDE)
        private val blobs = ArrayList<Blob>()

        private fun add(p: V, start: Blob?): Blob {
            val x = floor(p.x / CELL).toInt() - ox
            val z = floor(p.z / CELL).toInt() - oz
            if (x !in 1 until SIDE - 1 || z !in 1 until SIDE - 1) {
                return (start ?: Blob()).also { it.outside = true }
            }
            val key = z * SIDE + x
            var blob = start
            val existing = cells[key]?.root()
            if (existing != null) {
                blob = blob?.merge(existing) ?: existing
            } else {
                for (row in -1..1) {
                    val k = key + row * SIDE
                    for (i in k - 1..k + 1) {
                        val neighbour = cells[i]?.root() ?: continue
                        blob = blob?.merge(neighbour) ?: neighbour
                    }
                }
            }
            val current = blob ?: Blob().also { blobs.add(it) }
            cells[key] = current
            current.include(p)
            return current
        }

        fun extract(room: List<Face>, base: Float, eye: V, view: V, out: MutableList<Candidate>) {
            cells.fill(null)
            blobs.clear()
            val cut = base + CLEARANCE
            for ((a, b, c) in room) {
                val low = minOf(a.y, b.y, c.y)
                if (low > base + MAX_SIZE || maxOf(a.y, b.y, c.y) <= cut) continue
                var blob: Blob? = null
                if (a.y > cut) blob = add(a, blob)
                if (b.y > cut) blob = add(b, blob)
                if (c.y > cut) blob = add(c, blob)
                if (blob != null) {
                    blob.bottom = min(blob.bottom, low)
                    blob.count++
                }
            }
            for (b in blobs) {
                if (b.parent != null || b.outside || b.count < 4 || !b.hasVolume()) continue
                val size = V(b.right - b.left, b.top - base, b.back - b.front)
                if (size.x !in .026f..MAX_SIZE || size.z !in .026f..MAX_SIZE ||
                    size.y !in .045f..MAX_SIZE || b.bottom - base !in -.04f..max(.06f, size.y * .5f)) continue
                val center = V(b.left, base, b.front) + size * .5f
                val delta = center - eye
                val d = delta.length()
                if (d in .35f..3.5f && delta.dot(view) > .58f * d) out.add(Candidate(center, size))
            }
        }
    }

    private class Blob {
        var parent: Blob? = null
        var count = 0
        var outside = false
        var left = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var front = Float.POSITIVE_INFINITY
        var back = Float.NEGATIVE_INFINITY
        var top = Float.NEGATIVE_INFINITY
        var bottom = Float.POSITIVE_INFINITY
        private var n = 0
        private var x = 0.0
        private var z = 0.0
        private var xx = 0.0
        private var zz = 0.0
        private var xz = 0.0

        fun root(): Blob {
            var node = this
            while (true) node = node.parent ?: break
            if (this !== node) parent = node
            return node
        }

        fun include(v: V) {
            left = min(left, v.x)
            right = max(right, v.x)
            front = min(front, v.z)
            back = max(back, v.z)
            top = max(top, v.y)
            n++
            x += v.x
            z += v.z
            xx += v.x.toDouble() * v.x
            zz += v.z.toDouble() * v.z
            xz += v.x.toDouble() * v.z
        }

        // A diagonal wall sliver has nonzero X and Z bounds but a linear footprint.
        // The determinant/trace ratio lower-bounds the minor principal variance.
        fun hasVolume(): Boolean {
            val vx = (xx - x * x / n) / n
            val vz = (zz - z * z / n) / n
            val cov = (xz - x * z / n) / n
            return vx * vz - cov * cov > .005 * .005 * (vx + vz)
        }

        fun merge(b: Blob): Blob {
            if (this === b) return this
            if (count < b.count) return b.merge(this)
            b.parent = this
            count += b.count
            outside = outside || b.outside
            left = min(left, b.left)
            right = max(right, b.right)
            front = min(front, b.front)
            back = max(back, b.back)
            top = max(top, b.top)
            bottom = min(bottom, b.bottom)
            n += b.n
            x += b.x
            z += b.z
            xx += b.xx
            zz += b.zz
            xz += b.xz
            return this
        }
    }

    private fun supported(item: Candidate, flat: List<Face>): Boolean {
        val (p, size) = item
        val y = p.y - size.y * .5f
        val dx = size.x * .5f + .035f
        val dz = size.z * .5f + .035f
        var hits = 0
        for (i in 0..3) {
            val x = p.x + when (i) { 0 -> -dx; 1 -> dx; else -> 0f }
            val z = p.z + when (i) { 2 -> -dz; 3 -> dz; else -> 0f }
            for ((a, b, c) in flat) {
                if (abs(a.y - y) > .035f || abs(b.y - y) > .035f || abs(c.y - y) > .035f) continue
                val ab = (b.x - a.x) * (z - a.z) - (b.z - a.z) * (x - a.x)
                val bc = (c.x - b.x) * (z - b.z) - (c.z - b.z) * (x - b.x)
                val ca = (a.x - c.x) * (z - c.z) - (a.z - c.z) * (x - c.x)
                if (minOf(ab, bc, ca) >= 0f || maxOf(ab, bc, ca) <= 0f) {
                    if (++hits == 2) return true
                    break
                }
            }
        }
        return false
    }

    // Segment from the viewer to just before the object's own bounding box.
    internal fun visible(item: Candidate, eye: V, room: List<Face>): Boolean {
        val d = item.center - eye
        val s = item.size
        val stop = 1f - .5f / maxOf(abs(d.x) / s.x, abs(d.y) / s.y, abs(d.z) / s.z) - .015f / d.length()
        for ((a, b, c) in room) {
            if (minOf(a.x, b.x, c.x) > max(eye.x, item.center.x) ||
                maxOf(a.x, b.x, c.x) < min(eye.x, item.center.x) ||
                minOf(a.z, b.z, c.z) > max(eye.z, item.center.z) ||
                maxOf(a.z, b.z, c.z) < min(eye.z, item.center.z)) continue
            val ab = b - a
            val ac = c - a
            val h = d.cross(ac)
            val det = ab.dot(h)
            if (abs(det) < 1e-8f) continue
            val v = eye - a
            val u = v.dot(h) / det
            if (u !in 0f..1f) continue
            val q = v.cross(ab)
            val w = d.dot(q) / det
            if (w < 0f || u + w > 1f) continue
            val t = ac.dot(q) / det
            if (t > .001f && t < stop) return false
        }
        return true
    }
}
