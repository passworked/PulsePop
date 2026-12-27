package com.passworked.pulsepop

import kotlin.math.*

internal data class V(val x: Float, val y: Float, val z: Float) {
    operator fun plus(b: V) = V(x + b.x, y + b.y, z + b.z)
    operator fun minus(b: V) = V(x - b.x, y - b.y, z - b.z)
    operator fun times(s: Float) = V(x * s, y * s, z * s)
    operator fun div(s: Float) = this * (1f / s)
    fun dot(b: V) = x * b.x + y * b.y + z * b.z
    fun cross(b: V) = V(y*b.z - z*b.y, z*b.x - x*b.z, x*b.y - y*b.x)
    fun length() = sqrt(dot(this))
    fun unit() = this / max(length(), 1e-7f)
    fun finite() = x.isFinite() && y.isFinite() && z.isFinite()
    fun maxAxis() = max(x, max(y, z))
}
internal val UP = V(0f, 1f, 0f)
internal data class Face(val a: V, val b: V, val c: V)
internal data class Candidate(val center: V, val size: V, val cutout: Cutout? = null)
internal data class Ray(val origin: V, val dir: V) {
    fun at(t: Float) = origin + dir * t

    // Two-sided, nearest positive intersection. Used for deliberate, on-demand marking.
    fun nearest(faces: List<Face>, limit: Float = 3.6f): Float? {
        var closest = limit
        for (f in faces) {
            val e1 = f.b - f.a
            val e2 = f.c - f.a
            val p = dir.cross(e2)
            val det = e1.dot(p)
            if (abs(det) < 1e-8f) continue
            val t = origin - f.a
            val u = t.dot(p) / det
            if (u !in 0f..1f) continue
            val q = t.cross(e1)
            val v = dir.dot(q) / det
            if (v < 0 || u + v > 1) continue
            val depth = e2.dot(q) / det
            if (depth > .025f && depth < closest) closest = depth
        }
        return closest.takeIf { it < limit }
    }

    // Slab intersection with a small physical tolerance around the measured bounds.
    fun hit(box: Candidate, pad: Float = .012f): Float? {
        val delta = box.center - origin
        var near = .015f
        var far = 4f
        fun clip(d: Float, v: Float, span: Float): Boolean {
            val radius = span * .5f + pad
            if (abs(v) < 1e-6f) return abs(d) <= radius
            val a = (d - radius) / v
            val b = (d + radius) / v
            near = max(near, min(a, b))
            far = min(far, max(a, b))
            return near <= far
        }
        return if (clip(delta.x, dir.x, box.size.x) && clip(delta.y, dir.y, box.size.y) &&
            clip(delta.z, dir.z, box.size.z)) near else null
    }
}
